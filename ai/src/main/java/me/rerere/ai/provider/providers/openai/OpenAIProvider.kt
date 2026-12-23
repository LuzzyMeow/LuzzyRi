package me.rerere.ai.provider.providers.openai

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import me.rerere.ai.provider.EmbeddingGenerationParams
import me.rerere.ai.provider.EmbeddingGenerationResult
import me.rerere.ai.provider.ImageEditParams
import me.rerere.ai.provider.ImageGenerationParams
import me.rerere.ai.provider.BuiltInTools
import me.rerere.ai.provider.supportsBuiltInTool
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelPriceConfig
import me.rerere.ai.provider.Provider
import me.rerere.ai.provider.ProviderKeyEntry
import me.rerere.ai.provider.ProviderKeyFailureClassifier
import me.rerere.ai.provider.ProviderKeyModelGroup
import me.rerere.ai.provider.ProviderKeyRuntime
import me.rerere.ai.provider.ProviderProtocol
import me.rerere.ai.provider.ProviderQuota
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.TextGenerationResult
import me.rerere.ai.provider.distinctByModelId
import me.rerere.ai.provider.mergeModels
import me.rerere.ai.provider.providerKeyLabel
import me.rerere.ai.provider.runQuotaQuery
import me.rerere.ai.provider.truncateProviderKeyError
import me.rerere.ai.provider.providers.claude.ClaudeProvider
import me.rerere.ai.provider.providers.google.GoogleProvider
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.core.merge
import me.rerere.ai.ui.ImageGenerationItem
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.util.KeyRoulette
import me.rerere.ai.util.configureReferHeaders
import me.rerere.ai.util.json
import me.rerere.ai.util.logRequestBody
import me.rerere.ai.util.mergeCustomBody
import me.rerere.ai.util.mergeCustomHeaders
import me.rerere.common.http.await
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.uuid.Uuid

private const val TAG = "OpenAIProvider"

class OpenAIProvider(
    private val client: OkHttpClient,
    context: Context? = null,
    private val keyRuntime: ProviderKeyRuntime? = null,
) : Provider<ProviderSetting.OpenAI> {
    private val keyRoulette = if (context != null) KeyRoulette.lru(context) else KeyRoulette.default()

    private val chatCompletionsAPI = ChatCompletionsAPI(client = client, keyRoulette = keyRoulette)
    private val responseAPI = ResponseAPI(client = client, keyRoulette = keyRoulette)
    private val claudeProvider = ClaudeProvider(client, context)
    private val googleProvider = GoogleProvider(client, context)

    /**
     * 合并所有密钥的模型列表并按 modelId 去重。
     *
     * 多密钥时逐 Key 拉取，任一 Key 失败只影响它自己那一组（见 [listModelsByKey]）；
     * 单密钥（含旧版 apiKey）时行为与逐 Key 拉取一致，但失败会抛出，保持原有调用方语义。
     */
    override suspend fun listModels(providerSetting: ProviderSetting.OpenAI): List<Model> =
        withContext(Dispatchers.IO) {
            val entries = providerSetting.keyEntries.filter { it.enabled && it.key.isNotBlank() }
            if (entries.isEmpty()) {
                return@withContext fetchModels(providerSetting, auxiliaryKey(providerSetting))
            }
            val groups = listModelsByKey(providerSetting)
            // 全部失败时把首个错误抛给调用方，避免「静默返回空列表」被当成「该站点没有模型」。
            if (groups.isNotEmpty() && groups.all { it.error != null }) {
                error(groups.first().error ?: "Failed to get models")
            }
            groups.mergeModels()
        }

    /**
     * 对每个启用的密钥分别请求 `${baseUrl}/models`，返回带来源的分组结果。
     *
     * - 限并发 [MODEL_DISCOVERY_CONCURRENCY]，避免一次刷新打满站点限流；
     * - 单个 Key 失败只写 [ProviderKeyModelGroup.error]（截断到 200 字符），不影响其他 Key；
     * - 返回顺序与 keyEntries 一致，label 只暴露序号与末 4 位。
     */
    suspend fun listModelsByKey(providerSetting: ProviderSetting.OpenAI): List<ProviderKeyModelGroup> =
        withContext(Dispatchers.IO) {
            // 序号取完整 keyEntries 中的位置，与设置页显示的「密钥 N」一致。
            val entries = providerSetting.keyEntries.withIndex()
                .filter { it.value.enabled && it.value.key.isNotBlank() }
            if (entries.isEmpty()) return@withContext emptyList()
            val semaphore = Semaphore(MODEL_DISCOVERY_CONCURRENCY)
            coroutineScope {
                entries.map { (index, entry) ->
                    async {
                        semaphore.withPermit {
                            val label = providerKeyLabel(index = index, key = entry.key)
                            try {
                                ProviderKeyModelGroup(
                                    keyId = entry.id,
                                    label = label,
                                    models = fetchModels(providerSetting, entry.key).distinctByModelId(),
                                )
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                // 单个 Key 的失败只记在它自己的分组里，不影响其他 Key 的结果。
                                ProviderKeyModelGroup(
                                    keyId = entry.id,
                                    label = label,
                                    models = emptyList(),
                                    error = truncateProviderKeyError(
                                        e.message ?: e::class.simpleName ?: "Unknown error"
                                    ),
                                )
                            }
                        }
                    }
                }.awaitAll()
            }
        }

    /** GET `${baseUrl}/models`，沿用提供商级自定义请求头。 */
    private suspend fun fetchModels(providerSetting: ProviderSetting.OpenAI, key: String): List<Model> {
        val request = Request.Builder()
            .url("${providerSetting.baseUrl}/models")
            .headers(providerSetting.mergeCustomHeaders())
            .addHeader("Authorization", "Bearer $key")
            .get()
            .build()

        val response = client.newCall(request).await()
        if (!response.isSuccessful) {
            error("Failed to get models: ${response.code} ${response.body?.string()}")
        }

        val bodyStr = response.body?.string() ?: ""
        val bodyJson = json.parseToJsonElement(bodyStr).jsonObject
        val data = bodyJson["data"]?.jsonArray ?: return emptyList()

        return data.mapNotNull { modelJson ->
            val modelObj = modelJson.jsonObject
            val id = modelObj["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null

            Model(
                modelId = id,
                displayName = id,
            )
        }
    }

    override suspend fun getQuota(providerSetting: ProviderSetting.OpenAI): ProviderQuota? =
        client.runQuotaQuery(providerSetting) {
            auxiliaryKey(providerSetting)
        }

    override suspend fun streamText(
        providerSetting: ProviderSetting.OpenAI,
        messages: List<UIMessage>,
        params: TextGenerationParams
    ): Flow<StreamChunk> {
        val requiredTools = params.model.tools
        if (providerSetting.keyEntries.isEmpty()) {
            val legacyProtocol = if (providerSetting.useResponseApi) ProviderProtocol.OPENAI_RESPONSES else ProviderProtocol.OPENAI_CHAT
            requireBuiltInToolsSupported(legacyProtocol, requiredTools)
            return legacyStreamText(providerSetting, messages, params)
        }
        val entries = providerSetting.eligibleKeyEntries(requiredTools)
        require(entries.isNotEmpty()) { noEligibleKeyMessage(requiredTools) }
        val runtime = requireNotNull(keyRuntime) {
            "Multi-key provider requires ProviderKeyRuntime"
        }
        return flow {
            val attemptedKeyIds = mutableSetOf<Uuid>()
            var lastRetryableFailure: Exception? = null
            while (true) {
                val candidates = runtime.candidatesForModel(
                    providerId = providerSetting.id,
                    modelId = params.model.modelId,
                    entries = entries,
                    excludedKeyIds = attemptedKeyIds,
                )
                if (candidates.isEmpty()) break

                val lease = try {
                    runtime.acquire(providerSetting.id, candidates)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (lastRetryableFailure != null) {
                        throw retryExhausted(
                            modelId = params.model.modelId,
                            attempts = attemptedKeyIds.size,
                            lastFailure = lastRetryableFailure,
                            nextKeyFailure = sanitizeProviderError(e, entries),
                        )
                    }
                    throw sanitizeProviderError(e, entries)
                }
                attemptedKeyIds += lease.entry.id

                var usage: TokenUsage? = null
                var emittedOutput = false
                var attemptFailure: Exception? = null
                try {
                    dispatchStreamText(providerSetting, lease.entry, messages, params).collect { chunk ->
                        if (chunk is StreamChunk.Usage) {
                            usage = usage.merge(chunk.usage)
                        } else {
                            emittedOutput = true
                            emit(chunk)
                        }
                    }
                } catch (e: CancellationException) {
                    usage?.let { recordUsage(runtime, providerSetting.id, lease.entry.id, params.model.priceConfig, it) }
                    throw e
                } catch (e: Exception) {
                    attemptFailure = e
                } finally {
                    lease.close()
                }

                if (attemptFailure == null) {
                    runtime.clearModelFailure(providerSetting.id, params.model.modelId, lease.entry)
                    usage?.let { recordUsage(runtime, providerSetting.id, lease.entry.id, params.model.priceConfig, it) }
                    usage?.let { emit(StreamChunk.Usage(it)) }
                    return@flow
                }

                val failure = attemptFailure
                usage?.let { recordUsage(runtime, providerSetting.id, lease.entry.id, params.model.priceConfig, it) }
                val safeFailure = sanitizeProviderError(failure, entries)
                if (emittedOutput || (!params.rotateKeysOnFailure &&
                        !ProviderKeyFailureClassifier.shouldRetry(failure))
                ) {
                    throw safeFailure
                }

                runtime.recordModelFailure(providerSetting.id, params.model.modelId, lease.entry)
                lastRetryableFailure = safeFailure
            }

            throw retryExhausted(
                modelId = params.model.modelId,
                attempts = attemptedKeyIds.size,
                lastFailure = lastRetryableFailure
                    ?: IllegalStateException("No available API key could be acquired"),
                nextKeyFailure = null,
            )
        }
    }

    override suspend fun generateText(
        providerSetting: ProviderSetting.OpenAI,
        messages: List<UIMessage>,
        params: TextGenerationParams
    ): TextGenerationResult {
        val requiredTools = params.model.tools
        if (providerSetting.keyEntries.isEmpty()) {
            val legacyProtocol = if (providerSetting.useResponseApi) ProviderProtocol.OPENAI_RESPONSES else ProviderProtocol.OPENAI_CHAT
            requireBuiltInToolsSupported(legacyProtocol, requiredTools)
            return legacyGenerateText(providerSetting, messages, params)
        }
        val entries = providerSetting.eligibleKeyEntries(requiredTools)
        require(entries.isNotEmpty()) { noEligibleKeyMessage(requiredTools) }
        val runtime = requireNotNull(keyRuntime) {
            "Multi-key provider requires ProviderKeyRuntime"
        }
        val attemptedKeyIds = mutableSetOf<Uuid>()
        var lastRetryableFailure: Exception? = null
        while (true) {
            val candidates = runtime.candidatesForModel(
                providerId = providerSetting.id,
                modelId = params.model.modelId,
                entries = entries,
                excludedKeyIds = attemptedKeyIds,
            )
            if (candidates.isEmpty()) break

            val lease = try {
                runtime.acquire(providerSetting.id, candidates)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (lastRetryableFailure != null) {
                    throw retryExhausted(
                        modelId = params.model.modelId,
                        attempts = attemptedKeyIds.size,
                        lastFailure = lastRetryableFailure,
                        nextKeyFailure = sanitizeProviderError(e, entries),
                    )
                }
                throw sanitizeProviderError(e, entries)
            }
            attemptedKeyIds += lease.entry.id

            val result = try {
                dispatchGenerateText(providerSetting, lease.entry, messages, params)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val safeFailure = sanitizeProviderError(e, entries)
                if (!params.rotateKeysOnFailure && !ProviderKeyFailureClassifier.shouldRetry(e)) {
                    throw safeFailure
                }
                runtime.recordModelFailure(providerSetting.id, params.model.modelId, lease.entry)
                lastRetryableFailure = safeFailure
                continue
            } finally {
                lease.close()
            }

            runtime.clearModelFailure(providerSetting.id, params.model.modelId, lease.entry)
            result.usage?.let {
                recordUsage(runtime, providerSetting.id, lease.entry.id, params.model.priceConfig, it)
            }
            return result
        }

        throw retryExhausted(
            modelId = params.model.modelId,
            attempts = attemptedKeyIds.size,
            lastFailure = lastRetryableFailure ?: IllegalStateException("No available API key could be acquired"),
            nextKeyFailure = null,
        )
    }

    private suspend fun recordUsage(
        runtime: ProviderKeyRuntime,
        providerId: Uuid,
        keyId: Uuid,
        priceConfig: ModelPriceConfig?,
        usage: TokenUsage,
    ) {
        withContext(NonCancellable) {
            runCatching {
                runtime.record(
                    providerId = providerId,
                    keyId = keyId,
                    usage = usage,
                    priceConfig = priceConfig,
                )
            }
        }
    }

    private fun sanitizeProviderError(error: Throwable, entries: List<ProviderKeyEntry>): Exception {
        val message = error.message ?: error::class.simpleName ?: "Provider request failed"
        val sanitized = entries.fold(message) { current, entry ->
            if (entry.key.isBlank()) current else current.replace(entry.key, "[redacted]")
        }
        return IllegalStateException(sanitized)
    }

    private fun retryExhausted(
        modelId: String,
        attempts: Int,
        lastFailure: Exception,
        nextKeyFailure: Exception?,
    ): Exception {
        if (attempts <= 1 && nextKeyFailure == null) return lastFailure
        val nextFailureText = nextKeyFailure?.message?.let { "; next key unavailable: $it" }.orEmpty()
        return IllegalStateException(
            "Provider request for model '" + modelId + "' failed after " + attempts + " API key attempt(s). " +
                "Last provider error: " + (lastFailure.message ?: "unknown error") + nextFailureText
        )
    }

    private fun ProviderSetting.OpenAI.activeKeyEntries(): List<ProviderKeyEntry> =
        keyEntries.filter { it.enabled && it.key.isNotBlank() }

    /** 按每个协议实际支持的 BuiltInTools 交集筛选 Key；请求多个工具时 Key 必须支持全部。 */
    private fun ProviderSetting.OpenAI.eligibleKeyEntries(requiredTools: Set<BuiltInTools>): List<ProviderKeyEntry> =
        activeKeyEntries().filter { entry -> requiredTools.all { entry.protocol.supportsBuiltInTool(it) } }

    private fun requireBuiltInToolsSupported(protocol: ProviderProtocol, tools: Set<BuiltInTools>) {
        if (tools.isEmpty()) return
        val unsupported = tools.filter { !protocol.supportsBuiltInTool(it) }
        require(unsupported.isEmpty()) {
            "Protocol $protocol does not support built-in tools: ${unsupported.joinToString { it.toString() }}"
        }
    }

    private fun noEligibleKeyMessage(requiredTools: Set<BuiltInTools>): String =
        if (requiredTools.isEmpty()) "No enabled API keys"
        else "No enabled API key supports the requested built-in tools: ${requiredTools.joinToString { it.toString() }}"

    private fun ProviderSetting.OpenAI.preferredKeyEntry(): ProviderKeyEntry? =
        activeKeyEntries().firstOrNull { it.protocol == ProviderProtocol.OPENAI_CHAT }
            ?: activeKeyEntries().firstOrNull()

    private fun auxiliaryKey(providerSetting: ProviderSetting.OpenAI): String =
        if (providerSetting.keyEntries.isEmpty()) {
            keyRoulette.next(providerSetting.apiKey, providerSetting.id.toString())
        } else {
            providerSetting.preferredKeyEntry()?.key ?: error("No enabled API keys")
        }

    private suspend fun legacyStreamText(
        providerSetting: ProviderSetting.OpenAI,
        messages: List<UIMessage>,
        params: TextGenerationParams,
    ): Flow<StreamChunk> = if (providerSetting.useResponseApi) {
        responseAPI.streamText(providerSetting, messages, params)
    } else {
        chatCompletionsAPI.streamText(providerSetting, messages, params)
    }

    private suspend fun legacyGenerateText(
        providerSetting: ProviderSetting.OpenAI,
        messages: List<UIMessage>,
        params: TextGenerationParams,
    ): TextGenerationResult = if (providerSetting.useResponseApi) {
        responseAPI.generateText(providerSetting, messages, params)
    } else {
        chatCompletionsAPI.generateText(providerSetting, messages, params)
    }

    private suspend fun dispatchStreamText(
        providerSetting: ProviderSetting.OpenAI,
        entry: ProviderKeyEntry,
        messages: List<UIMessage>,
        params: TextGenerationParams,
    ): Flow<StreamChunk> = when (entry.protocol) {
        ProviderProtocol.OPENAI_CHAT -> chatCompletionsAPI.streamText(
            providerSetting = providerSetting.copy(apiKey = entry.key, useResponseApi = false),
            messages = messages,
            params = params,
        )

        ProviderProtocol.OPENAI_RESPONSES -> responseAPI.streamText(
            providerSetting = providerSetting.copy(apiKey = entry.key, useResponseApi = true),
            messages = messages,
            params = params,
        )

        ProviderProtocol.ANTHROPIC -> claudeProvider.streamText(
            providerSetting = providerSetting.toClaudeSetting(entry.key),
            messages = messages,
            params = params,
        )

        ProviderProtocol.GEMINI -> googleProvider.streamText(
            providerSetting = providerSetting.toGoogleSetting(entry.key),
            messages = messages,
            params = params,
        )
    }

    private suspend fun dispatchGenerateText(
        providerSetting: ProviderSetting.OpenAI,
        entry: ProviderKeyEntry,
        messages: List<UIMessage>,
        params: TextGenerationParams,
    ): TextGenerationResult = when (entry.protocol) {
        ProviderProtocol.OPENAI_CHAT -> chatCompletionsAPI.generateText(
            providerSetting = providerSetting.copy(apiKey = entry.key, useResponseApi = false),
            messages = messages,
            params = params,
        )

        ProviderProtocol.OPENAI_RESPONSES -> responseAPI.generateText(
            providerSetting = providerSetting.copy(apiKey = entry.key, useResponseApi = true),
            messages = messages,
            params = params,
        )

        ProviderProtocol.ANTHROPIC -> claudeProvider.generateText(
            providerSetting = providerSetting.toClaudeSetting(entry.key),
            messages = messages,
            params = params,
        )

        ProviderProtocol.GEMINI -> googleProvider.generateText(
            providerSetting = providerSetting.toGoogleSetting(entry.key),
            messages = messages,
            params = params,
        )
    }

    private fun ProviderSetting.OpenAI.toClaudeSetting(key: String): ProviderSetting.Claude {
        val base = baseUrl.trimEnd('/')
        val anthropicBaseUrl = when {
            base.endsWith("/v1beta") -> base.removeSuffix("/v1beta") + "/v1"
            base.endsWith("/v1") -> base
            else -> "$base/v1"
        }
        return ProviderSetting.Claude(
            id = id,
            enabled = enabled,
            name = name,
            models = models,
            customHeaders = customHeaders,
            apiKey = key,
            baseUrl = anthropicBaseUrl,
        )
    }

    private fun ProviderSetting.OpenAI.toGoogleSetting(key: String): ProviderSetting.Google {
        val base = baseUrl.trimEnd('/')
        val root = when {
            base.endsWith("/v1beta") -> base.removeSuffix("/v1beta")
            base.endsWith("/v1") -> base.removeSuffix("/v1")
            else -> base
        }
        return ProviderSetting.Google(
            id = id,
            enabled = enabled,
            name = name,
            models = models,
            customHeaders = customHeaders,
            apiKey = key,
            baseUrl = "$root/v1beta",
        )
    }

    override suspend fun generateEmbedding(
        providerSetting: ProviderSetting.OpenAI,
        params: EmbeddingGenerationParams
    ): EmbeddingGenerationResult = withContext(Dispatchers.IO) {
        require(params.input.isNotEmpty()) { "Embedding input cannot be empty" }

        val key = auxiliaryKey(providerSetting)
        val requestBody = json.encodeToString(
            buildJsonObject {
                put("model", params.model.modelId)
                if (params.input.size == 1) {
                    put("input", params.input.first())
                } else {
                    putJsonArray("input") {
                        params.input.forEach { add(JsonPrimitive(it)) }
                    }
                }
                params.dimensions?.let { put("dimensions", it) }
            }.mergeCustomBody(params.customBody)
        )

        val request = Request.Builder()
            .url("${providerSetting.baseUrl}/embeddings")
            .headers(providerSetting.mergeCustomHeaders(params.customHeaders))
            .addHeader("Authorization", "Bearer $key")
            .addHeader("Content-Type", "application/json")
            .post(requestBody.toRequestBody("application/json".toMediaType()))
            .build()

        val response = client.newCall(request).await()
        if (!response.isSuccessful) {
            error("Failed to generate embedding: ${response.code} ${response.body?.string()}")
        }

        val bodyStr = response.body?.string() ?: ""
        val bodyJson = json.parseToJsonElement(bodyStr).jsonObject
        val data = bodyJson["data"]?.jsonArray ?: error("No data in response")
        val model = bodyJson["model"]?.jsonPrimitive?.contentOrNull ?: params.model.modelId

        val embeddings = data.map { embeddingJson ->
            val embeddingArray = embeddingJson.jsonObject["embedding"]?.jsonArray
                ?: error("No embedding in response")
            embeddingArray.map { it.jsonPrimitive.content.toFloat() }
        }

        EmbeddingGenerationResult(
            model = model,
            embeddings = embeddings
        )
    }

    override suspend fun generateImage(
        providerSetting: ProviderSetting,
        params: ImageGenerationParams
    ): Flow<ImageGenerationItem> = flow {
        require(providerSetting is ProviderSetting.OpenAI) {
            "Expected OpenAI provider setting"
        }

        val key = auxiliaryKey(providerSetting)

        val requestBody = json.encodeToString(
            buildJsonObject {
                put("model", params.model.modelId)
                put("prompt", params.prompt)
                put("n", params.numOfImages)

                // 只匹配 x.ai 本身及其子域名，避免 "xxx-max.ai" 之类的中转域名被误判
                val host = providerSetting.baseUrl.toHttpUrlOrNull()?.host?.lowercase()
                val isGrok = host == "x.ai" || host?.endsWith(".x.ai") == true ||
                    params.model.modelId.contains("grok", ignoreCase = true)

                if (params.size.isNotBlank() && !params.size.equals("auto", ignoreCase = true) && !isGrok) {
                    put("size", params.size)
                }
            }
                .mergeCustomBody(params.customBody)
        )

        logRequestBody(TAG, "generateImage") { requestBody.toString() }

        val request = Request.Builder()
            .url("${providerSetting.baseUrl}/images/generations")
            .headers(providerSetting.mergeCustomHeaders(params.customHeaders))
            .addHeader("Authorization", "Bearer $key")
            .addHeader("Content-Type", "application/json")
            .post(requestBody.toRequestBody("application/json".toMediaType()))
            .configureReferHeaders(providerSetting.baseUrl)
            .build()

        val items = withContext(Dispatchers.IO) {
            val response = client.newCall(request).await()
            if (!response.isSuccessful) {
                error("Failed to generate image: ${response.code} ${response.body?.string()}")
            }
            parseImageResponse(response.body.string())
        }

        items.forEach { emit(it) }
    }

    override suspend fun editImage(
        providerSetting: ProviderSetting,
        params: ImageEditParams
    ): Flow<ImageGenerationItem> = flow {
        require(providerSetting is ProviderSetting.OpenAI) {
            "Expected OpenAI provider setting"
        }
        require(params.images.isNotEmpty()) {
            "At least one image is required"
        }

        val key = auxiliaryKey(providerSetting)

        // OpenRouter 没有 /images/edits，参考图通过图像生成接口的 input_references 传入
        if (providerSetting.baseUrl.toHttpUrlOrNull()?.host?.lowercase() == "openrouter.ai") {
            editImageWithInputReferences(providerSetting, params, key).forEach { emit(it) }
            return@flow
        }

        val bodyBuilder = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("model", params.model.modelId)
            .addFormDataPart("prompt", params.prompt)
            .addFormDataPart("n", params.numOfImages.toString())
        if (params.size.isNotBlank()) {
            bodyBuilder.addFormDataPart("size", params.size)
        }

        val imageFieldName = if (params.images.size == 1) "image" else "image[]"
        params.images.forEach { path ->
            val imageFile = File(path)
            require(imageFile.exists()) {
                "Image file does not exist: $path"
            }
            require(imageFile.extension.lowercase() in SUPPORTED_EDIT_IMAGE_EXTENSIONS) {
                "Unsupported image file type for OpenAI edit: ${imageFile.extension}"
            }
            bodyBuilder.addFormDataPart(
                imageFieldName,
                imageFile.name,
                imageFile.asRequestBody(imageFile.imageMediaType().toMediaType())
            )
        }

        params.customBody.forEach { customBody ->
            val value = when (val element = customBody.value) {
                is JsonPrimitive -> element.contentOrNull ?: element.toString()
                else -> element.toString()
            }
            bodyBuilder.addFormDataPart(customBody.key, value)
        }

        val request = Request.Builder()
            .url("${providerSetting.baseUrl}/images/edits")
            .headers(providerSetting.mergeCustomHeaders(params.customHeaders))
            .addHeader("Authorization", "Bearer $key")
            .post(bodyBuilder.build())
            .configureReferHeaders(providerSetting.baseUrl)
            .build()

        val items = withContext(Dispatchers.IO) {
            val response = client.newCall(request).await()
            if (!response.isSuccessful) {
                error("Failed to edit image: ${response.code} ${response.body?.string()}")
            }
            parseImageResponse(response.body.string())
        }

        items.forEach { emit(it) }
    }

    @OptIn(ExperimentalEncodingApi::class)
    private suspend fun editImageWithInputReferences(
        providerSetting: ProviderSetting.OpenAI,
        params: ImageEditParams,
        key: String,
    ): List<ImageGenerationItem> = withContext(Dispatchers.IO) {
        val requestBody = json.encodeToString(
            buildJsonObject {
                put("model", params.model.modelId)
                put("prompt", params.prompt)
                put("n", params.numOfImages)
                if (params.size.isNotBlank() && !params.size.equals("auto", ignoreCase = true)) {
                    put("size", params.size)
                }
                putJsonArray("input_references") {
                    params.images.forEach { path ->
                        val imageFile = File(path)
                        require(imageFile.exists()) {
                            "Image file does not exist: $path"
                        }
                        addJsonObject {
                            put("type", "image_url")
                            putJsonObject("image_url") {
                                put(
                                    "url",
                                    "data:${imageFile.imageMediaType()};base64,${Base64.encode(imageFile.readBytes())}"
                                )
                            }
                        }
                    }
                }
            }
                .mergeCustomBody(params.customBody)
        )

        val request = Request.Builder()
            .url("${providerSetting.baseUrl}/images/generations")
            .headers(providerSetting.mergeCustomHeaders(params.customHeaders))
            .addHeader("Authorization", "Bearer $key")
            .addHeader("Content-Type", "application/json")
            .post(requestBody.toRequestBody("application/json".toMediaType()))
            .configureReferHeaders(providerSetting.baseUrl)
            .build()

        val response = client.newCall(request).await()
        if (!response.isSuccessful) {
            error("Failed to edit image: ${response.code} ${response.body?.string()}")
        }
        parseImageResponse(response.body.string())
    }

    private suspend fun parseImageResponse(bodyStr: String): List<ImageGenerationItem> {
        val body = json.parseToJsonElement(bodyStr).jsonObject
        val defaultFormat = body["output_format"]?.jsonPrimitive?.contentOrNull ?: "png"
        val data = body["data"]?.jsonArray ?: error("No data in image response")
        return data.map { element ->
            val obj = element.jsonObject
            val b64Json = obj["b64_json"]?.jsonPrimitive?.contentOrNull
            if (b64Json != null) {
                val outputFormat = obj["output_format"]?.jsonPrimitive?.contentOrNull ?: defaultFormat
                ImageGenerationItem(
                    data = b64Json,
                    mimeType = outputFormat.toImageMimeType(),
                )
            } else {
                val url = obj["url"]?.jsonPrimitive?.contentOrNull
                    ?: error("No b64_json or url in image response")
                downloadImageAsBase64(url)
            }
        }
    }

    @OptIn(ExperimentalEncodingApi::class)
    private suspend fun downloadImageAsBase64(url: String): ImageGenerationItem {
        val request = Request.Builder()
            .url(url)
            .get()
            .build()

        val response = client.newCall(request).await()
        if (!response.isSuccessful) {
            error("Failed to download generated image: ${response.code} ${response.body.string()}")
        }

        val body = response.body
        val mimeType = body.contentType()?.toString() ?: "image/png"
        val base64 = Base64.encode(body.bytes())

        return ImageGenerationItem(
            data = base64,
            mimeType = mimeType
        )
    }

    private fun File.imageMediaType(): String = when (extension.lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        else -> "image/png"
    }

    private fun String.toImageMimeType(): String = when (lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        else -> "image/png"
    }

    companion object {
        private val SUPPORTED_EDIT_IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp")

        /** 逐 Key 拉模型时的并发上限，避免一次刷新同时打满所有密钥。 */
        private const val MODEL_DISCOVERY_CONCURRENCY = 3
    }
}
