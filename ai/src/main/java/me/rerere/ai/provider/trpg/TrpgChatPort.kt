package me.rerere.ai.provider.trpg

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

const val TRPG_OPENAI_CHAT_PROTOCOL_VERSION = "openai-chat-completions@2025-03-01"
const val TRPG_PORT_SCHEMA_VERSION = 1
const val TRPG_BUILDER_VERSION = 1
const val TRPG_SERIALIZER_VERSION = 1
const val TRPG_MAX_REQUEST_BODY_BYTES = 64 * 1024
const val TRPG_MAX_TOOL_SLOTS = 3
const val TRPG_MAX_TOOL_ARGUMENT_BYTES = 2 * 1024
const val TRPG_FIRST_EVENT_TIMEOUT_SECONDS = 20L
const val TRPG_TOTAL_REQUEST_TIMEOUT_SECONDS = 60L

/** Provider, endpoint, model and protocol frozen for one Turn. */
@Serializable
data class TrpgRouteSnapshotV1(
    val schemaVersion: Int = TRPG_PORT_SCHEMA_VERSION,
    val providerId: String,
    val endpoint: String,
    val apiModelId: String,
    val protocolVersion: String = TRPG_OPENAI_CHAT_PROTOCOL_VERSION,
    val allowedKeyIds: List<String>,
    val capability: TrpgRouteCapabilityV1 = TrpgRouteCapabilityV1(),
    val contextWindow: Int,
    val price: TrpgRoutePriceV1 = TrpgRoutePriceV1(),
    val builderVersion: Int = TRPG_BUILDER_VERSION,
    val serializerVersion: Int = TRPG_SERIALIZER_VERSION,
    val maxOutputTokens: Int? = null,
    val temperature: Double? = null,
    val topP: Double? = null,
    val verifiedAt: Long,
) {
    fun requireValid(): TrpgRouteSnapshotV1 = apply {
        require(schemaVersion == TRPG_PORT_SCHEMA_VERSION) { "ROUTE_SCHEMA_UNSUPPORTED" }
        require(builderVersion == TRPG_BUILDER_VERSION) { "ROUTE_BUILDER_UNSUPPORTED" }
        require(serializerVersion == TRPG_SERIALIZER_VERSION) { "ROUTE_SERIALIZER_UNSUPPORTED" }
        require(protocolVersion == TRPG_OPENAI_CHAT_PROTOCOL_VERSION) { "ROUTE_PROTOCOL_UNSUPPORTED" }
        require(capability.functionCalling && capability.streamingSse && capability.maxToolSlots in 1..TRPG_MAX_TOOL_SLOTS) {
            "ROUTE_CAPABILITY_UNSUPPORTED"
        }
        require(providerId.isNotBlank() && apiModelId.isNotBlank()) { "ROUTE_IDENTITY_INVALID" }
        require(allowedKeyIds.isNotEmpty() && allowedKeyIds.all(String::isNotBlank) && allowedKeyIds.distinct().size == allowedKeyIds.size) {
            "ROUTE_KEY_ALLOWLIST_INVALID"
        }
        require(contextWindow > 0) { "ROUTE_CONTEXT_WINDOW_INVALID" }
        require(verifiedAt > 0) { "ROUTE_VERIFICATION_MISSING" }
        require(maxOutputTokens == null || maxOutputTokens in 1..contextWindow) { "ROUTE_OUTPUT_LIMIT_INVALID" }
        require(temperature == null || temperature.isFinite() && temperature in 0.0..2.0) { "ROUTE_TEMPERATURE_INVALID" }
        require(topP == null || topP.isFinite() && topP in 0.0..1.0) { "ROUTE_TOP_P_INVALID" }
        val url = endpoint.toHttpUrlOrNull() ?: error("ROUTE_ENDPOINT_INVALID")
        require(url.isHttps && url.username.isEmpty() && url.password.isEmpty() &&
            url.query == null && url.fragment == null) { "ROUTE_ENDPOINT_FORBIDDEN" }
        require(url.encodedPath.isNotBlank() && url.encodedPath != "/") { "ROUTE_ENDPOINT_PATH_MISSING" }
        require(price.inputMicroCnyPerMillion >= 0 && price.outputMicroCnyPerMillion >= 0) {
            "ROUTE_PRICE_INVALID"
        }
    }
}

@Serializable
data class TrpgRouteCapabilityV1(
    val functionCalling: Boolean = true,
    val streamingSse: Boolean = true,
    val maxToolSlots: Int = TRPG_MAX_TOOL_SLOTS,
)

@Serializable
data class TrpgRoutePriceV1(
    val inputMicroCnyPerMillion: Long = 0,
    val outputMicroCnyPerMillion: Long = 0,
    val currency: String = "CNY",
)

@Serializable
sealed interface TrpgWireMessageV1 {
    @Serializable
    @SerialName("system")
    data class System(val content: String) : TrpgWireMessageV1

    @Serializable
    @SerialName("user")
    data class User(val content: String) : TrpgWireMessageV1

    @Serializable
    @SerialName("assistant")
    data class Assistant(
        val content: String? = null,
        val toolCalls: List<TrpgWireToolCallV1> = emptyList(),
    ) : TrpgWireMessageV1

    @Serializable
    @SerialName("tool")
    data class Tool(
        val toolCallId: String,
        val name: String,
        val content: String,
    ) : TrpgWireMessageV1
}

@Serializable
data class TrpgWireToolCallV1(
    val id: String,
    val name: String,
    val arguments: String,
)

@Serializable
data class TrpgToolDefinitionV1(
    val name: String,
    val description: String,
    val parameters: JsonObject,
)

/**
 * The complete immutable wire request. It is intentionally a class so callers cannot
 * mutate the body after it has been sealed in the Turn manifest.
 */
class TrpgPreparedRequestV1 internal constructor(
    val routeSnapshot: TrpgRouteSnapshotV1,
    private val wireBody: ByteArray,
) {
    val byteCount: Int get() = wireBody.size

    fun bodyBytes(): ByteArray = wireBody.copyOf()
}

@Serializable
data class TrpgStrictToolCallV1(
    val slot: Int,
    val id: String,
    val name: String,
    val argumentsJson: String,
)

@Serializable
data class TrpgTokenUsageV1(
    val promptTokens: Int,
    val completionTokens: Int,
    val totalTokens: Int,
)

@Serializable
data class TrpgStrictResponseV1(
    val responseId: String,
    val finishReason: String,
    val text: String,
    val toolCalls: List<TrpgStrictToolCallV1>,
    val usage: TrpgTokenUsageV1?,
    val terminalSeen: Boolean,
)

class TrpgSingleRequestException(
    val code: String,
    message: String = code,
    val eventSeen: Boolean = false,
) : RuntimeException(message)

private val wireJson = Json {
    encodeDefaults = true
    explicitNulls = false
}

/**
 * Immutable, single-attempt OpenAI Chat Completions port for TRPG.
 *
 * It deliberately does not use the ordinary Provider.streamText, AgentLoop, key router,
 * custom request headers/bodies or developer retry path. One call to [executeChatOnce]
 * produces at most one physical HTTP request, and redirects/retries are disabled.
 */
object TrpgChatPort {
    fun prepareChatV1(
        route: TrpgRouteSnapshotV1,
        messages: List<TrpgWireMessageV1>,
        tools: List<TrpgToolDefinitionV1> = emptyList(),
        maxOutputTokens: Int? = null,
    ): TrpgPreparedRequestV1 {
        route.requireValid()
        if (messages.isEmpty()) throw TrpgSingleRequestException("EMPTY_REQUEST_MESSAGES")
        if (tools.size > route.capability.maxToolSlots || tools.map { it.name }.toSet().size != tools.size) {
            throw TrpgSingleRequestException("TOOL_SCHEMA_INVALID")
        }
        val toolNames = tools.mapTo(hashSetOf()) { it.name }
        val pendingToolCalls = mutableMapOf<String, String>()
        var toolResultBytes = 0
        for (message in messages) {
            when (message) {
                is TrpgWireMessageV1.Assistant -> {
                    if (pendingToolCalls.isNotEmpty()) throw TrpgSingleRequestException("TOOL_PAIRING_INVALID")
                    if (message.toolCalls.size > route.capability.maxToolSlots ||
                        message.toolCalls.map { it.id }.toSet().size != message.toolCalls.size) {
                        throw TrpgSingleRequestException("TOOL_PAIRING_INVALID")
                    }
                    if (message.toolCalls.any { it.id.isBlank() || it.name !in toolNames }) {
                        throw TrpgSingleRequestException("TOOL_PAIRING_INVALID")
                    }
                    for (call in message.toolCalls) {
                        if (call.arguments.toByteArray(StandardCharsets.UTF_8).size > TRPG_MAX_TOOL_ARGUMENT_BYTES ||
                            runCatching { wireJson.parseToJsonElement(call.arguments) }.getOrNull() !is JsonObject) {
                            throw TrpgSingleRequestException("TOOL_ARGUMENT_INVALID")
                        }
                        pendingToolCalls[call.id] = call.name
                    }
                    if (message.toolCalls.isEmpty() && message.content.isNullOrBlank()) {
                        throw TrpgSingleRequestException("EMPTY_ASSISTANT_MESSAGE")
                    }
                }
                is TrpgWireMessageV1.Tool -> {
                    if (pendingToolCalls.remove(message.toolCallId) != message.name) {
                        throw TrpgSingleRequestException("TOOL_PAIRING_INVALID")
                    }
                    val outputBytes = message.content.toByteArray(StandardCharsets.UTF_8).size
                    if (outputBytes > TRPG_MAX_TOOL_ARGUMENT_BYTES) {
                        throw TrpgSingleRequestException("TOOL_OUTPUT_LIMIT")
                    }
                    toolResultBytes += outputBytes
                    if (toolResultBytes > 4 * 1024) {
                        throw TrpgSingleRequestException("TOOL_OUTPUT_BATCH_LIMIT")
                    }
                    if (message.toolCallId.isBlank() || message.name !in toolNames) {
                        throw TrpgSingleRequestException("TOOL_PAIRING_INVALID")
                    }
                }
                else -> if (pendingToolCalls.isNotEmpty()) {
                    throw TrpgSingleRequestException("TOOL_PAIRING_INVALID")
                }
            }
        }
        if (pendingToolCalls.isNotEmpty()) throw TrpgSingleRequestException("TOOL_PAIRING_INVALID")
        val body = buildJsonObject {
            put("model", route.apiModelId)
            put("stream", true)
            put("stream_options", buildJsonObject { put("include_usage", true) })
            put("messages", buildJsonArray {
                messages.forEach { message ->
                    add(buildJsonObject {
                        when (message) {
                            is TrpgWireMessageV1.System -> {
                                put("role", "system")
                                put("content", message.content)
                            }
                            is TrpgWireMessageV1.User -> {
                                put("role", "user")
                                put("content", message.content)
                            }
                            is TrpgWireMessageV1.Assistant -> {
                                put("role", "assistant")
                                if (message.content != null) put("content", message.content) else put("content", JsonNull)
                                if (message.toolCalls.isNotEmpty()) {
                                    put("tool_calls", buildJsonArray {
                                        message.toolCalls.forEach { call ->
                                            add(buildJsonObject {
                                                put("id", call.id)
                                                put("type", "function")
                                                put("function", buildJsonObject {
                                                    put("name", call.name)
                                                    put("arguments", call.arguments)
                                                })
                                            })
                                        }
                                    })
                                }
                            }
                            is TrpgWireMessageV1.Tool -> {
                                put("role", "tool")
                                put("tool_call_id", message.toolCallId)
                                put("name", message.name)
                                put("content", message.content)
                            }
                        }
                    })
                }
            })
            if (tools.isNotEmpty()) {
                put("tools", buildJsonArray {
                    tools.forEach { tool ->
                        add(buildJsonObject {
                            put("type", "function")
                            put("function", buildJsonObject {
                                put("name", tool.name)
                                put("description", tool.description)
                                put("parameters", tool.parameters)
                            })
                        })
                    }
                })
                put("tool_choice", "auto")
            }
            route.temperature?.let { put("temperature", it) }
            route.topP?.let { put("top_p", it) }
            (maxOutputTokens ?: route.maxOutputTokens)?.let { put("max_tokens", it) }
        }
        val bodyBytes = wireJson.encodeToString(body).toByteArray(StandardCharsets.UTF_8)
        if (bodyBytes.size > TRPG_MAX_REQUEST_BODY_BYTES) {
            throw TrpgSingleRequestException("REQUEST_BODY_LIMIT")
        }
        return TrpgPreparedRequestV1(route, bodyBytes)
    }

    /**
     * Make exactly one physical request. No redirect, retry, internal key selection or
     * logging happens here. Exceptions never include API keys or response/request bodies.
     */
    fun executeChatOnce(
        client: OkHttpClient,
        prepared: TrpgPreparedRequestV1,
        keyId: String,
        apiKey: String,
    ): TrpgStrictResponseV1 {
        val route = prepared.routeSnapshot.requireValid()
        if (keyId !in route.allowedKeyIds) throw TrpgSingleRequestException("KEY_NOT_ALLOWED")
        if (apiKey.isBlank()) throw TrpgSingleRequestException("KEY_EMPTY")
        val singleClient = client.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .callTimeout(TRPG_TOTAL_REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(TRPG_FIRST_EVENT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .connectTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .build()
        val request = Request.Builder()
            .url(route.endpoint)
            .header("Authorization", "Bearer $apiKey")
            .header("Accept", "text/event-stream")
            .header("Content-Type", "application/json")
            .post(prepared.bodyBytes().toRequestBody("application/json".toMediaType()))
            .build()
        try {
            singleClient.newCall(request).execute().use { response ->
                if (response.code in 300..399) throw TrpgSingleRequestException("REDIRECT_REJECTED")
                if (!response.isSuccessful) throw TrpgSingleRequestException("HTTP_${response.code}")
                val source = response.body?.source() ?: throw TrpgSingleRequestException("EMPTY_RESPONSE_BODY")
                val parser = StrictChatSseParser()
                val streamProgress = TrpgStreamProgress()
                var totalBytes = 0
                try {
                    while (true) {
                        val line = source.readUtf8Line() ?: break
                        totalBytes += line.toByteArray(StandardCharsets.UTF_8).size + 1
                        if (totalBytes > 4 * 1024 * 1024) throw TrpgSingleRequestException("RESPONSE_LIMIT")
                        parser.processLine(line)
                        if (line.startsWith("data:")) streamProgress.eventSeen = true
                        if (parser.terminalReached) break
                    }
                } catch (e: java.io.IOException) {
                    throw TrpgSingleRequestException(
                        code = "TRANSPORT_FAILED",
                        message = e.javaClass.simpleName,
                        eventSeen = streamProgress.eventSeen,
                    )
                }
                return parser.finish()
            }
        } catch (e: TrpgSingleRequestException) {
            throw e
        } catch (e: java.io.IOException) {
            throw TrpgSingleRequestException(
                code = "TRANSPORT_FAILED",
                message = e.javaClass.simpleName,
                eventSeen = false,
            )
        }
    }

    private class TrpgStreamProgress {
        var eventSeen: Boolean = false
    }
}

/**
 * Pure strict SSE consumer used by the physical port and by deterministic fixtures.
 * Only a unique valid finish_reason followed by a real [DONE] event can seal.
 */
class StrictChatSseParser {
    private val parser = Parser()

    val terminalReached: Boolean get() = parser.isTerminalReached()

    fun processLine(line: String) = parser.processLine(line)

    fun finish(): TrpgStrictResponseV1 = parser.finish()

    private inner class Parser {
        private val dataLines = mutableListOf<String>()
        private var dispatchedTerminal = false
        private var terminalReached: Boolean = false

        fun isTerminalReached(): Boolean = terminalReached

        private var responseId: String? = null
        private var responseModel: String? = null
        private var finishReason: String? = null
        private val text = StringBuilder()
        private val toolCallIds = mutableMapOf<Int, String>()
        private val toolCallNames = mutableMapOf<Int, String>()
        private val toolCallArguments = linkedMapOf<Int, StringBuilder>()
        private var usage: TrpgTokenUsageV1? = null

        fun processLine(line: String) {
            if (terminalReached) {
                if (line.isNotEmpty() && !line.startsWith(":")) {
                    throw TrpgSingleRequestException("DATA_AFTER_TERMINAL")
                }
                return
            }
            if (line.startsWith(":")) return
            if (line.isEmpty()) {
                dispatchEvent()
                return
            }
            val colon = line.indexOf(':')
            val field = if (colon >= 0) line.substring(0, colon) else line
            var value = if (colon >= 0) line.substring(colon + 1) else ""
            if (value.startsWith(" ")) value = value.substring(1)
            when (field) {
                "data" -> {
                    dataLines += value
                    if (dataLines.size > 256) throw TrpgSingleRequestException("SSE_EVENT_TOO_LARGE")
                }
                "event", "id", "retry" -> Unit
                else -> Unit
            }
        }

        private fun dispatchEvent() {
            if (dataLines.isEmpty()) return
            val data = dataLines.joinToString("\n")
            dataLines.clear()
            if (data == "[DONE]") {
                if (dispatchedTerminal) throw TrpgSingleRequestException("DUPLICATE_TERMINAL")
                dispatchedTerminal = true
                terminalReached = true
                return
            }
            if (dispatchedTerminal) throw TrpgSingleRequestException("DATA_AFTER_TERMINAL")
            val payload = runCatching { wireJson.parseToJsonElement(data) }.getOrNull() as? JsonObject
                ?: throw TrpgSingleRequestException("SSE_INVALID_JSON")
            if (payload["error"] != null) throw TrpgSingleRequestException("STREAM_ERROR")
            payload["id"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)?.let { id ->
                if (responseId != null && responseId != id) throw TrpgSingleRequestException("RESPONSE_ID_CHANGED")
                responseId = id
            }
            payload["model"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)?.let { model ->
                if (responseModel != null && responseModel != model) throw TrpgSingleRequestException("RESPONSE_MODEL_CHANGED")
                responseModel = model
            }
            payload["usage"]?.let { element ->
                if (element !is JsonObject) throw TrpgSingleRequestException("USAGE_INVALID")
                usage = parseUsage(element)
            }
            val choices = payload["choices"]
            if (choices != null) {
                if (choices !is JsonArray) throw TrpgSingleRequestException("CHOICES_INVALID")
                if (choices.size > 1) throw TrpgSingleRequestException("MULTIPLE_CHOICES")
                choices.firstOrNull()?.let { element ->
                    val choice = element as? JsonObject ?: throw TrpgSingleRequestException("CHOICE_INVALID")
                    (choice["index"] as? JsonPrimitive)?.intOrNull?.let { index ->
                        if (index != 0) throw TrpgSingleRequestException("CHOICE_INDEX_INVALID")
                    }
                    choice["finish_reason"]?.let { raw ->
                        if (raw !is JsonPrimitive || raw.content == "null") return@let
                        val reason = raw.content
                        if (reason !in setOf("stop", "tool_calls")) {
                            throw TrpgSingleRequestException("FINISH_REASON_REJECTED")
                        }
                        if (finishReason != null && finishReason != reason) {
                            throw TrpgSingleRequestException("DUPLICATE_FINISH_REASON")
                        }
                        if (finishReason != null) {
                            throw TrpgSingleRequestException("DUPLICATE_FINISH_REASON")
                        }
                        finishReason = reason
                    }
                    val delta = (choice["delta"] as? JsonObject) ?: (choice["message"] as? JsonObject)
                    if (delta != null) consumeDelta(delta)
                }
            }
        }

        private fun consumeDelta(delta: JsonObject) {
            (delta["role"] as? JsonPrimitive)?.contentOrNull?.let { role ->
                if (role != "assistant") throw TrpgSingleRequestException("DELTA_ROLE_INVALID")
            }
            delta["content"]?.let { content ->
                when (content) {
                    JsonNull -> Unit
                    is JsonPrimitive -> {
                        if (!content.isString) throw TrpgSingleRequestException("CONTENT_TYPE_INVALID")
                        text.append(content.content)
                    }
                    else -> throw TrpgSingleRequestException("CONTENT_TYPE_INVALID")
                }
            }
            delta["tool_calls"]?.let { raw ->
                val calls = raw as? JsonArray ?: throw TrpgSingleRequestException("TOOL_DELTA_INVALID")
                calls.forEachIndexed { fallbackIndex, callElement ->
                    val call = callElement as? JsonObject ?: throw TrpgSingleRequestException("TOOL_DELTA_INVALID")
                    val index = (call["index"] as? JsonPrimitive)?.intOrNull ?: fallbackIndex
                    if (index !in 0 until TRPG_MAX_TOOL_SLOTS) throw TrpgSingleRequestException("TOOL_SLOT_LIMIT")
                    (call["type"] as? JsonPrimitive)?.contentOrNull?.let { type ->
                        if (type != "function") throw TrpgSingleRequestException("TOOL_TYPE_INVALID")
                    }
                    call["id"]?.let { idElement ->
                        val id = (idElement as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
                            ?: throw TrpgSingleRequestException("TOOL_ID_INVALID")
                        val previous = toolCallIds[index]
                        if (previous != null && previous != id) throw TrpgSingleRequestException("TOOL_ID_CHANGED")
                        if (previous == null && id in toolCallIds.values) throw TrpgSingleRequestException("TOOL_ID_DUPLICATE")
                        toolCallIds[index] = id
                    }
                    val function = call["function"] as? JsonObject ?: return@forEachIndexed
                    function["name"]?.let { nameElement ->
                        val name = (nameElement as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
                            ?: throw TrpgSingleRequestException("TOOL_NAME_INVALID")
                        val previous = toolCallNames[index]
                        if (previous != null && previous != name) throw TrpgSingleRequestException("TOOL_NAME_CHANGED")
                        toolCallNames[index] = name
                    }
                    function["arguments"]?.let { argsElement ->
                        if (argsElement !is JsonPrimitive || !argsElement.isString) {
                            throw TrpgSingleRequestException("TOOL_ARGUMENT_TYPE_INVALID")
                        }
                        toolCallArguments.getOrPut(index) { StringBuilder() }.append(argsElement.content)
                        if (toolCallArguments.getValue(index).toString().toByteArray(StandardCharsets.UTF_8).size >
                            TRPG_MAX_TOOL_ARGUMENT_BYTES) {
                            throw TrpgSingleRequestException("TOOL_ARGUMENT_LIMIT")
                        }
                    }
                }
            }
        }

        fun finish(): TrpgStrictResponseV1 {
            if (!dispatchedTerminal) throw TrpgSingleRequestException("EOF_WITHOUT_TERMINAL")
            val reason = finishReason ?: throw TrpgSingleRequestException("EOF_WITHOUT_TERMINAL")
            val id = responseId ?: throw TrpgSingleRequestException("RESPONSE_ID_MISSING")
            if (toolCallArguments.any { (_, args) -> args.isEmpty() }) {
                throw TrpgSingleRequestException("TOOL_ARGUMENT_INCOMPLETE")
            }
            val calls = toolCallArguments.keys.sorted().map { index ->
                val callId = toolCallIds[index] ?: throw TrpgSingleRequestException("TOOL_ID_MISSING")
                val name = toolCallNames[index] ?: throw TrpgSingleRequestException("TOOL_NAME_MISSING")
                val args = toolCallArguments.getValue(index).toString()
                val parsed = runCatching { wireJson.parseToJsonElement(args) }.getOrNull()
                if (parsed !is JsonObject) throw TrpgSingleRequestException("TOOL_ARGUMENT_NOT_OBJECT")
                TrpgStrictToolCallV1(slot = index, id = callId, name = name, argumentsJson = args)
            }
            if (calls.isNotEmpty() && reason != "tool_calls") {
                throw TrpgSingleRequestException("FINISH_REASON_TOOL_MISMATCH")
            }
            if (calls.isEmpty() && reason != "stop") {
                throw TrpgSingleRequestException("FINISH_REASON_STOP_MISMATCH")
            }
            return TrpgStrictResponseV1(
                responseId = id,
                finishReason = reason,
                text = text.toString(),
                toolCalls = calls,
                usage = usage,
                terminalSeen = true,
            )
        }
    }

    private fun parseUsage(usage: JsonObject): TrpgTokenUsageV1 {
        fun nonNegativeInt(key: String, fallback: Int = 0): Int {
            val element = usage[key] ?: return fallback
            if (element !is JsonPrimitive || !element.isString && element.contentOrNull == null) {
                throw TrpgSingleRequestException("USAGE_INVALID")
            }
            val value = element.intOrNull ?: throw TrpgSingleRequestException("USAGE_INVALID")
            if (value < 0) throw TrpgSingleRequestException("USAGE_INVALID")
            return value
        }
        val prompt = nonNegativeInt("prompt_tokens")
        val completion = nonNegativeInt("completion_tokens")
        val total = nonNegativeInt("total_tokens", prompt + completion)
        if (total < prompt || total < completion) throw TrpgSingleRequestException("USAGE_INVALID")
        return TrpgTokenUsageV1(prompt, completion, total)
    }
}
