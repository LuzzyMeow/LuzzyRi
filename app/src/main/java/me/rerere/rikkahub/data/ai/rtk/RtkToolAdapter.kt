package me.rerere.rikkahub.data.ai.rtk

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.utils.JsonInstant
import java.io.File
import kotlin.uuid.Uuid

data class RtkAdaptResult(
    val parts: List<UIMessagePart>,
    val report: RtkReport?,
    val originalPath: String?,
    val savedTokens: Double = 0.0,
)

object RtkToolAdapter {
    private const val MAX_PAYLOAD_BYTES = 2 * 1024 * 1024
    private val COMPRESSED_MARKERS = listOf("[rtk]", "[weave-mask ", "[weave-snip ", "rtk recall")
    private val LOSSY_TRANSFORMS = setOf("progress", "dedup", "base64", "lines", "cap", "filter")

    /** RTK 只压缩白名单工具，避免改写技能说明、普通文本等结构化输出。 */
    fun isEligibleTool(toolName: String, config: RtkConfig = RtkConfig()): Boolean =
        toolName !in config.excludeTools &&
            (toolName == "workspace_shell" || toolName.startsWith("mcp__"))

    fun compress(
        toolName: String,
        parts: List<UIMessagePart>,
        spillDir: File?,
        config: RtkConfig = RtkConfig(),
        command: String? = null,
    ): RtkAdaptResult {
        if (!isEligibleTool(toolName, config)) return RtkAdaptResult(parts, null, null)
        if (parts.isEmpty() || parts.any { it !is UIMessagePart.Text }) {
            return RtkAdaptResult(parts, null, null)
        }
        val hasSpill = spillDir != null
        // 没有落盘能力时只允许无损的 ANSI 清理；去重、行截断、字节截断、base64 省略
        // 和命令过滤都会丢原文，必须有完整原文落盘才能做。
        val effectiveConfig = if (hasSpill) {
            config
        } else {
            config.copy(
                collapseProgress = false,
                dedupRepeated = false,
                elideBase64 = false,
                capLines = false,
                maxBytes = Int.MAX_VALUE,
            )
        }
        var before = 0
        var after = 0
        var beforeTokens = 0.0
        var afterTokens = 0.0
        var changed = false
        val applied = mutableListOf<String>()
        var spilledPath: String? = null

        val rewritten = parts.map { part ->
            val text = (part as UIMessagePart.Text).text
            val beforeBytes = RtkCompressor.utf8ByteLength(text)
            before += beforeBytes
            beforeTokens += RtkCompressor.estimateTokens(text)
            if (beforeBytes > MAX_PAYLOAD_BYTES || COMPRESSED_MARKERS.any { text.contains(it) }) {
                after += beforeBytes
                afterTokens += RtkCompressor.estimateTokens(text)
                return@map part
            }
            val outcome = if (toolName == "workspace_shell") {
                compressShellJson(toolName, text, effectiveConfig, command, allowFilter = hasSpill)
            } else if (looksLikeJsonObject(text)) {
                text to RtkReport(beforeBytes, beforeBytes, emptyList())
            } else {
                val (compressed, report) = RtkCompressor.compress(toolName, text, effectiveConfig)
                compressed to report
            }
            var body = outcome.first
            val report = outcome.second
            val lossy = report.applied.any { it in LOSSY_TRANSFORMS }
            if (report.afterBytes < report.beforeBytes) {
                var partPath: String? = null
                var appliedTransforms = report.applied
                if (lossy) {
                    if (!hasSpill) {
                        // 无落盘能力时不做有损改写
                        body = text
                        appliedTransforms = emptyList()
                    } else {
                        val file = runCatching {
                            File(spillDir, "${Uuid.random()}.txt").apply {
                                parentFile?.mkdirs()
                                writeText(text)
                            }
                        }.getOrNull()
                        if (file == null) {
                            body = text
                            appliedTransforms = emptyList()
                        } else {
                            val path = "/tool_outputs/${file.name}"
                            val hinted = prependHint(toolName, body, path)
                            if (RtkCompressor.utf8ByteLength(hinted) < beforeBytes) {
                                body = hinted
                                partPath = path
                            } else {
                                // 加了回溯提示反而更大，回退原文并删除刚落盘的副本
                                runCatching { file.delete() }
                                body = text
                                appliedTransforms = emptyList()
                            }
                        }
                    }
                }
                val finalBytes = RtkCompressor.utf8ByteLength(body)
                if (finalBytes < beforeBytes) {
                    changed = true
                    applied += appliedTransforms
                    partPath?.let { spilledPath = spilledPath ?: it }
                    after += finalBytes
                    afterTokens += RtkCompressor.estimateTokens(body)
                } else {
                    after += beforeBytes
                    afterTokens += RtkCompressor.estimateTokens(text)
                    body = text
                }
            } else {
                after += beforeBytes
                afterTokens += RtkCompressor.estimateTokens(text)
                body = text
            }
            UIMessagePart.Text(body)
        }

        if (!changed) return RtkAdaptResult(parts, null, null)
        return RtkAdaptResult(
            parts = rewritten,
            report = RtkReport(
                beforeBytes = before,
                afterBytes = after,
                applied = applied.distinct(),
            ),
            originalPath = spilledPath,
            savedTokens = (beforeTokens - afterTokens).coerceAtLeast(0.0),
        )
    }

    private fun compressShellJson(
        toolName: String,
        text: String,
        config: RtkConfig,
        command: String?,
        allowFilter: Boolean,
    ): Pair<String, RtkReport> {
        val textBytes = RtkCompressor.utf8ByteLength(text)
        val root = runCatching { JsonInstant.parseToJsonElement(text).jsonObject }.getOrNull()
            ?: return text to RtkReport(textBytes, textBytes, emptyList())
        val stdout = root["stdout"]?.jsonPrimitiveOrNull()?.contentOrNull.orEmpty()
        val stderr = root["stderr"]?.jsonPrimitiveOrNull()?.contentOrNull.orEmpty()
        if (stdout.isEmpty() && stderr.isEmpty()) {
            return text to RtkReport(textBytes, textBytes, emptyList())
        }
        val effectiveCommand = command ?: root["command"]?.jsonPrimitiveOrNull()?.contentOrNull
        val exitCode = root["exitCode"]?.jsonPrimitiveOrNull()?.contentOrNull?.toIntOrNull()
        val filteredOut = if (allowFilter) CommandFilters.apply(effectiveCommand, stdout, exitCode) else stdout
        val filteredErr = if (allowFilter) CommandFilters.apply(effectiveCommand, stderr, exitCode) else stderr
        val (outBody, outReport) = RtkCompressor.compress(toolName, filteredOut, config)
        val (errBody, errReport) = RtkCompressor.compress(toolName, filteredErr, config)
        val fieldBefore = RtkCompressor.utf8ByteLength(stdout) + RtkCompressor.utf8ByteLength(stderr)
        val fieldAfter = RtkCompressor.utf8ByteLength(outBody) + RtkCompressor.utf8ByteLength(errBody)
        if (fieldAfter >= fieldBefore) return text to RtkReport(textBytes, textBytes, emptyList())
        val rebuilt = buildJsonObject {
            root.forEach { (key, value) ->
                when (key) {
                    "stdout" -> put(key, JsonPrimitive(outBody))
                    "stderr" -> put(key, JsonPrimitive(errBody))
                    else -> put(key, value)
                }
            }
            put("rtk", JsonPrimitive("compressed"))
        }
        val rebuiltText = rebuilt.toString()
        if (RtkCompressor.utf8ByteLength(rebuiltText) >= textBytes) {
            return text to RtkReport(textBytes, textBytes, emptyList())
        }
        return rebuiltText to RtkReport(
            beforeBytes = textBytes,
            afterBytes = RtkCompressor.utf8ByteLength(rebuiltText),
            applied = (outReport.applied + errReport.applied + if (filteredOut != stdout || filteredErr != stderr) listOf("filter") else emptyList()).distinct(),
        )
    }

    private fun prependHint(toolName: String, body: String, path: String): String {
        val hint = "[rtk] output compressed; full text: $path\n" +
            "Use workspace_shell: cat $path\n"
        if (toolName != "workspace_shell") return hint + body
        val root = runCatching { JsonInstant.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return hint + body
        val rebuilt = buildJsonObject {
            root.forEach { (key, value) ->
                if (key == "stdout") {
                    put(key, JsonPrimitive(hint + (value as? JsonPrimitive)?.contentOrNull.orEmpty()))
                } else {
                    put(key, value)
                }
            }
            put("rtkOriginalPath", JsonPrimitive(path))
        }
        return rebuilt.toString()
    }

    private fun kotlinx.serialization.json.JsonElement.jsonPrimitiveOrNull(): JsonPrimitive? =
        this as? JsonPrimitive

    private fun looksLikeJsonObject(text: String): Boolean {
        val trimmed = text.trimStart()
        if (!trimmed.startsWith("{")) return false
        return runCatching { JsonInstant.parseToJsonElement(trimmed).jsonObject }.isSuccess
    }
}
