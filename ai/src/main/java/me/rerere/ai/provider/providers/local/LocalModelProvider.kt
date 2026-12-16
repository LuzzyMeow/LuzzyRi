package me.rerere.ai.provider.providers.local

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import me.rerere.ai.core.MessageRole
import me.rerere.ai.local.llamacpp.FinishReason
import me.rerere.ai.local.llamacpp.JniLlamaCppEngine
import me.rerere.ai.local.llamacpp.LlamaCppChatMessage
import me.rerere.ai.local.llamacpp.LlamaCppEngine
import me.rerere.ai.local.llamacpp.LlamaCppError
import me.rerere.ai.local.llamacpp.LlamaCppEvent
import me.rerere.ai.local.llamacpp.LlamaCppRequest
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.BuiltInTools
import me.rerere.ai.provider.Provider
import me.rerere.ai.provider.ProviderBackend
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.EmbeddingGenerationParams
import me.rerere.ai.provider.EmbeddingGenerationResult
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.TextGenerationResult
import me.rerere.ai.provider.ToolChoiceMode
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import java.util.UUID
import kotlin.uuid.Uuid

class LocalModelProvider(
    private val resolver: InstalledLocalModelResolver,
    private val engine: LlamaCppEngine = JniLlamaCppEngine(),
) : Provider<ProviderSetting.OpenAI> {
    override suspend fun listModels(providerSetting: ProviderSetting.OpenAI): List<Model> {
        requireLocal(providerSetting)
        return resolver.listInstalled().map { installed ->
            Model(
                modelId = installed.id,
                displayName = installed.displayName,
                id = Uuid.parse(UUID.nameUUIDFromBytes("llama.cpp/${installed.id}".toByteArray(Charsets.UTF_8)).toString()),
                contextLength = installed.contextLength,
                type = installed.type,
            )
        }
    }

    override suspend fun generateText(
        providerSetting: ProviderSetting.OpenAI,
        messages: List<UIMessage>,
        params: TextGenerationParams,
    ): TextGenerationResult {
        val text = StringBuilder()
        var finish: StreamChunk.Finish? = null
        streamText(providerSetting, messages, params).collect { chunk ->
            when (chunk) {
                is StreamChunk.TextDelta -> text.append(chunk.text)
                is StreamChunk.Finish -> finish = chunk
                else -> Unit
            }
        }
        val completed = finish ?: throw LocalModelProviderException(LocalModelProviderError.PROTOCOL, "Local model stream ended without finish")
        return TextGenerationResult(
            id = completed.responseId!!,
            model = params.model.modelId,
            message = UIMessage.assistant(text.toString()),
            finishReason = completed.finishReason,
        )
    }

    override suspend fun streamText(
        providerSetting: ProviderSetting.OpenAI,
        messages: List<UIMessage>,
        params: TextGenerationParams,
    ): Flow<StreamChunk> = flow {
        requireLocal(providerSetting)
        val installed = resolver.resolve(params.model.modelId)
        if (installed.type != me.rerere.ai.provider.ModelType.CHAT) {
            invalid("Local text generation requires an installed chat model")
        }
        if (params.toolChoice == ToolChoiceMode.REQUIRED) {
            invalid("Local model does not support forced tool calls")
        }
        if (params.model.tools.isNotEmpty()) {
            invalid(
                "Local model does not support built-in tools " +
                    "(${params.model.tools.joinToString { it.localToolLabel() }}); disable them for this model"
            )
        }
        if (messages.isEmpty()) {
            invalid("Local text generation requires messages")
        }
        // 本地 llama.cpp 只接受纯文本对话：工具列表与工具历史在这里降级为纯文本投影，而不是直接报错。
        // 不使用 UIMessage.toText()，它会为被丢弃的 part 插入多余换行。
        val chat = messages.mapNotNull { message ->
            if (message.role == MessageRole.TOOL) return@mapNotNull null
            val content = message.parts
                .filterIsInstance<UIMessagePart.Text>()
                .joinToString(separator = "\n") { it.text }
            if (content.isBlank()) return@mapNotNull null
            LlamaCppChatMessage(message.role.name.lowercase(), content)
        }
        if (chat.isEmpty()) {
            invalid("Local model requires at least one message with text content")
        }
        val sampling = params.model.localSampling.normalized()
        val request = LlamaCppRequest(
            modelPath = installed.absolutePath,
            prompt = "",
            // 优先级：模型级采样设置 > 请求级（角色设置）> 内置默认。
            // 模型级排在前面，是因为「本地模型 → 采样参数」是用户针对这个模型显式调的值；
            // 角色设置是全局默认，被模型级覆盖才符合用户在模型页看到的值。
            temperature = sampling.temperature ?: params.temperature ?: LlamaCppRequest.DEFAULT_TEMPERATURE,
            topP = sampling.topP ?: params.topP ?: LlamaCppRequest.DEFAULT_TOP_P,
            topK = sampling.topK ?: LlamaCppRequest.DEFAULT_TOP_K,
            repeatPenalty = sampling.repeatPenalty ?: LlamaCppRequest.DEFAULT_REPEAT_PENALTY,
            maxTokens = sampling.maxTokens ?: params.maxTokens ?: LlamaCppRequest.DEFAULT_MAX_TOKENS,
            chatMessages = chat,
        )
        val responseId = Uuid.random().toString()
        val textId = "$responseId/text"
        var finished = false
        emit(StreamChunk.TextStart(textId))
        engine.generate(request).collect { event ->
            if (finished) throw LocalModelProviderException(LocalModelProviderError.PROTOCOL, "Local model emitted data after finish")
            when (event) {
                is LlamaCppEvent.Token -> emit(StreamChunk.TextDelta(textId, event.text))
                is LlamaCppEvent.Failed -> throw event.error
                is LlamaCppEvent.Finished -> {
                    finished = true
                    emit(StreamChunk.TextEnd(textId))
                    emit(StreamChunk.Finish(
                        finishReason = when (event.reason) {
                            FinishReason.END_OF_TEXT, FinishReason.STOP_SEQUENCE -> "stop"
                            FinishReason.MAX_TOKENS -> "length"
                        },
                        responseId = responseId,
                        model = installed.id,
                    ))
                }
            }
        }
        if (!finished) throw LocalModelProviderException(LocalModelProviderError.PROTOCOL, "Local model stream ended without finish")
    }.catch { error ->
        throw error.toLocalException("Local model generation failed")
    }

    override suspend fun generateEmbedding(
        providerSetting: ProviderSetting.OpenAI,
        params: EmbeddingGenerationParams,
    ): EmbeddingGenerationResult {
        requireLocal(providerSetting)
        val installed = try {
            resolver.resolve(params.model.modelId)
        } catch (error: Throwable) {
            throw error.toLocalException("Local embedding model is unavailable")
        }
        if (installed.type != me.rerere.ai.provider.ModelType.EMBEDDING) {
            invalid("Local embedding requires an installed embedding model")
        }
        if (params.dimensions != null && params.dimensions != 1024) {
            invalid("Local Qwen3 embedding output dimension is fixed at 1024")
        }
        val vectors = params.input.map { text ->
            try {
                engine.embed(me.rerere.ai.local.llamacpp.LlamaCppEmbeddingRequest(installed.absolutePath, text)).vector.toList()
            } catch (error: Throwable) {
                throw error.toLocalException("Local embedding failed")
            }
        }
        return EmbeddingGenerationResult(installed.id, vectors)
    }

    private fun requireLocal(setting: ProviderSetting.OpenAI) {
        if (setting.backend != ProviderBackend.LOCAL_LLAMA_CPP) invalid("Expected LOCAL_LLAMA_CPP provider backend")
    }

    private fun invalid(message: String): Nothing =
        throw LocalModelProviderException(LocalModelProviderError.INVALID_REQUEST, message)
}

private fun Throwable.toLocalException(prefix: String): Throwable {
    if (this !is LlamaCppError) return this
    val code = when (this) {
        is LlamaCppError.InvalidRequest -> LocalModelProviderError.INVALID_REQUEST
        is LlamaCppError.ModelLoad -> LocalModelProviderError.MODEL_LOAD
        is LlamaCppError.ContextOverflow -> LocalModelProviderError.CONTEXT_OVERFLOW
        is LlamaCppError.Protocol -> LocalModelProviderError.PROTOCOL
        is LlamaCppError.Unavailable -> LocalModelProviderError.UNAVAILABLE
        is LlamaCppError.Backend -> LocalModelProviderError.BACKEND
    }
    return LocalModelProviderException(code, message ?: prefix, this)
}

// 内置工具在错误信息里的可读名字：用户能对上设置页的「联网搜索 / 图片生成」等开关。
private fun BuiltInTools.localToolLabel(): String = when (this) {
    BuiltInTools.Search -> "search"
    BuiltInTools.UrlContext -> "url_context"
    BuiltInTools.ImageGeneration -> "image_generation"
}
