package me.rerere.ai.provider

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart

private const val MAX_EMPTY_ATTEMPTS = 3
private const val EMPTY_OUTPUT_ERROR =
    "API 未返回抗截断输出，可能触发了空回或站点不支持，请重新尝试。"
private const val INVALID_REPLY_ERROR =
    "输出正文工具的参数格式错误，应为仅含 content 字符串的 JSON 对象"
private const val MIXED_TOOL_ERROR =
    "API 返回的工具调用不完整或混用了回复工具，请重新尝试"

private class EmptyOutputAttemptException : Exception()

/**
 * 包装任意 Provider，在请求中追加 `output_reply` 函数工具，并把流式/非流式的 JSON
 * `content` 参数还原为普通正文。只有完全空响应才会自动重试，最多共 3 次请求。
 */
class GeminiAntiTruncationProvider<T : ProviderSetting>(
    private val delegate: Provider<T>,
) : Provider<T> by delegate {
    override suspend fun streamText(
        providerSetting: T,
        messages: List<UIMessage>,
        params: TextGenerationParams,
    ): Flow<StreamChunk> {
        val adapted = adaptParams(params)
        return flow {
            var attempt = 0
            while (true) {
                attempt++
                val collector = OutputReplyStreamCollector(
                    attempt = attempt,
                    fallbackModel = adapted.model.modelId,
                    emitChunk = { chunk -> emit(chunk) },
                )
                try {
                    delegate.streamText(providerSetting, messages, adapted).collect { chunk ->
                        collector.accept(chunk)
                    }
                    collector.finish()
                    return@flow
                } catch (error: CancellationException) {
                    throw error
                } catch (error: EmptyOutputAttemptException) {
                    if (attempt >= MAX_EMPTY_ATTEMPTS) {
                        throw IllegalStateException(EMPTY_OUTPUT_ERROR, error)
                    }
                }
            }
        }
    }

    override suspend fun generateText(
        providerSetting: T,
        messages: List<UIMessage>,
        params: TextGenerationParams,
    ): TextGenerationResult {
        val adapted = adaptParams(params)
        var attempt = 0
        while (true) {
            attempt++
            val result = delegate.generateText(providerSetting, messages, adapted)
            try {
                return convertGenerateResult(result)
            } catch (error: EmptyOutputAttemptException) {
                if (attempt >= MAX_EMPTY_ATTEMPTS) {
                    throw IllegalStateException(EMPTY_OUTPUT_ERROR, error)
                }
            }
        }
    }

    internal fun adaptParams(params: TextGenerationParams): TextGenerationParams {
        val tools = if (params.tools.any { it.name == OutputReplyTool.NAME }) {
            params.tools
        } else {
            params.tools + OutputReplyTool.tool
        }
        val abilities = if (ModelAbility.TOOL in params.model.abilities) {
            params.model.abilities
        } else {
            params.model.abilities + ModelAbility.TOOL
        }
        val hasRealTools = params.tools.isNotEmpty()
        return params.copy(
            model = params.model.copy(abilities = abilities),
            tools = tools,
            toolChoice = if (hasRealTools) ToolChoiceMode.REQUIRED else params.toolChoice,
            forcedToolName = if (hasRealTools) params.forcedToolName else OutputReplyTool.NAME,
        )
    }

    private fun convertGenerateResult(result: TextGenerationResult): TextGenerationResult {
        val parts = result.message.parts
        val replyCalls = parts.filterIsInstance<UIMessagePart.Tool>().filter { it.toolName == OutputReplyTool.NAME }
        val realTools = parts.filterIsInstance<UIMessagePart.Tool>().filter { it.toolName != OutputReplyTool.NAME }
        val plainText = parts.filterIsInstance<UIMessagePart.Text>().joinToString("") { it.text }
        if (replyCalls.isNotEmpty()) {
            if (replyCalls.size > 1 || realTools.isNotEmpty()) {
                throw IllegalStateException(INVALID_REPLY_ERROR)
            }
            val content = parseOutputReply(result, replyCalls.single())
            if (content.isNotBlank()) {
                val replaced = buildList {
                    var inserted = false
                    parts.forEach { part ->
                        when {
                            part is UIMessagePart.Text -> Unit
                            part is UIMessagePart.Tool && part.toolName == OutputReplyTool.NAME -> {
                                if (!inserted) {
                                    add(UIMessagePart.Text(content))
                                    inserted = true
                                }
                            }
                            else -> add(part)
                        }
                    }
                    if (!inserted) add(UIMessagePart.Text(content))
                }
                return result.copy(message = result.message.copy(parts = replaced))
            }
            if (plainText.isNotBlank()) {
                return result.copy(
                    message = result.message.copy(
                        parts = parts.filterNot { part ->
                            part is UIMessagePart.Tool && part.toolName == OutputReplyTool.NAME
                        }
                    )
                )
            }
            if (content.isEmpty()) throw EmptyOutputAttemptException()
            throw IllegalStateException(EMPTY_OUTPUT_ERROR)
        }
        if (realTools.isNotEmpty() || plainText.isNotBlank()) return result
        if (parts.any { it is UIMessagePart.Reasoning && it.reasoning.isNotBlank() }) {
            throw IllegalStateException(EMPTY_OUTPUT_ERROR)
        }
        if (parts.any { it is UIMessagePart.Image || it is UIMessagePart.ServerTool }) return result
        throw EmptyOutputAttemptException()
    }

    private fun parseOutputReply(result: TextGenerationResult, tool: UIMessagePart.Tool): String {
        if (tool.input.isBlank()) return ""
        val parser = OutputReplyJsonStreamParser()
        parser.feed(tool.input)
        return parser.finish()
    }

    private class OutputReplyStreamCollector(
        private val attempt: Int,
        private val fallbackModel: String,
        private val emitChunk: suspend (StreamChunk) -> Unit,
    ) {
        private val plainText = StringBuilder()
        private var plainMetadata: kotlinx.serialization.json.JsonObject? = null
        private var hasReasoning = false
        private var hasOtherOutput = false
        private var finishChunk: StreamChunk.Finish? = null
        private var replyToolCount = 0
        private var realToolCount = 0
        private val toolBuffers = linkedMapOf<String, ToolCallBuffer>()
        private val replyCallIds = mutableSetOf<String>()
        private var replyParser: OutputReplyJsonStreamParser? = null
        private val replyText = StringBuilder()
        private var replyTextStarted = false
        private val replyTextId = "anti-truncation-reply-$attempt"
        private var invalidReply = false

        suspend fun accept(chunk: StreamChunk) {
            when (chunk) {
                is StreamChunk.TextStart -> {
                    if (plainMetadata == null) plainMetadata = chunk.metadata
                }
                is StreamChunk.TextDelta -> {
                    plainText.append(chunk.text)
                    if (plainMetadata == null) plainMetadata = chunk.metadata
                }
                is StreamChunk.TextEnd -> Unit
                is StreamChunk.ReasoningStart, is StreamChunk.ReasoningDelta, is StreamChunk.ReasoningEnd -> {
                    hasReasoning = true
                    emitChunk(chunk)
                }
                is StreamChunk.ToolCallStart -> startTool(chunk)
                is StreamChunk.ToolCallDelta -> deltaTool(chunk)
                is StreamChunk.ToolCallEnd -> endTool(chunk.id)
                is StreamChunk.ToolCallOutput -> {
                    hasOtherOutput = true
                    emitChunk(chunk)
                }
                is StreamChunk.ServerToolStart,
                is StreamChunk.ServerToolInputDelta,
                is StreamChunk.ServerToolInputEnd,
                is StreamChunk.ServerToolEnd,
                is StreamChunk.ImageStart,
                is StreamChunk.ImageDelta,
                is StreamChunk.ImageSnapshot,
                is StreamChunk.ImageEnd,
                -> {
                    hasOtherOutput = true
                    emitChunk(chunk)
                }
                is StreamChunk.Usage, is StreamChunk.Annotations -> emitChunk(chunk)
                is StreamChunk.Finish -> finishChunk = chunk
            }
        }

        private suspend fun startTool(chunk: StreamChunk.ToolCallStart) {
            val buffer = ToolCallBuffer(chunk)
            toolBuffers[chunk.id] = buffer
            when {
                chunk.toolName == OutputReplyTool.NAME -> resolveReply(buffer)
                chunk.toolName.isNotEmpty() && !OutputReplyTool.NAME.startsWith(chunk.toolName) ->
                    resolveOther(buffer)
                else -> Unit
            }
        }

        private suspend fun deltaTool(chunk: StreamChunk.ToolCallDelta) {
            val buffer = toolBuffers[chunk.id]
            if (buffer == null) {
                startTool(StreamChunk.ToolCallStart(chunk.id, chunk.toolNameDelta, chunk.metadata))
                val created = toolBuffers.getValue(chunk.id)
                val payload = StreamChunk.ToolCallDelta(
                    id = chunk.id,
                    inputDelta = chunk.inputDelta,
                    metadata = chunk.metadata,
                )
                when (created.resolved) {
                    true -> feedReply(created, chunk.inputDelta)
                    false -> if (chunk.inputDelta.isNotEmpty()) emitChunk(payload)
                    null -> if (chunk.inputDelta.isNotEmpty()) created.chunks += payload
                }
                return
            }
            when (buffer.resolved) {
                true -> {
                    if (chunk.toolNameDelta.isNotEmpty()) invalidReply = true
                    feedReply(buffer, chunk.inputDelta)
                }
                false -> emitChunk(chunk)
                null -> {
                    buffer.name += chunk.toolNameDelta
                    buffer.chunks += chunk
                    when {
                        buffer.name == OutputReplyTool.NAME -> resolveReply(buffer)
                        buffer.name.isNotEmpty() && !OutputReplyTool.NAME.startsWith(buffer.name) ->
                            resolveOther(buffer)
                    }
                }
            }
        }

        private suspend fun endTool(id: String) {
            val buffer = toolBuffers.remove(id) ?: return
            if (buffer.resolved == null) resolveOther(buffer)
            if (buffer.resolved == true) {
                replyCallIds += id
                return
            }
            emitChunk(StreamChunk.ToolCallEnd(id))
        }

        private suspend fun resolveReply(buffer: ToolCallBuffer) {
            buffer.resolved = true
            if (buffer.id !in replyCallIds) {
                replyToolCount++
                replyCallIds += buffer.id
                if (replyParser == null) replyParser = OutputReplyJsonStreamParser() else invalidReply = true
            }
            buffer.chunks.filterIsInstance<StreamChunk.ToolCallDelta>().forEach { delta ->
                feedReply(buffer, delta.inputDelta)
            }
            buffer.chunks.clear()
        }

        private suspend fun resolveOther(buffer: ToolCallBuffer) {
            buffer.resolved = false
            realToolCount++
            emitChunk(buffer.start)
            buffer.chunks.forEach { emitChunk(it) }
            buffer.chunks.clear()
        }

        private suspend fun feedReply(buffer: ToolCallBuffer, inputDelta: String) {
            if (inputDelta.isEmpty()) return
            val parser = replyParser ?: return
            val text = try {
                parser.feed(inputDelta)
            } catch (error: IllegalArgumentException) {
                invalidReply = true
                ""
            }
            if (text.isNotEmpty()) appendReplyText(text)
        }

        private suspend fun appendReplyText(text: String) {
            if (text.isEmpty()) return
            if (!replyTextStarted) {
                replyTextStarted = true
                emitChunk(StreamChunk.TextStart(replyTextId))
            }
            replyText.append(text)
            emitChunk(StreamChunk.TextDelta(replyTextId, text))
        }

        suspend fun finish() {
            if (toolBuffers.isNotEmpty()) {
                toolBuffers.keys.toList().forEach { endTool(it) }
            }
            if (invalidReply || replyToolCount > 1) throw IllegalStateException(INVALID_REPLY_ERROR)
            if (replyToolCount > 0 && realToolCount > 0) throw IllegalStateException(MIXED_TOOL_ERROR)
            if (replyToolCount > 0) {
                val parser = replyParser
                val content = try {
                    parser?.finish().orEmpty()
                } catch (error: IllegalArgumentException) {
                    throw IllegalStateException(INVALID_REPLY_ERROR)
                }
                if (content.length > replyText.length) {
                    val remainder = content.substring(replyText.length)
                    appendReplyText(remainder)
                }
                if (replyText.isNotBlank()) {
                    if (replyTextStarted) emitChunk(StreamChunk.TextEnd(replyTextId))
                    emitFinish()
                    return
                }
                if (plainText.isNotBlank()) {
                    emitPlainFallback()
                    emitFinish()
                    return
                }
                if (content.isEmpty()) throw EmptyOutputAttemptException()
                throw IllegalStateException(EMPTY_OUTPUT_ERROR)
            }
            if (realToolCount > 0) {
                if (plainText.isNotBlank()) emitPlainFallback()
                emitFinish()
                return
            }
            if (plainText.isNotBlank()) {
                emitPlainFallback()
                emitFinish()
                return
            }
            if (hasReasoning) throw IllegalStateException(EMPTY_OUTPUT_ERROR)
            if (hasOtherOutput) {
                emitFinish()
                return
            }
            throw EmptyOutputAttemptException()
        }

        private suspend fun emitPlainFallback() {
            val id = "anti-truncation-plain-$attempt"
            emitChunk(StreamChunk.TextStart(id, plainMetadata))
            emitChunk(StreamChunk.TextDelta(id, plainText.toString(), plainMetadata))
            emitChunk(StreamChunk.TextEnd(id))
        }

        private suspend fun emitFinish() {
            emitChunk(finishChunk ?: StreamChunk.Finish(model = fallbackModel))
        }
    }

    private class ToolCallBuffer(
        val start: StreamChunk.ToolCallStart,
    ) {
        val id: String get() = start.id
        var name: String = start.toolName
        var resolved: Boolean? = null
        val chunks = mutableListOf<StreamChunk>()
    }

    /**
     * 增量解码 `{"content":"..."}` 中的字符串内容：只输出已收齐的字符与合法转义，
     * 末尾缺失的 JSON 闭合符号可容忍，避免长正文被截断。
     */
    internal class OutputReplyJsonStreamParser {
        private val source = StringBuilder()
        private var position = -1
        private var closed = false
        private val emitted = StringBuilder()

        fun feed(delta: String): String {
            source.append(delta)
            return readDelta()
        }

        private fun readDelta(): String {
            if (closed) return ""
            if (position == -1) {
                val match = HEADER_REGEX.find(source)
                if (match == null || match.range.first != 0) return ""
                position = match.range.last + 1
            }
            val text = StringBuilder()
            var lastPosition = position
            while (position < source.length) {
                val char = source[position]
                if (char == '"') {
                    position++
                    closed = true
                    break
                }
                if (char.code < 0x20) throw IllegalArgumentException("control char")
                var size = 1
                var decoded: String
                if (char == '\\') {
                    if (position + 1 >= source.length) break
                    val escape = source[position + 1]
                    if (escape == 'u') {
                        val digits = source.substring(position + 2, minOf(position + 6, source.length))
                        if (digits.any { it !in HEX_DIGITS }) throw IllegalArgumentException("bad unicode escape")
                        if (digits.length < 4) break
                        size = 6
                        decoded = source.substring(position + 2, position + 6).toInt(16).toChar().toString()
                    } else {
                        decoded = when (escape) {
                            '"' -> "\""
                            '\\' -> "\\"
                            '/' -> "/"
                            'b' -> "\b"
                            'f' -> "\u000C"
                            'n' -> "\n"
                            'r' -> "\r"
                            't' -> "\t"
                            else -> throw IllegalArgumentException("bad escape")
                        }
                        size = 2
                    }
                } else {
                    decoded = char.toString()
                }
                lastPosition = position
                text.append(decoded)
                position += size
            }
            if (!closed && text.isNotEmpty() && text.last().isHighSurrogate()) {
                text.setLength(text.length - 1)
                position = lastPosition
            }
            val result = text.toString()
            emitted.append(result)
            return result
        }

        fun finish(): String {
            val emittedText = emitted.toString()
            val full = source.toString()
            if (full.isBlank()) {
                if (position == -1) throw IllegalArgumentException("empty arguments")
                return emittedText
            }
            val parsed = runCatching {
                Json.parseToJsonElement(full) as? JsonObject
            }.getOrNull()
            if (parsed != null) {
                val content = (parsed["content"] as? JsonPrimitive)
                    ?.takeIf { it.isString }
                    ?.content
                    ?: throw IllegalArgumentException("missing content")
                if (parsed.size != 1 || !content.startsWith(emittedText)) {
                    throw IllegalArgumentException("invalid payload")
                }
                return content
            }
            if (position == -1) throw IllegalArgumentException("missing content prefix")
            if (closed && source.substring(position).trim().isNotEmpty()) {
                throw IllegalArgumentException("trailing data")
            }
            return emittedText
        }

        private companion object {
            val HEADER_REGEX = Regex("""^\s*\{\s*"content"\s*:\s*"""")
            val HEX_DIGITS = "0123456789abcdefABCDEF".toSet()
        }
    }

}
