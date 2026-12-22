package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.EmbeddingGenerationParams
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.Provider
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantMemoryMode
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.utils.PerfTrace
import me.rerere.rikkahub.utils.JsonInstant
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.sqrt
import kotlin.uuid.Uuid

internal const val SEMANTIC_SEARCH_TOOL = "semantic_search"
private const val SEMANTIC_CHUNK_CHARS = 720
private const val SEMANTIC_CHUNK_OVERLAP = 80
private const val SEMANTIC_MAX_CHUNKS = 160
private const val SEMANTIC_MAX_CHUNKS_PER_MESSAGE = 3
private const val SEMANTIC_EMBED_BATCH_SIZE = 16
private const val SEMANTIC_CACHE_LIMIT = 1024
private const val SEMANTIC_MIN_SIMILARITY = 0.18f
private const val SEMANTIC_SNIPPET_CHARS = 220

internal data class SemanticEmbeddingResolution(
    val available: Boolean,
    val reason: String? = null,
    val model: Model? = null,
    val providerSetting: ProviderSetting? = null,
)

/**
 * 语义搜索没有独立模型选择器，固定跟随当前角色的记忆设置：
 * NORMAL 角色读取角色记忆嵌入模型，RP 角色读取 RP 记忆嵌入模型。
 * 未绑定、模型失效或提供商不可用时返回明确原因，不回退到首个嵌入模型。
 */
internal fun resolveSemanticSearchEmbedding(
    settings: me.rerere.rikkahub.data.datastore.Settings,
    assistant: Assistant? = null,
): SemanticEmbeddingResolution {
    val configuredId = when (assistant?.memoryMode) {
        AssistantMemoryMode.NORMAL -> assistant.memoryEmbeddingModelId
        AssistantMemoryMode.RP -> settings.rpMemory.embeddingModelId
        null -> settings.rpMemory.embeddingModelId
    }
        ?: return SemanticEmbeddingResolution(false, "embedding_model_unbound")
    val model = settings.findModelById(configuredId)
        ?: return SemanticEmbeddingResolution(false, "embedding_model_missing")
    if (model.type != ModelType.EMBEDDING) {
        return SemanticEmbeddingResolution(false, "model_not_embedding")
    }
    val provider = model.findProvider(settings.providers)
        ?: return SemanticEmbeddingResolution(false, "provider_missing")
    if (!provider.enabled) {
        return SemanticEmbeddingResolution(false, "provider_disabled")
    }
    return SemanticEmbeddingResolution(
        available = true,
        model = model,
        providerSetting = provider,
    )
}

internal data class SemanticSearchCandidate(
    val conversationId: String,
    val conversationTitle: String,
    val messageId: String,
    val role: String,
    val date: String,
    val updatedAt: Long,
    val chunkIndex: Int,
    val text: String,
)

/**
 * 负责在助手的历史会话中按语义检索消息。候选文本按消息切片并嵌入，
 * 向量仅缓存于内存（带容量上限），不新增 Room 表，也不写入长期记忆。
 */
class SemanticSearchToolFactory(
    private val settingsStore: SettingsStore,
    private val providerManager: ProviderManager,
    private val conversationRepository: ConversationRepository,
) {
    /** 未绑定/失效/非嵌入/供应商禁用时不向模型注册本工具。 */
    fun isAvailable(
        settings: me.rerere.rikkahub.data.datastore.Settings,
        assistant: Assistant,
    ): Boolean = resolveSemanticSearchEmbedding(settings, assistant).available

    fun build(
        conversationId: Uuid,
        assistant: Assistant,
    ): Tool = Tool(
        name = SEMANTIC_SEARCH_TOOL,
        description = """
            Semantic search over this assistant's past conversations (and the current conversation).
            Use it when you need to recall what the user discussed before by meaning rather than exact keywords,
            for example preferences, prior plans, or facts mentioned earlier.
            The tool follows the embedding model bound in this role's Memory settings for its memory mode
            (NORMAL: role memory embedding; RP: RP memory embedding). If no embedding model is bound it is unavailable.
            Results include conversation id, title, message id, role, date, snippet and similarity score.
        """.trimIndent().replace("\n", " "),
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("query", buildJsonObject {
                        put("type", "string")
                        put("description", "Natural-language description of what to find in past conversations")
                    })
                    put("scope", buildJsonObject {
                        put("type", "string")
                        put("description", "conversation (current conversation only) or assistant_history (default, all this assistant's conversations)")
                    })
                    put("limit", buildJsonObject {
                        put("type", "integer")
                        put("description", "Maximum number of results, default 5, max 20")
                    })
                },
                required = listOf("query"),
            )
        },
        execute = { args ->
            val payload = search(
                argsJson = args.jsonObject,
                conversationId = conversationId,
                assistantId = assistant.id,
                assistantSnapshot = assistant,
            )
            listOf(UIMessagePart.Text(JsonInstant.encodeToString(payload)))
        },
    )

    private suspend fun search(
        argsJson: kotlinx.serialization.json.JsonObject,
        conversationId: Uuid,
        assistantId: Uuid,
        assistantSnapshot: Assistant,
    ) = try {
        val query = (argsJson["query"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (query.isEmpty()) {
            errorPayload("invalid_argument", "query is required")
        } else {
            val scope = (argsJson["scope"] as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase(Locale.ROOT)
                ?.takeIf { it.isNotEmpty() }
                ?: "assistant_history"
            if (scope !in setOf("conversation", "assistant_history")) {
                errorPayload("invalid_argument", "scope must be conversation or assistant_history")
            } else {
                val limit = (argsJson["limit"] as? JsonPrimitive)?.intOrNull?.coerceIn(1, 20) ?: 5
                val settings = settingsStore.awaitLoaded()
                val liveAssistant = settings.assistants.firstOrNull { it.id == assistantId }
                    ?: assistantSnapshot
                val resolution = resolveSemanticSearchEmbedding(settings, liveAssistant)
                if (!resolution.available) {
                    errorPayload(
                        "embedding_unavailable",
                        embeddingUnavailableMessage(resolution.reason),
                        code = resolution.reason,
                    )
                } else {
                    val model = checkNotNull(resolution.model)
                    val providerSetting = checkNotNull(resolution.providerSetting)
                    val candidates = withContext(Dispatchers.IO) {
                        collectCandidates(
                            scope = scope,
                            conversationId = conversationId,
                            assistantId = assistantId,
                        )
                    }
                    if (candidates.isEmpty()) {
                        buildJsonObject {
                            put("ok", true)
                            put("query", query)
                            put("scope", scope)
                            put("model", model.displayName.ifBlank { model.modelId })
                            put("results", buildJsonArray { })
                        }
                    } else {
                        val provider = providerManager.getProviderByType(providerSetting)
                        val queryVector = embedOne(provider, providerSetting, model, query)
                        val missing = candidates.map { it.text }.distinct()
                            .filter { SemanticVectorCache.get(cacheKey(model, it)) == null }
                        missing.chunked(SEMANTIC_EMBED_BATCH_SIZE).forEach { batch ->
                            val embeddingStartedAt = PerfTrace.nowNanos()
                            val embeddings = try {
                                provider.generateEmbedding(
                                    providerSetting = providerSetting,
                                    params = EmbeddingGenerationParams(model = model, input = batch),
                                ).embeddings
                            } catch (error: CancellationException) {
                                PerfTrace.record(
                                    "embedding.semantic_search.candidates", embeddingStartedAt,
                                    counters = mapOf("request_count" to 1L, "candidate_count" to batch.size.toLong()),
                                    labels = mapOf("model_id" to model.id.toString(), "provider_id" to providerSetting.id.toString()),
                                    outcome = "cancelled",
                                )
                                throw error
                            } catch (error: Exception) {
                                PerfTrace.record(
                                    "embedding.semantic_search.candidates", embeddingStartedAt,
                                    counters = mapOf("request_count" to 1L, "candidate_count" to batch.size.toLong()),
                                    labels = mapOf("model_id" to model.id.toString(), "provider_id" to providerSetting.id.toString()),
                                    outcome = "error",
                                )
                                throw error
                            }
                            PerfTrace.record(
                                name = "embedding.semantic_search.candidates",
                                startedAtNanos = embeddingStartedAt,
                                counters = mapOf("request_count" to 1L, "candidate_count" to batch.size.toLong()),
                                labels = mapOf("model_id" to model.id.toString(), "provider_id" to providerSetting.id.toString()),
                            )
                            if (embeddings.size != batch.size) {
                                error("Embedding response count mismatch: expected ${batch.size}, got ${embeddings.size}")
                            }
                            batch.forEachIndexed { index, text ->
                                SemanticVectorCache.put(cacheKey(model, text), embeddings[index].toFloatArray())
                            }
                        }
                        val scoreStartedAt = PerfTrace.nowNanos()
                        val scored = candidates.mapNotNull { candidate ->
                            val vector = SemanticVectorCache.get(cacheKey(model, candidate.text)) ?: return@mapNotNull null
                            if (vector.size != queryVector.size) return@mapNotNull null
                            val similarity = cosine(queryVector, vector)
                            candidate to similarity
                        }.filter { it.second >= SEMANTIC_MIN_SIMILARITY }
                            .sortedByDescending { it.second }
                            .take(limit)
                        PerfTrace.record(
                            name = "embedding.semantic_search.score",
                            startedAtNanos = scoreStartedAt,
                            counters = mapOf("candidate_count" to candidates.size.toLong(), "result_count" to scored.size.toLong()),
                            labels = mapOf("model_id" to model.id.toString()),
                        )
                        buildJsonObject {
                            put("ok", true)
                            put("query", query)
                            put("scope", scope)
                            put("model", model.displayName.ifBlank { model.modelId })
                            put("scanned_chunks", candidates.size)
                            put("results", buildJsonArray {
                                scored.forEach { (candidate, similarity) ->
                                    add(buildJsonObject {
                                        put("conversation_id", candidate.conversationId)
                                        put("title", candidate.conversationTitle.ifBlank { "Untitled" })
                                        put("message_id", candidate.messageId)
                                        put("role", candidate.role)
                                        put("date", candidate.date)
                                        put("snippet", candidate.text.take(SEMANTIC_SNIPPET_CHARS))
                                        put("similarity", (similarity * 1000f).toInt() / 1000f)
                                    })
                                }
                            })
                        }
                    }
                }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        errorPayload("search_failed", e.message?.take(400) ?: e.javaClass.simpleName)
    }

    private suspend fun embedOne(
        provider: Provider<ProviderSetting>,
        providerSetting: ProviderSetting,
        model: Model,
        text: String,
    ): FloatArray {
        val key = cacheKey(model, text)
        val startedAt = PerfTrace.nowNanos()
        SemanticVectorCache.get(key)?.let { cached ->
            PerfTrace.record(
                name = "embedding.semantic_search.query",
                startedAtNanos = startedAt,
                counters = mapOf("request_count" to 0L, "query_cache_hit" to 1L),
                labels = mapOf("model_id" to model.id.toString(), "provider_id" to providerSetting.id.toString()),
            )
            return cached
        }
        val embeddings = try {
            provider.generateEmbedding(
                providerSetting = providerSetting,
                params = EmbeddingGenerationParams(model = model, input = listOf(text)),
            ).embeddings
        } catch (error: CancellationException) {
            PerfTrace.record(
                "embedding.semantic_search.query", startedAt,
                counters = mapOf("request_count" to 1L, "query_cache_hit" to 0L),
                labels = mapOf("model_id" to model.id.toString(), "provider_id" to providerSetting.id.toString()),
                outcome = "cancelled",
            )
            throw error
        } catch (error: Exception) {
            PerfTrace.record(
                "embedding.semantic_search.query", startedAt,
                counters = mapOf("request_count" to 1L, "query_cache_hit" to 0L),
                labels = mapOf("model_id" to model.id.toString(), "provider_id" to providerSetting.id.toString()),
                outcome = "error",
            )
            throw error
        }
        val vector = embeddings.firstOrNull()?.toFloatArray()
            ?: error("Embedding provider returned no vector")
        SemanticVectorCache.put(key, vector)
        PerfTrace.record(
            name = "embedding.semantic_search.query",
            startedAtNanos = startedAt,
            counters = mapOf("request_count" to 1L, "query_cache_hit" to 0L),
            labels = mapOf("model_id" to model.id.toString(), "provider_id" to providerSetting.id.toString()),
        )
        return vector
    }

    private suspend fun collectCandidates(
        scope: String,
        conversationId: Uuid,
        assistantId: Uuid,
    ): List<SemanticSearchCandidate> {
        val conversations: List<Conversation> = if (scope == "conversation") {
            listOfNotNull(conversationRepository.getConversationById(conversationId))
        } else {
            conversationRepository.getAllConversationsOfAssistantWithMessages(assistantId)
                .sortedByDescending { it.updateAt }
        }
        val candidates = mutableListOf<SemanticSearchCandidate>()
        for (conversation in conversations) {
            if (candidates.size >= SEMANTIC_MAX_CHUNKS) break
            val messages = conversation.dialogueMessages().takeLast(60)
            for (message in messages) {
                if (candidates.size >= SEMANTIC_MAX_CHUNKS) break
                val text = message.searchableText()
                if (text.length < 2) continue
                val chunks = semanticChunks(text).take(SEMANTIC_MAX_CHUNKS_PER_MESSAGE)
                chunks.forEachIndexed { index, chunk ->
                    if (candidates.size >= SEMANTIC_MAX_CHUNKS) return@forEachIndexed
                    candidates += SemanticSearchCandidate(
                        conversationId = conversation.id.toString(),
                        conversationTitle = conversation.title,
                        messageId = message.id.toString(),
                        role = message.role.name.lowercase(Locale.ROOT),
                        date = message.createdAt.date.toString(),
                        updatedAt = conversation.updateAt.toEpochMilli(),
                        chunkIndex = index,
                        text = chunk,
                    )
                }
            }
        }
        return candidates
    }
}

private object SemanticVectorCache {
    private val entries = object : LinkedHashMap<String, FloatArray>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FloatArray>?): Boolean =
            size > SEMANTIC_CACHE_LIMIT
    }

    @Synchronized
    fun get(key: String): FloatArray? = entries[key]

    @Synchronized
    fun put(key: String, value: FloatArray) {
        entries[key] = value
    }
}

private fun cacheKey(model: Model, text: String): String {
    val digest = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
    return "${model.id}:$digest"
}

private fun UIMessage.searchableText(): String =
    parts.filterIsInstance<UIMessagePart.Text>()
        .joinToString("\n") { it.text.trim() }
        .replace(Regex("\\n{3,}"), "\n\n")
        .trim()

internal fun semanticChunks(text: String): List<String> {
    val normalized = text.trim()
    if (normalized.isEmpty()) return emptyList()
    if (normalized.length <= SEMANTIC_CHUNK_CHARS) return listOf(normalized)
    val chunks = mutableListOf<String>()
    var start = 0
    while (start < normalized.length) {
        var end = (start + SEMANTIC_CHUNK_CHARS).coerceAtMost(normalized.length)
        if (end < normalized.length) {
            val boundary = normalized.lastIndexOfAny(charArrayOf('\n', '。', '.', '！', '？', '!', '?', ' '), end)
            if (boundary > start + SEMANTIC_CHUNK_CHARS / 2) end = boundary + 1
        }
        chunks += normalized.substring(start, end).trim()
        if (end >= normalized.length) break
        start = (end - SEMANTIC_CHUNK_OVERLAP).coerceAtLeast(start + 1)
    }
    return chunks.filter { it.isNotBlank() }
}

private fun cosine(left: FloatArray, right: FloatArray): Float {
    var dot = 0.0
    var leftNorm = 0.0
    var rightNorm = 0.0
    for (index in left.indices) {
        dot += left[index] * right[index]
        leftNorm += left[index] * left[index]
        rightNorm += right[index] * right[index]
    }
    if (leftNorm == 0.0 || rightNorm == 0.0) return 0f
    return (dot / (sqrt(leftNorm) * sqrt(rightNorm))).toFloat()
}

private fun embeddingUnavailableMessage(reason: String?): String = when (reason) {
    "embedding_model_unbound" -> "No embedding model is bound in this role's Memory settings. Bind one to enable semantic search."
    "embedding_model_missing" -> "The embedding model bound in this role's Memory settings no longer exists."
    "model_not_embedding" -> "The model bound in this role's Memory settings is not an embedding model."
    "provider_missing" -> "The provider for the memory embedding model is missing."
    "provider_disabled" -> "The provider for the memory embedding model is disabled."
    else -> "Semantic search is unavailable."
}

private fun errorPayload(errorCode: String, message: String, code: String? = null) = buildJsonObject {
    put("ok", false)
    put("error", errorCode)
    put("reason", code ?: errorCode)
    put("message", message)
}
