package me.rerere.rikkahub.data.ai.tools.local

import java.net.URI
import java.util.Locale
import me.rerere.rikkahub.data.ai.mcp.MCP_MASKED_SECRET
import me.rerere.rikkahub.data.ai.mcp.McpCommonOptions
import me.rerere.rikkahub.data.ai.mcp.McpFailureClassifier
import me.rerere.rikkahub.data.ai.mcp.McpOAuthState
import me.rerere.rikkahub.data.ai.mcp.McpSchemaTools
import me.rerere.rikkahub.data.ai.mcp.McpSecretCodec
import me.rerere.rikkahub.data.ai.mcp.McpSecretFailure
import me.rerere.rikkahub.data.ai.mcp.McpSecretPolicy
import me.rerere.rikkahub.data.ai.mcp.McpServerConfig
import me.rerere.rikkahub.data.ai.mcp.McpStatus
import me.rerere.rikkahub.data.ai.mcp.McpTool
import me.rerere.rikkahub.data.ai.mcp.serverUrl
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import me.rerere.rikkahub.data.skills.sha256Hex
import java.time.Instant
import kotlin.uuid.Uuid

internal const val MCP_PACKAGE_FORMAT = "luzzyri-mcp-server-v1"

internal data class FieldPatch<T>(
    val specified: Boolean,
    val value: T?,
) {
    companion object {
        fun <T> unset(): FieldPatch<T> = FieldPatch(false, null)
        fun <T> set(value: T?): FieldPatch<T> = FieldPatch(true, value)
    }
}

internal data class McpConfigPatch(
    val name: FieldPatch<String> = FieldPatch.unset(),
    val url: FieldPatch<String> = FieldPatch.unset(),
    val transport: FieldPatch<String> = FieldPatch.unset(),
    val enabled: FieldPatch<Boolean> = FieldPatch.unset(),
    val headers: FieldPatch<JsonElement?> = FieldPatch.unset(),
    val removeHeaders: List<String>? = null,
    val command: FieldPatch<String> = FieldPatch.unset(),
    val args: FieldPatch<JsonElement?> = FieldPatch.unset(),
    val env: FieldPatch<JsonElement?> = FieldPatch.unset(),
    val cwd: FieldPatch<String> = FieldPatch.unset(),
    val oauth: FieldPatch<JsonElement?> = FieldPatch.unset(),
    val clearOAuthSecrets: Boolean? = null,
    val connectTimeoutSeconds: FieldPatch<Int> = FieldPatch.unset(),
    val readTimeoutSeconds: FieldPatch<Int> = FieldPatch.unset(),
    val writeTimeoutSeconds: FieldPatch<Int> = FieldPatch.unset(),
    val callTimeoutSeconds: FieldPatch<Int> = FieldPatch.unset(),
    val maxReconnectAttempts: FieldPatch<Int> = FieldPatch.unset(),
    val reconnectBaseDelayMs: FieldPatch<Long> = FieldPatch.unset(),
    val reconnectMaxDelayMs: FieldPatch<Long> = FieldPatch.unset(),
    val followRedirects: FieldPatch<Boolean> = FieldPatch.unset(),
) {
    fun isEmpty(): Boolean = !name.specified && !url.specified && !transport.specified &&
        !enabled.specified && !headers.specified && removeHeaders.isNullOrEmpty() &&
        !command.specified && !args.specified && !env.specified && !cwd.specified &&
        !oauth.specified && clearOAuthSecrets != true &&
        !connectTimeoutSeconds.specified && !readTimeoutSeconds.specified &&
        !writeTimeoutSeconds.specified && !callTimeoutSeconds.specified &&
        !maxReconnectAttempts.specified && !reconnectBaseDelayMs.specified &&
        !reconnectMaxDelayMs.specified && !followRedirects.specified
}

internal data class McpConfigIssue(
    val field: String,
    val code: String,
    val message: String,
)

internal fun parseMcpConfigPatch(args: JsonObject): McpConfigPatch {
    val headersPatch = if (args.containsKey("headers")) {
        FieldPatch.set<JsonElement?>(args["headers"]?.takeUnless { it is JsonNull })
    } else {
        FieldPatch.unset()
    }
    val removeHeaders = args.stringListField("remove_headers")
    if (headersPatch.specified && !removeHeaders.isNullOrEmpty()) {
        toolFailure("invalid_argument", "headers 与 remove_headers 不能同时使用")
    }
    val argsPatch = if (args.containsKey("args")) {
        FieldPatch.set<JsonElement?>(args["args"]?.takeUnless { it is JsonNull })
    } else {
        FieldPatch.unset()
    }
    val envPatch = if (args.containsKey("env")) {
        FieldPatch.set<JsonElement?>(args["env"]?.takeUnless { it is JsonNull })
    } else {
        FieldPatch.unset()
    }
    val oauthPatch = if (args.containsKey("oauth")) {
        FieldPatch.set<JsonElement?>(args["oauth"]?.takeUnless { it is JsonNull })
    } else {
        FieldPatch.unset()
    }
    val clearSecrets = args.boolFieldValue("clear_oauth_secrets")
    if (clearSecrets == true && oauthPatch.specified) {
        toolFailure("invalid_argument", "clear_oauth_secrets 不能与 oauth 补丁同时使用")
    }
    return McpConfigPatch(
        name = parseStringPatch(args, "name"),
        url = parseStringPatch(args, "url"),
        transport = parseStringPatch(args, "transport"),
        enabled = parseBooleanPatch(args, "enabled"),
        headers = headersPatch,
        removeHeaders = removeHeaders,
        command = parseStringPatch(args, "command"),
        args = argsPatch,
        env = envPatch,
        cwd = parseStringPatch(args, "cwd"),
        oauth = oauthPatch,
        clearOAuthSecrets = clearSecrets,
        connectTimeoutSeconds = parseNullableIntPatch(args, "connect_timeout_seconds"),
        readTimeoutSeconds = parseNullableIntPatch(args, "read_timeout_seconds"),
        writeTimeoutSeconds = parseNullableIntPatch(args, "write_timeout_seconds"),
        callTimeoutSeconds = parseNullableIntPatch(args, "call_timeout_seconds"),
        maxReconnectAttempts = parseNullableIntPatch(args, "max_reconnect_attempts"),
        reconnectBaseDelayMs = parseNullableLongPatch(args, "reconnect_base_delay_ms"),
        reconnectMaxDelayMs = parseNullableLongPatch(args, "reconnect_max_delay_ms"),
        followRedirects = parseBooleanPatch(args, "follow_redirects"),
    )
}

private fun parseStringPatch(args: JsonObject, key: String): FieldPatch<String> {
    if (!args.containsKey(key)) return FieldPatch.unset()
    if (args[key] is JsonNull) {
        toolFailure("invalid_argument", "字段 $key 不能为 null；不要传该字段即可保持原值", "field" to key)
    }
    return FieldPatch.set(args.stringField(key))
}

private fun parseBooleanPatch(args: JsonObject, key: String): FieldPatch<Boolean> {
    if (!args.containsKey(key)) return FieldPatch.unset()
    if (args[key] is JsonNull) {
        return if (key == "follow_redirects") {
            FieldPatch.set(null)
        } else {
            toolFailure("invalid_argument", "字段 $key 不能为 null", "field" to key)
        }
    }
    return FieldPatch.set(args.boolFieldValue(key))
}

private fun parseNullableIntPatch(args: JsonObject, key: String): FieldPatch<Int> {
    if (!args.containsKey(key)) return FieldPatch.unset()
    return FieldPatch.set(args.intFieldValue(key))
}

private fun parseNullableLongPatch(args: JsonObject, key: String): FieldPatch<Long> {
    if (!args.containsKey(key)) return FieldPatch.unset()
    return FieldPatch.set(args.longFieldValue(key))
}

internal fun parseNewMcpServer(
    args: JsonObject,
    id: Uuid = Uuid.random(),
    allowPlaceholder: Boolean = false,
): McpServerConfig {
    val name = args.stringField("name")?.trim().orEmpty()
    val url = args.stringField("url")?.trim().orEmpty()
    val transport = (args.stringField("transport") ?: "streamable_http").trim().lowercase(Locale.ROOT)
    if (transport !in setOf("sse", "streamable_http", "stdio")) {
        toolFailure(
            "invalid_argument",
            "transport 必须为 sse、streamable_http 或 stdio",
            "field" to "transport",
            "allowed" to listOf("sse", "streamable_http", "stdio"),
        )
    }
    val headers = if (args.containsKey("headers")) {
        parseHeaders(
            args["headers"]!!,
            existing = emptyList(),
            allowPlaceholder = allowPlaceholder,
        )
    } else {
        emptyList()
    }
    val oauth = if (args.containsKey("oauth") && args["oauth"] !is JsonNull) {
        parseOAuthPatch(
            existing = null,
            element = args["oauth"]!!,
            allowPlaceholder = allowPlaceholder,
        )
    } else {
        null
    }
    val common = McpCommonOptions(
        enable = args.boolFieldValue("enabled") ?: true,
        name = name,
        headers = headers,
        oauth = oauth,
        connectTimeoutSeconds = args.intFieldValue("connect_timeout_seconds"),
        readTimeoutSeconds = args.intFieldValue("read_timeout_seconds"),
        writeTimeoutSeconds = args.intFieldValue("write_timeout_seconds"),
        callTimeoutSeconds = args.intFieldValue("call_timeout_seconds"),
        maxReconnectAttempts = args.intFieldValue("max_reconnect_attempts"),
        reconnectBaseDelayMs = args.longFieldValue("reconnect_base_delay_ms"),
        reconnectMaxDelayMs = args.longFieldValue("reconnect_max_delay_ms"),
        followRedirects = args.boolFieldValue("follow_redirects"),
    )
    return when (transport) {
        "sse" -> McpServerConfig.SseTransportServer(id = id, commonOptions = common, url = url)
        "stdio" -> {
            val command = args.stringField("command")?.trim().orEmpty()
            if (command.isEmpty()) {
                toolFailure("invalid_argument", "stdio 服务器必须提供 command", "field" to "command")
            }
            val env = if (args.containsKey("env")) {
                parseStdioEnv(args["env"]!!, existing = emptyList(), allowPlaceholder = allowPlaceholder)
            } else {
                emptyList()
            }
            McpServerConfig.StdioTransportServer(
                id = id,
                commonOptions = common,
                command = command,
                args = args.stringListField("args") ?: emptyList(),
                env = env,
                cwd = args.stringField("cwd")?.trim().orEmpty(),
            )
        }
        else -> McpServerConfig.StreamableHTTPServer(id = id, commonOptions = common, url = url)
    }
}

internal fun applyMcpConfigPatch(
    current: McpServerConfig,
    patch: McpConfigPatch,
): McpServerConfig {
    val currentCommon = current.commonOptions
    var name = patch.name.takeIf { it.specified }?.value ?: currentCommon.name
    val urlResolution = if (patch.url.specified) {
        val candidate = patch.url.value ?: current.serverUrl
        if (candidate == sanitizeMcpUrl(current.serverUrl)) {
            McpSecretPolicy.replaceMaskedQueryValues(current.serverUrl, current.serverUrl)
        } else {
            McpSecretPolicy.replaceMaskedQueryValues(candidate, current.serverUrl)
        }
    } else {
        null
    }
    val url = urlResolution?.url ?: current.serverUrl
    val transport = patch.transport.takeIf { it.specified }?.value
        ?.lowercase(Locale.ROOT)
        ?: current.transportName()
    if (transport !in setOf("sse", "streamable_http", "stdio")) {
        toolFailure(
            "invalid_argument",
            "transport 必须为 sse、streamable_http 或 stdio",
            "field" to "transport",
            "allowed" to listOf("sse", "streamable_http", "stdio"),
        )
    }
    val headers = when {
        patch.headers.specified -> {
            val element = patch.headers.value
            if (element == null) emptyList() else parseHeaders(element, currentCommon.headers)
        }
        !patch.removeHeaders.isNullOrEmpty() -> {
            val removed = patch.removeHeaders.map { it.trim().lowercase(Locale.ROOT) }.toSet()
            currentCommon.headers.filterNot { it.first.trim().lowercase(Locale.ROOT) in removed }
        }
        else -> currentCommon.headers
    }
    val oauth = when {
        patch.clearOAuthSecrets == true -> currentCommon.oauth?.clearSecrets()
        patch.oauth.specified -> if (patch.oauth.value == null) {
            null
        } else {
            parseOAuthPatch(currentCommon.oauth, patch.oauth.value!!)
        }
        else -> currentCommon.oauth
    }
    var secretFailures = currentCommon.secretFailures
    if (patch.headers.specified) {
        secretFailures = secretFailures.filterNot { it.kind == "header" }
    } else if (!patch.removeHeaders.isNullOrEmpty()) {
        val removed = patch.removeHeaders.map { it.trim().lowercase(Locale.ROOT) }.toSet()
        secretFailures = secretFailures.filterNot {
            it.kind == "header" && it.key.lowercase(Locale.ROOT) in removed
        }
    }
    secretFailures = secretFailures.filterNot { failure ->
        failure.kind == "header" && headers.any {
            it.first.equals(failure.key, ignoreCase = true) && it.second.isNotBlank()
        }
    }
    val currentStdio = current as? McpServerConfig.StdioTransportServer
    val env = when {
        patch.env.specified -> {
            val element = patch.env.value
            if (element == null) emptyList() else parseStdioEnv(element, currentStdio?.env.orEmpty())
        }
        else -> currentStdio?.env.orEmpty()
    }
    if (patch.env.specified) {
        secretFailures = secretFailures.filterNot { it.kind == "env" }
    }
    secretFailures = secretFailures.filterNot { failure ->
        failure.kind == "env" && env.any {
            it.first.equals(failure.key, ignoreCase = true) && it.second.isNotBlank()
        }
    }
    if (patch.clearOAuthSecrets == true || (patch.oauth.specified && patch.oauth.value == null)) {
        secretFailures = secretFailures.filterNot { it.kind == "oauth" }
    } else if (patch.oauth.specified) {
        val oauthPatchObject = patch.oauth.value as? JsonObject
        if (oauthPatchObject != null) {
            val explicitlyReplaced = listOf("client_secret", "access_token", "refresh_token")
                .filter { field ->
                    if (!oauthPatchObject.containsKey(field)) return@filter false
                    val value = oauthPatchObject[field]
                    value is JsonNull ||
                        ((value as? JsonPrimitive)?.takeIf { it.isString }?.content?.let {
                            it != MCP_MASKED_SECRET
                        } == true)
                }
                .toSet()
            secretFailures = secretFailures.filterNot {
                it.kind == "oauth" && it.key.lowercase(Locale.ROOT) in explicitlyReplaced
            }
        }
    }
    secretFailures = secretFailures.filterNot { failure ->
        failure.kind == "oauth" &&
            oauth?.secretField(failure.key)?.isNotBlank() == true
    }
    if (urlResolution != null) {
        if (url != current.serverUrl) {
            secretFailures = secretFailures.filterNot { it.kind == "query" }
        } else {
            secretFailures = secretFailures.filterNot { failure ->
                failure.kind == "query" &&
                    !McpSecretPolicy.queryValue(url, failure.key).isNullOrEmpty()
            }
        }
    }
    val updatedCommon = currentCommon.copy(
        enable = patch.enabled.takeIf { it.specified }?.value ?: currentCommon.enable,
        name = name?.trim().orEmpty(),
        headers = headers,
        oauth = oauth,
        connectTimeoutSeconds = resolvePatch(currentCommon.connectTimeoutSeconds, patch.connectTimeoutSeconds),
        readTimeoutSeconds = resolvePatch(currentCommon.readTimeoutSeconds, patch.readTimeoutSeconds),
        writeTimeoutSeconds = resolvePatch(currentCommon.writeTimeoutSeconds, patch.writeTimeoutSeconds),
        callTimeoutSeconds = resolvePatch(currentCommon.callTimeoutSeconds, patch.callTimeoutSeconds),
        maxReconnectAttempts = resolvePatch(currentCommon.maxReconnectAttempts, patch.maxReconnectAttempts),
        reconnectBaseDelayMs = resolvePatch(currentCommon.reconnectBaseDelayMs, patch.reconnectBaseDelayMs),
        reconnectMaxDelayMs = resolvePatch(currentCommon.reconnectMaxDelayMs, patch.reconnectMaxDelayMs),
        followRedirects = resolvePatch(currentCommon.followRedirects, patch.followRedirects),
        secretFailures = secretFailures,
    )
    val resolvedCommand = patch.command.takeIf { it.specified }?.value
        ?: currentStdio?.command.orEmpty()
    val resolvedArgs = if (patch.args.specified) {
        patch.args.value?.let { parseStringArgList(it) }.orEmpty()
    } else {
        currentStdio?.args.orEmpty()
    }
    val resolvedCwd = patch.cwd.takeIf { it.specified }?.value
        ?: currentStdio?.cwd.orEmpty()
    return when (transport) {
        "sse" -> if (current is McpServerConfig.SseTransportServer) {
            current.copy(url = url.orEmpty(), commonOptions = updatedCommon)
        } else {
            McpServerConfig.SseTransportServer(
                id = current.id,
                commonOptions = updatedCommon,
                url = url.orEmpty(),
            )
        }
        "streamable_http" -> if (current is McpServerConfig.StreamableHTTPServer) {
            current.copy(url = url.orEmpty(), commonOptions = updatedCommon)
        } else {
            McpServerConfig.StreamableHTTPServer(
                id = current.id,
                commonOptions = updatedCommon,
                url = url.orEmpty(),
            )
        }
        else -> McpServerConfig.StdioTransportServer(
            id = current.id,
            commonOptions = updatedCommon.copy(oauth = null),
            command = resolvedCommand.trim(),
            args = resolvedArgs,
            env = env,
            cwd = resolvedCwd.trim(),
        )
    }
}

private fun <T> resolvePatch(current: T?, patch: FieldPatch<T>): T? =
    if (patch.specified) patch.value else current

internal fun parseHeaders(
    element: JsonElement,
    existing: List<Pair<String, String>>,
    allowPlaceholder: Boolean = false,
): List<Pair<String, String>> {
    val existingMap = existing.associateBy { it.first.lowercase(Locale.ROOT) }
    val rawPairs: List<Pair<String, String>> = when (element) {
        is JsonObject -> element.map { (name, value) ->
            if (value !is JsonPrimitive || !value.isString) {
                toolFailure("invalid_argument", "请求头 $name 的值必须是字符串", "field" to "headers.$name")
            }
            name to value.content
        }
        is JsonArray -> element.mapIndexed { index, item ->
            when (item) {
                is JsonObject -> {
                    val name = item.stringField("name")
                        ?: toolFailure("invalid_argument", "headers[$index].name 必填")
                    val valueElement = item["value"]
                        ?: toolFailure("invalid_argument", "headers[$index].value 必填")
                    if (valueElement !is JsonPrimitive || !valueElement.isString) {
                        toolFailure("invalid_argument", "headers[$index].value 必须是字符串")
                    }
                    name to valueElement.content
                }
                is JsonArray -> {
                    if (item.size != 2) {
                        toolFailure("invalid_argument", "headers[$index] 必须包含两个字符串元素")
                    }
                    val name = (item[0] as? JsonPrimitive)?.takeIf { it.isString }?.content
                        ?: toolFailure("invalid_argument", "headers[$index][0] 必须是字符串")
                    val value = (item[1] as? JsonPrimitive)?.takeIf { it.isString }?.content
                        ?: toolFailure("invalid_argument", "headers[$index][1] 必须是字符串")
                    name to value
                }
                else -> toolFailure("invalid_argument", "headers[$index] 必须是对象或二元数组")
            }
        }
        else -> toolFailure("invalid_argument", "headers 必须是对象或数组", "field" to "headers")
    }
    val seen = mutableSetOf<String>()
    return rawPairs.mapIndexed { index, (rawName, rawValue) ->
        val name = rawName.trim()
        validateHeaderName(name, "headers[$index].name")
        val lower = name.lowercase(Locale.ROOT)
        if (!seen.add(lower)) {
            toolFailure("invalid_argument", "请求头名称重复：$name", "field" to "headers")
        }
        val value = if (rawValue == MCP_MASKED_SECRET && isSensitiveHeader(name)) {
            existingMap[lower]?.second ?: if (allowPlaceholder) {
                MCP_MASKED_SECRET
            } else {
                toolFailure(
                    "invalid_argument",
                    "请求头 $name 使用了脱敏占位符，但没有可保留的旧值",
                    "field" to "headers.$name",
                )
            }
        } else {
            rawValue
        }
        if (value.any { it == '\r' || it == '\n' || it == '\u0000' }) {
            toolFailure("invalid_argument", "请求头 $name 的值不能包含换行或空字符", "field" to "headers.$name")
        }
        if (value.length > 8192) {
            toolFailure("invalid_argument", "请求头 $name 的值超过 8192 字符", "field" to "headers.$name")
        }
        name to value
    }
}

private fun validateHeaderName(name: String, field: String) {
    val token = Regex("""^[!#$%&'*+\-.^_`|~0-9A-Za-z]+$""")
    if (name.isEmpty() || !token.matches(name)) {
        toolFailure("invalid_argument", "请求头名称不合法：$name", "field" to field)
    }
}

internal fun parseStdioEnv(
    element: JsonElement,
    existing: List<Pair<String, String>> = emptyList(),
    allowPlaceholder: Boolean = false,
): List<Pair<String, String>> {
    val existingMap = existing.associateBy { it.first.lowercase(Locale.ROOT) }
    val rawPairs: List<Pair<String, String>> = when (element) {
        is JsonObject -> element.map { (name, value) ->
            if (value !is JsonPrimitive || !value.isString) {
                toolFailure("invalid_argument", "环境变量 $name 的值必须是字符串", "field" to "env.$name")
            }
            name to value.content
        }
        is JsonArray -> element.mapIndexed { index, item ->
            when (item) {
                is JsonObject -> {
                    val name = item.stringField("name")
                        ?: toolFailure("invalid_argument", "env[$index].name 必填")
                    val valueElement = item["value"]
                        ?: toolFailure("invalid_argument", "env[$index].value 必填")
                    if (valueElement !is JsonPrimitive || !valueElement.isString) {
                        toolFailure("invalid_argument", "env[$index].value 必须是字符串")
                    }
                    name to valueElement.content
                }
                is JsonArray -> {
                    if (item.size != 2) {
                        toolFailure("invalid_argument", "env[$index] 必须包含两个字符串元素")
                    }
                    val name = (item[0] as? JsonPrimitive)?.takeIf { it.isString }?.content
                        ?: toolFailure("invalid_argument", "env[$index][0] 必须是字符串")
                    val value = (item[1] as? JsonPrimitive)?.takeIf { it.isString }?.content
                        ?: toolFailure("invalid_argument", "env[$index][1] 必须是字符串")
                    name to value
                }
                else -> toolFailure("invalid_argument", "env[$index] 必须是对象或二元数组")
            }
        }
        else -> toolFailure("invalid_argument", "env 必须是对象或数组", "field" to "env")
    }
    val seen = mutableSetOf<String>()
    val envNameRegex = Regex("^[A-Za-z_][A-Za-z0-9_]*$")
    return rawPairs.mapIndexed { index, (rawName, rawValue) ->
        val name = rawName.trim()
        if (!envNameRegex.matches(name)) {
            toolFailure(
                "invalid_argument",
                "环境变量名称不合法：$name（仅允许字母、数字和下划线，且不能以数字开头）",
                "field" to "env[$index].name",
            )
        }
        val lower = name.lowercase(Locale.ROOT)
        if (!seen.add(lower)) {
            toolFailure("invalid_argument", "环境变量名称重复：$name", "field" to "env")
        }
        val value = if (rawValue == MCP_MASKED_SECRET && McpSecretPolicy.isSensitiveEnv(name)) {
            existingMap[lower]?.second ?: if (allowPlaceholder) {
                MCP_MASKED_SECRET
            } else {
                toolFailure(
                    "invalid_argument",
                    "环境变量 $name 使用了脱敏占位符，但没有可保留的旧值",
                    "field" to "env.$name",
                )
            }
        } else {
            rawValue
        }
        if (value.any { it == '\r' || it == '\n' || it == '\u0000' }) {
            toolFailure("invalid_argument", "环境变量 $name 的值不能包含换行或空字符", "field" to "env.$name")
        }
        if (value.length > 8192) {
            toolFailure("invalid_argument", "环境变量 $name 的值超过 8192 字符", "field" to "env.$name")
        }
        name to value
    }
}

private fun parseStringArgList(element: JsonElement): List<String> {
    if (element is JsonNull) return emptyList()
    val array = element as? JsonArray
        ?: toolFailure("invalid_argument", "args 必须是字符串数组", "field" to "args")
    if (array.size > 64) {
        toolFailure("invalid_argument", "args 最多 64 项", "field" to "args")
    }
    return array.mapIndexed { index, item ->
        val primitive = item as? JsonPrimitive
        if (primitive == null || !primitive.isString) {
            toolFailure("invalid_argument", "args[$index] 必须是字符串", "field" to "args")
        }
        val value = primitive.content
        if (value.any { it == '\u0000' }) {
            toolFailure("invalid_argument", "args[$index] 不能包含空字符", "field" to "args")
        }
        if (value.length > 4096) {
            toolFailure("invalid_argument", "args[$index] 超过 4096 字符", "field" to "args")
        }
        value
    }
}

internal fun isSensitiveHeader(name: String): Boolean {
    return McpSecretPolicy.isSensitiveHeader(name)
}

internal fun parseOAuthPatch(
    existing: McpOAuthState?,
    element: JsonElement,
    allowPlaceholder: Boolean = false,
): McpOAuthState {
    val obj = element as? JsonObject
        ?: toolFailure("invalid_argument", "oauth 必须是对象或 null", "field" to "oauth")
    val base = existing ?: McpOAuthState()
    fun nullableString(key: String, current: String?, secret: Boolean = false): String? {
        if (!obj.containsKey(key)) return current
        val value = obj[key]
        if (value is JsonNull) return null
        val primitive = value as? JsonPrimitive
        if (primitive == null || !primitive.isString) {
            toolFailure("invalid_argument", "oauth.$key 必须是字符串或 null", "field" to "oauth.$key")
        }
        if (secret && primitive.content == MCP_MASKED_SECRET) {
            return current ?: if (allowPlaceholder) {
                MCP_MASKED_SECRET
            } else {
                toolFailure(
                    "invalid_argument",
                    "oauth.$key 使用了脱敏占位符，但没有可保留的旧值",
                    "field" to "oauth.$key",
                )
            }
        }
        if (primitive.content.isBlank()) {
            toolFailure("invalid_argument", "oauth.$key 不能为空字符串；清除请传 null", "field" to "oauth.$key")
        }
        return primitive.content
    }
    val clientId = nullableString("client_id", base.clientId)
    val clientSecret = nullableString("client_secret", base.clientSecret, secret = true)
    val authorizationEndpoint = nullableString("authorization_endpoint", base.authorizationEndpoint)
        ?.also {
            validateOptionalHttpUrl(
                it,
                "oauth.authorization_endpoint",
                requireHttpsUnlessLoopback = true,
            )
        }
    val tokenEndpoint = nullableString("token_endpoint", base.tokenEndpoint)
        ?.also {
            validateOptionalHttpUrl(
                it,
                "oauth.token_endpoint",
                requireHttpsUnlessLoopback = true,
            )
        }
    val registrationEndpoint = nullableString("registration_endpoint", base.registrationEndpoint)
        ?.also {
            validateOptionalHttpUrl(
                it,
                "oauth.registration_endpoint",
                requireHttpsUnlessLoopback = true,
            )
        }
    val redirectUri = nullableString("redirect_uri", base.redirectUri)
        ?.also {
            validateOptionalHttpUrl(
                it,
                "oauth.redirect_uri",
                requireHttpsUnlessLoopback = true,
            )
        }
    val scope = nullableString("scope", base.scope)
    val accessToken = nullableString("access_token", base.accessToken, secret = true)
    val refreshToken = nullableString("refresh_token", base.refreshToken, secret = true)
    val expiresAt = if (!obj.containsKey("expires_at")) {
        base.expiresAt
    } else if (obj["expires_at"] is JsonNull) {
        0L
    } else {
        val value = (obj["expires_at"] as? JsonPrimitive)?.longOrNull
            ?: toolFailure("invalid_argument", "oauth.expires_at 必须是整数或 null", "field" to "oauth.expires_at")
        if (value < 0) toolFailure("invalid_argument", "oauth.expires_at 不能为负数", "field" to "oauth.expires_at")
        value
    }
    return base.copy(
        enabled = if (obj.containsKey("enabled")) {
            obj.boolFieldValue("enabled") ?: false
        } else {
            base.enabled
        },
        clientId = clientId,
        clientSecret = clientSecret,
        authorizationEndpoint = authorizationEndpoint,
        tokenEndpoint = tokenEndpoint,
        registrationEndpoint = registrationEndpoint,
        redirectUri = redirectUri,
        scope = scope,
        accessToken = accessToken,
        refreshToken = refreshToken,
        expiresAt = expiresAt,
    )
}

private fun McpOAuthState.clearSecrets(): McpOAuthState = copy(
    clientSecret = null,
    accessToken = null,
    refreshToken = null,
    expiresAt = 0L,
)

internal fun validateMcpConfig(config: McpServerConfig): List<McpConfigIssue> {
    val issues = mutableListOf<McpConfigIssue>()
    val common = config.commonOptions
    if (common.name.isBlank()) {
        issues += McpConfigIssue("name", "required", "服务器名称不能为空")
    } else if (common.name.length > 80) {
        issues += McpConfigIssue("name", "too_long", "服务器名称不能超过 80 字符")
    } else if (!common.name.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }) {
        issues += McpConfigIssue(
            "name",
            "invalid_chars",
            "服务器名称只能包含 ASCII 字母和数字，以兼容聊天工具名称约束",
        )
    }
    if (config is McpServerConfig.StdioTransportServer) {
        val command = config.command.trim()
        if (command.isEmpty()) {
            issues += McpConfigIssue("command", "required", "stdio 服务器必须填写要执行的命令")
        } else if (command.length > 4096) {
            issues += McpConfigIssue("command", "too_long", "命令不能超过 4096 字符")
        } else if (command.any { it == '\u0000' || it == '\r' || it == '\n' }) {
            issues += McpConfigIssue("command", "invalid", "命令不能包含换行或空字符")
        }
        if (config.args.size > 64) {
            issues += McpConfigIssue("args", "too_many", "args 最多 64 项")
        }
        config.args.forEachIndexed { index, arg ->
            if (arg.length > 4096 || arg.any { it == '\u0000' }) {
                issues += McpConfigIssue("args[$index]", "invalid", "参数包含非法字符或超过 4096 字符")
            }
        }
        val envNameRegex = Regex("^[A-Za-z_][A-Za-z0-9_]*$")
        val seenEnv = mutableSetOf<String>()
        config.env.forEachIndexed { index, (name, value) ->
            when {
                !envNameRegex.matches(name) -> issues += McpConfigIssue(
                    "env[$index].name",
                    "invalid",
                    "环境变量名称不合法：$name",
                )
                !seenEnv.add(name.lowercase(Locale.ROOT)) -> issues += McpConfigIssue(
                    "env",
                    "duplicate",
                    "存在重复环境变量：$name",
                )
                value.any { it == '\u0000' || it == '\r' || it == '\n' } ->
                    issues += McpConfigIssue("env[$index]", "invalid", "环境变量 $name 的值包含非法字符")
                value.length > 8192 ->
                    issues += McpConfigIssue("env[$index]", "too_long", "环境变量 $name 的值超过 8192 字符")
                McpSecretPolicy.isSensitiveEnv(name) && value == MCP_MASKED_SECRET ->
                    issues += McpConfigIssue(
                        "env[$index]",
                        "placeholder",
                        "敏感环境变量 $name 仍包含脱敏占位符，请提供真实值",
                    )
                McpSecretPolicy.isSensitiveEnv(name) && McpSecretPolicy.isEncryptedValue(value) ->
                    issues += McpConfigIssue("env[$index]", "unresolved_secret", "环境变量 $name 仍是未解码密文")
            }
        }
        if (config.cwd.isNotBlank() && config.cwd.length > 4096) {
            issues += McpConfigIssue("cwd", "too_long", "工作目录不能超过 4096 字符")
        }
    } else {
        validateHttpUrl(config.serverUrl, "url", issues)
        if (McpSecretPolicy.hasUrlPlaceholder(config.serverUrl)) {
            issues += McpConfigIssue(
                "url",
                "placeholder",
                "URL 中仍有脱敏占位符，无法保存；请提供真实值或覆盖已有服务器以复用旧凭据",
            )
        }
    }
    validateRange(common.connectTimeoutSeconds, "connect_timeout_seconds", 1, 3600, issues)
    validateRange(common.readTimeoutSeconds, "read_timeout_seconds", 1, 3600, issues)
    validateRange(common.writeTimeoutSeconds, "write_timeout_seconds", 1, 3600, issues)
    validateRange(common.callTimeoutSeconds, "call_timeout_seconds", 1, 3600, issues)
    validateRange(common.maxReconnectAttempts, "max_reconnect_attempts", 0, 20, issues)
    validateLongRange(common.reconnectBaseDelayMs, "reconnect_base_delay_ms", 100, 600_000, issues)
    validateLongRange(common.reconnectMaxDelayMs, "reconnect_max_delay_ms", 100, 600_000, issues)
    val baseDelay = common.reconnectBaseDelayMs
    val maxDelay = common.reconnectMaxDelayMs
    if (baseDelay != null && maxDelay != null && baseDelay > maxDelay) {
        issues += McpConfigIssue(
            "reconnect_base_delay_ms",
            "range",
            "reconnect_base_delay_ms 不能大于 reconnect_max_delay_ms",
        )
    }
    common.headers.forEachIndexed { index, (name, value) ->
        runCatching {
            validateHeaderName(name, "headers[$index].name")
            if (value.any { it == '\r' || it == '\n' || it == '\u0000' }) error("包含非法字符")
            if (value.length > 8192) error("超过 8192 字符")
            if (isSensitiveHeader(name) && value == MCP_MASKED_SECRET) {
                error("敏感请求头仍包含脱敏占位符，请提供真实值")
            }
            if (isSensitiveHeader(name) && McpSecretPolicy.isEncryptedValue(value)) {
                error("敏感请求头是未解码密文，无法保存")
            }
        }.onFailure { error ->
            val code = if (error.message?.contains("脱敏占位符") == true) "placeholder" else "invalid"
            issues += McpConfigIssue("headers[$index]", code, error.message ?: "请求头不合法")
        }
    }
    val duplicateHeaders = common.headers
        .groupBy { it.first.lowercase(Locale.ROOT) }
        .filterValues { it.size > 1 }
        .keys
    if (duplicateHeaders.isNotEmpty()) {
        issues += McpConfigIssue("headers", "duplicate", "存在重复请求头：${duplicateHeaders.joinToString()}")
    }
    common.oauth?.let { oauth ->
        listOf(
            "oauth.authorization_endpoint" to oauth.authorizationEndpoint,
            "oauth.token_endpoint" to oauth.tokenEndpoint,
            "oauth.registration_endpoint" to oauth.registrationEndpoint,
        ).forEach { (field, url) ->
            if (!url.isNullOrBlank()) {
                validateHttpUrl(url, field, issues, requireHttpsUnlessLoopback = true)
            }
        }
        if (!oauth.redirectUri.isNullOrBlank()) {
            validateHttpUrl(
                oauth.redirectUri,
                "oauth.redirect_uri",
                issues,
                requireHttpsUnlessLoopback = true,
            )
        }
        listOf(
            "oauth.client_secret" to oauth.clientSecret,
            "oauth.access_token" to oauth.accessToken,
            "oauth.refresh_token" to oauth.refreshToken,
        ).forEach { (field, value) ->
            if (value == MCP_MASKED_SECRET) {
                issues += McpConfigIssue(
                    field,
                    "placeholder",
                    "OAuth 凭据仍包含脱敏占位符，请提供真实值或覆盖已有服务器以复用旧凭据",
                )
            } else if (McpSecretPolicy.isEncryptedValue(value)) {
                issues += McpConfigIssue(field, "unresolved_secret", "OAuth 凭据仍是未解码密文")
            }
        }
        if (oauth.expiresAt < 0) {
            issues += McpConfigIssue("oauth.expires_at", "range", "oauth.expires_at 不能为负数")
        }
    }
    return issues
}

private fun validateRange(
    value: Int?,
    field: String,
    min: Int,
    max: Int,
    issues: MutableList<McpConfigIssue>,
) {
    if (value != null && value !in min..max) {
        issues += McpConfigIssue(field, "range", "$field 必须在 $min 到 $max 之间")
    }
}

private fun validateLongRange(
    value: Long?,
    field: String,
    min: Long,
    max: Long,
    issues: MutableList<McpConfigIssue>,
) {
    if (value != null && value !in min..max) {
        issues += McpConfigIssue(field, "range", "$field 必须在 $min 到 $max 之间")
    }
}

private fun validateHttpUrl(
    value: String,
    field: String,
    issues: MutableList<McpConfigIssue>,
    requireHttpsUnlessLoopback: Boolean = false,
) {
    runCatching {
        val uri = URI(value.trim())
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "https" && scheme != "http") {
            error("URL 必须使用 http:// 或 https://")
        }
        if (uri.host.isNullOrBlank()) error("缺少主机名")
        if (requireHttpsUnlessLoopback && scheme == "http" && !isLoopbackHost(uri.host)) {
            error("非本机 OAuth 端点和回调地址必须使用 HTTPS；仅 localhost/127.0.0.1/::1 允许 HTTP")
        }
        if (uri.userInfo != null) error("URL 不应内嵌用户名或密码，请改用请求头或 OAuth")
        if (value.length > 4096) error("URL 超过 4096 字符")
    }.onFailure { error ->
        issues += McpConfigIssue(field, "invalid_url", error.message ?: "URL 不合法")
    }
}

private fun isLoopbackHost(host: String?): Boolean =
    host.equals("localhost", ignoreCase = true) ||
        (host?.startsWith("127.") == true) ||
        host == "::1" ||
        host == "[::1]" ||
        host?.endsWith(".localhost", ignoreCase = true) == true

private fun validateOptionalHttpUrl(
    value: String,
    field: String,
    requireHttpsUnlessLoopback: Boolean = false,
) {
    val issues = mutableListOf<McpConfigIssue>()
    validateHttpUrl(value, field, issues, requireHttpsUnlessLoopback)
    issues.firstOrNull()?.let { toolFailure("invalid_argument", it.message, "field" to field) }
}

internal fun McpServerConfig.transportName(): String = when (this) {
    is McpServerConfig.SseTransportServer -> "sse"
    is McpServerConfig.StreamableHTTPServer -> "streamable_http"
    is McpServerConfig.StdioTransportServer -> "stdio"
}

internal fun sanitizeMcpUrl(url: String): String {
    return McpSecretPolicy.sanitizeUrl(url)
}

internal fun sanitizeMcpHeaders(
    headers: List<Pair<String, String>>,
    failures: List<McpSecretFailure> = emptyList(),
): JsonArray =
    JsonArray(
        headers.map { (name, value) ->
            val secret = isSensitiveHeader(name)
            val decryptionFailed = failures.any {
                it.kind == "header" && it.key.equals(name, ignoreCase = true)
            }
            obj(
                "name" to name,
                "value" to if (secret && value.isNotEmpty()) MCP_MASKED_SECRET else value,
                "secret" to secret,
                "configured" to value.isNotEmpty(),
                "decryption_failed" to decryptionFailed,
            )
        },
    )

internal fun sanitizeMcpOAuth(
    oauth: McpOAuthState?,
    failures: List<McpSecretFailure> = emptyList(),
): JsonElement {
    if (oauth == null) return JsonNull
    val failedFields = failures
        .filter { it.kind == "oauth" }
        .map { it.key.lowercase(Locale.ROOT) }
        .toSet()
    return buildJsonObject {
        put("enabled", oauth.enabled)
        put("authorized", oauth.isAuthorized)
        put("client_id", oauth.clientId)
        put("client_secret", oauth.clientSecret?.takeIf { it.isNotBlank() }?.let { MCP_MASKED_SECRET })
        put("authorization_endpoint", oauth.authorizationEndpoint)
        put("token_endpoint", oauth.tokenEndpoint)
        put("registration_endpoint", oauth.registrationEndpoint)
        put("redirect_uri", oauth.redirectUri)
        put("scope", oauth.scope)
        put("access_token", oauth.accessToken?.takeIf { it.isNotBlank() }?.let { MCP_MASKED_SECRET })
        put("refresh_token", oauth.refreshToken?.takeIf { it.isNotBlank() }?.let { MCP_MASKED_SECRET })
        put("expires_at", oauth.expiresAt)
        put(
            "configured_secrets",
            obj(
                "client_secret" to !oauth.clientSecret.isNullOrBlank(),
                "access_token" to !oauth.accessToken.isNullOrBlank(),
                "refresh_token" to !oauth.refreshToken.isNullOrBlank(),
            ),
        )
        put("decryption_failed_secrets", failedFields.sorted().toJsonArrayCompat())
    }
}

internal fun sanitizeMcpConfigCore(config: McpServerConfig): JsonObject = buildJsonObject {
    val common = config.commonOptions
    put("id", config.id.toString())
    put("name", common.name)
    put("url", sanitizeMcpUrl(config.serverUrl))
    put("transport", config.transportName())
    if (config is McpServerConfig.StdioTransportServer) {
        put("command", config.command)
        put("args", JsonArray(config.args.map(::JsonPrimitive)))
        put(
            "env",
            JsonArray(
                config.env.map { (name, value) ->
                    obj(
                        "name" to name,
                        "value" to if (McpSecretPolicy.isSensitiveEnv(name) && value.isNotEmpty()) {
                            MCP_MASKED_SECRET
                        } else {
                            value
                        },
                        "secret" to McpSecretPolicy.isSensitiveEnv(name),
                        "configured" to value.isNotEmpty(),
                    )
                },
            ),
        )
        put("cwd", config.cwd)
    }
    put("enabled", common.enable)
    put("headers", sanitizeMcpHeaders(common.headers, common.secretFailures))
    put("oauth", sanitizeMcpOAuth(common.oauth, common.secretFailures))
    put("decryption_failures", McpSecretCodec.decryptionFailureFields(config).toJsonArrayCompat())
    put("revision", config.configFingerprint())
    put("fingerprint", config.configFingerprint())
    put("authentication_methods", authenticationMethods(config).toJsonArrayCompat())
    put("connect_timeout_seconds", common.connectTimeoutSeconds)
    put("read_timeout_seconds", common.readTimeoutSeconds)
    put("write_timeout_seconds", common.writeTimeoutSeconds)
    put("call_timeout_seconds", common.callTimeoutSeconds)
    put("max_reconnect_attempts", common.maxReconnectAttempts)
    put("reconnect_base_delay_ms", common.reconnectBaseDelayMs)
    put("reconnect_max_delay_ms", common.reconnectMaxDelayMs)
    put("follow_redirects", common.followRedirects)
}

private fun authenticationMethods(config: McpServerConfig): List<String> = buildList {
    val hasAuthHeader = config.commonOptions.headers.any { it.first.equals("Authorization", ignoreCase = true) }
    val oauthEnabled = config.commonOptions.oauth?.enabled == true
    if (oauthEnabled) add("oauth")
    if (hasAuthHeader) add("authorization_header")
    if (isEmpty()) add("none")
}

private fun List<String>.toJsonArrayCompat(): JsonArray = JsonArray(map(::JsonPrimitive))

internal fun McpServerConfig.statusJson(status: McpStatus, updatedAt: Long?): JsonObject = obj(
    "state" to status.stateName(),
    "last_checked_at" to updatedAt?.let { Instant.ofEpochMilli(it).toString() },
    "last_checked_at_ms" to updatedAt,
    "error" to when (status) {
        is McpStatus.Error -> {
            val safeMessage = redactSecretsFromMessage(this, status.message)
            val safeDetail = redactSecretsFromMessage(this, status.detail.orEmpty())
            obj(
                "category" to McpFailureClassifier
                    .classifyMessage(safeMessage, safeDetail, this)
                    .category,
                "message" to safeMessage,
            )
        }
        McpStatus.NeedsAuthorization -> obj(
            "category" to "auth_error",
            "message" to "需要 OAuth 授权",
        )
        else -> null
    },
    "reconnect_attempt" to (status as? McpStatus.Reconnecting)?.attempt,
    "reconnect_max_attempts" to (status as? McpStatus.Reconnecting)?.maxAttempts,
)

internal fun McpStatus.stateName(): String = when (this) {
    McpStatus.Idle -> "idle"
    McpStatus.Connecting -> "connecting"
    McpStatus.Connected -> "connected"
    is McpStatus.Reconnecting -> "reconnecting"
    is McpStatus.Error -> "error"
    McpStatus.NeedsAuthorization -> "needs_authorization"
    McpStatus.Authorizing -> "authorizing"
}

internal fun sanitizeMcpServer(
    config: McpServerConfig,
    status: McpStatus,
    updatedAt: Long?,
    includeTools: Boolean,
): JsonObject {
    val tools = config.commonOptions.tools
    return buildJsonObject {
        sanitizeMcpConfigCore(config).forEach { (key, value) -> put(key, value) }
        put("tool_count", tools.size)
        put("enabled_tool_count", tools.count { it.enable })
        put("connection", config.statusJson(status, updatedAt))
        put(
            "client_editable_fields",
            listOf(
                "name", "url", "transport", "enabled", "headers", "oauth",
                "connect_timeout_seconds", "read_timeout_seconds", "write_timeout_seconds",
                "call_timeout_seconds", "max_reconnect_attempts", "reconnect_base_delay_ms",
                "reconnect_max_delay_ms", "follow_redirects",
            ).toJsonArrayCompat(),
        )
        put(
            "read_only_fields",
            listOf("id", "tool_count", "enabled_tool_count", "connection", "input_schema", "output_description")
                .toJsonArrayCompat(),
        )
        put(
            "server_controlled_fields",
            listOf("tool names", "tool descriptions", "input schema", "output schema", "allow list", "call limits")
                .toJsonArrayCompat(),
        )
        put("allow_list_supported", false)
        put("call_limit_supported", false)
        put("tool_approval_enforced", false)
        if (includeTools) {
            put("tools", JsonArray(tools.map { it.summaryJson() }))
        }
    }
}

internal fun McpTool.summaryJson(): JsonObject = obj(
    "name" to name,
    "description" to description,
    "enabled" to enable,
    "needs_approval" to needsApproval,
)

internal fun McpTool.detailJson(includeSchema: Boolean): JsonObject = buildJsonObject {
    put("name", name)
    put("description", description)
    put("enabled", enable)
    put("needs_approval", needsApproval)
    put("output_description", null as String?)
    put("output_schema", outputSchema ?: JsonNull)
    put("client_editable_fields", listOf("enabled").toJsonArrayCompat())
    put("read_only_fields", listOf("name", "description", "input_schema", "output_description").toJsonArrayCompat())
    put(
        "server_controlled_fields",
        listOf("name", "description", "input_schema", "output_schema", "allow_list", "call_limit")
            .toJsonArrayCompat(),
    )
    put("allow_list_supported", false)
    put("call_limit_supported", false)
    put("approval_enforced", false)
    put("approval_note", "当前版本已取消工具审批，ChatToolFactory 固定 needsApproval=false；该字段仅保留历史兼容。")
    if (includeSchema) {
        put("input_schema", McpSchemaTools.run { inputSchema.toJsonElement(rawInputSchema) })
        val readable = McpSchemaTools.readable(inputSchema, rawInputSchema)
        put(
            "parameters_readable",
            JsonArray(
                readable.fields.map { field ->
                    obj(
                        "path" to field.path,
                        "name" to field.name,
                        "type" to field.type,
                        "required" to field.required,
                        "nullable" to field.nullable,
                        "description" to field.description,
                        "default" to field.defaultValue,
                        "enum" to field.enumValues,
                        "constraints" to field.constraints,
                    )
                },
            ),
        )
        put("readable_truncated", readable.truncated)
    }
}

internal data class McpConfigDiff(
    val changedFields: List<String>,
    val changes: List<JsonObject>,
    val secretFieldsChanged: List<String>,
)

internal fun diffMcpConfigs(before: McpServerConfig, after: McpServerConfig): McpConfigDiff {
    val changed = mutableListOf<String>()
    val changes = mutableListOf<JsonObject>()
    val secretChanged = mutableListOf<String>()
    val oldCore = sanitizeMcpConfigCore(before)
    val newCore = sanitizeMcpConfigCore(after)
    val scalarFields = listOf(
        "name", "url", "transport", "enabled",
        "connect_timeout_seconds", "read_timeout_seconds", "write_timeout_seconds",
        "call_timeout_seconds", "max_reconnect_attempts",
        "reconnect_base_delay_ms", "reconnect_max_delay_ms", "follow_redirects",
        "decryption_failures",
    )
    scalarFields.forEach { field ->
        if (oldCore[field] != newCore[field]) {
            changed += field
            changes += obj("field" to field, "before" to oldCore[field], "after" to newCore[field])
        }
    }
    if (before.commonOptions.headers != after.commonOptions.headers) {
        changed += "headers"
        val secretHeaderChanged = secretHeaderNames(before.commonOptions.headers) !=
            secretHeaderNames(after.commonOptions.headers) ||
            before.commonOptions.headers.any { (name, value) ->
                isSensitiveHeader(name) && after.commonOptions.headers
                    .firstOrNull { it.first.equals(name, ignoreCase = true) }?.second != value
            }
        if (secretHeaderChanged) secretChanged += "headers"
        changes += obj(
            "field" to "headers",
            "before" to sanitizeMcpHeaders(
                before.commonOptions.headers,
                before.commonOptions.secretFailures,
            ),
            "after" to sanitizeMcpHeaders(
                after.commonOptions.headers,
                after.commonOptions.secretFailures,
            ),
            "secret_changed" to secretHeaderChanged,
        )
    }
    if (before.commonOptions.oauth != after.commonOptions.oauth) {
        changed += "oauth"
        val diff = oauthDiff(before.commonOptions.oauth, after.commonOptions.oauth)
        if (diff.secretChanged) secretChanged += "oauth"
        changes += obj(
            "field" to "oauth",
            "before" to diff.before,
            "after" to diff.after,
            "secret_changed" to diff.secretChanged,
        )
    }
    return McpConfigDiff(changed, changes, secretChanged)
}

private fun secretHeaderNames(headers: List<Pair<String, String>>): List<String> =
    headers.filter { isSensitiveHeader(it.first) }.map { it.first.lowercase(Locale.ROOT) }.sorted()

private data class OAuthDiff(
    val before: JsonElement,
    val after: JsonElement,
    val secretChanged: Boolean,
)

private fun oauthDiff(before: McpOAuthState?, after: McpOAuthState?): OAuthDiff {
    val secretFields = listOf("client_secret", "access_token", "refresh_token")
    val secretChanged = when {
        before == null && after == null -> false
        before == null || after == null -> true
        else -> before.clientSecret != after.clientSecret ||
            before.accessToken != after.accessToken ||
            before.refreshToken != after.refreshToken
    }
    fun render(state: McpOAuthState?, beforeSide: Boolean): JsonElement {
        if (state == null) return JsonNull
        return buildJsonObject {
            put("enabled", state.enabled)
            put("authorized", state.isAuthorized)
            put("client_id", state.clientId)
            put("client_secret", secretMarker(before?.clientSecret, state.clientSecret, beforeSide))
            put("authorization_endpoint", state.authorizationEndpoint)
            put("token_endpoint", state.tokenEndpoint)
            put("registration_endpoint", state.registrationEndpoint)
            put("redirect_uri", state.redirectUri)
            put("scope", state.scope)
            put("access_token", secretMarker(before?.accessToken, state.accessToken, beforeSide))
            put("refresh_token", secretMarker(before?.refreshToken, state.refreshToken, beforeSide))
            put("expires_at", state.expiresAt)
        }
    }
    return OAuthDiff(render(before, true), render(after, false), secretChanged)
}

private fun secretMarker(before: String?, after: String?, beforeSide: Boolean): String? {
    if (beforeSide) {
        return when {
            before.isNullOrBlank() -> null
            before != after -> "已更换（脱敏）"
            else -> MCP_MASKED_SECRET
        }
    }
    return when {
        after.isNullOrBlank() -> null
        before != after -> when {
            before.isNullOrBlank() -> "已设置（脱敏）"
            else -> "已更换（脱敏）"
        }
        else -> MCP_MASKED_SECRET
    }
}

internal fun redactSecretsFromMessage(config: McpServerConfig, message: String): String {
    return McpSecretPolicy.redactConfigSecrets(config, message)
}

internal fun McpServerConfig.copyWithNewIdentity(
    newId: Uuid,
    newName: String,
): McpServerConfig {
    val clearedOAuth = commonOptions.oauth?.copy(
        accessToken = null,
        refreshToken = null,
        expiresAt = 0L,
    )
    val retainedFailures = commonOptions.secretFailures.filterNot { failure ->
        failure.kind == "oauth" && failure.key.lowercase(Locale.ROOT) in
            setOf("access_token", "refresh_token")
    }
    val common = commonOptions.copy(
        name = newName,
        oauth = clearedOAuth,
        secretFailures = retainedFailures,
    )
    return when (this) {
        is McpServerConfig.SseTransportServer -> copy(id = newId, commonOptions = common)
        is McpServerConfig.StreamableHTTPServer -> copy(id = newId, commonOptions = common)
        is McpServerConfig.StdioTransportServer -> copy(id = newId, commonOptions = common)
    }
}

internal fun McpServerConfig.toExportPackage(): JsonObject = buildJsonObject {
    val server = this@toExportPackage
    val common = server.commonOptions
    put("format", MCP_PACKAGE_FORMAT)
    put("name", common.name)
    put("url", sanitizeMcpUrl(server.serverUrl))
    put("transport", server.transportName())
    if (server is McpServerConfig.StdioTransportServer) {
        put("command", server.command)
        put("args", JsonArray(server.args.map(::JsonPrimitive)))
        put(
            "env",
            JsonObject(
                server.env.filterNot { McpSecretPolicy.isSensitiveEnv(it.first) }
                    .associate { it.first to JsonPrimitive(it.second) },
            ),
        )
        put(
            "redacted_env",
            JsonArray(
                server.env.filter { McpSecretPolicy.isSensitiveEnv(it.first) }.map { JsonPrimitive(it.first) },
            ),
        )
        put("cwd", server.cwd)
    }
    put("enabled", common.enable)
    put(
        "headers",
        JsonArray(
            common.headers.filterNot { isSensitiveHeader(it.first) }.map { (name, value) ->
                obj("name" to name, "value" to value)
            },
        ),
    )
    put(
        "redacted_headers",
        JsonArray(common.headers.filter { isSensitiveHeader(it.first) }.map { JsonPrimitive(it.first) }),
    )
    put(
        "oauth",
        common.oauth?.let { oauth ->
            obj(
                "enabled" to oauth.enabled,
                "client_id" to oauth.clientId,
                "authorization_endpoint" to oauth.authorizationEndpoint,
                "token_endpoint" to oauth.tokenEndpoint,
                "registration_endpoint" to oauth.registrationEndpoint,
                "redirect_uri" to oauth.redirectUri,
                "scope" to oauth.scope,
            )
        } ?: JsonNull,
    )
    put(
        "redacted_oauth_secrets",
        JsonArray(listOf("client_secret", "access_token", "refresh_token").map(::JsonPrimitive)),
    )
    put(
        "tool_states",
        JsonArray(
            common.tools.map { tool ->
                obj("name" to tool.name, "enabled" to tool.enable)
            },
        ),
    )
    put("secrets_omitted", true)
    put("connect_timeout_seconds", common.connectTimeoutSeconds)
    put("read_timeout_seconds", common.readTimeoutSeconds)
    put("write_timeout_seconds", common.writeTimeoutSeconds)
    put("call_timeout_seconds", common.callTimeoutSeconds)
    put("max_reconnect_attempts", common.maxReconnectAttempts)
    put("reconnect_base_delay_ms", common.reconnectBaseDelayMs)
    put("reconnect_max_delay_ms", common.reconnectMaxDelayMs)
    put("follow_redirects", common.followRedirects)
}

internal fun McpServerConfig.configFingerprint(): String {
    val builder = StringBuilder()
    fun append(label: String, value: String?) {
        val text = value ?: "<null>"
        builder.append(label).append('=').append(text.length).append(':').append(text).append(';')
    }
    append("id", id.toString())
    append("transport", transportName())
    append("url", serverUrl)
    if (this is McpServerConfig.StdioTransportServer) {
        append("command", command)
        args.forEachIndexed { index, arg -> append("arg.$index", arg) }
        env.sortedWith(compareBy({ it.first }, { it.second })).forEach { (name, value) ->
            append("env.name", name)
            append("env.value", value)
        }
        append("cwd", cwd)
    }
    append("name", commonOptions.name)
    append("enabled", commonOptions.enable.toString())
    commonOptions.headers
        .sortedWith(compareBy({ it.first.lowercase(Locale.ROOT) }, { it.second }))
        .forEach { (name, value) ->
            append("header.name", name.lowercase(Locale.ROOT))
            append("header.value", value)
        }
    commonOptions.oauth?.let { oauth ->
        append("oauth.enabled", oauth.enabled.toString())
        append("oauth.client_id", oauth.clientId)
        append("oauth.client_secret", oauth.clientSecret)
        append("oauth.authorization_endpoint", oauth.authorizationEndpoint)
        append("oauth.token_endpoint", oauth.tokenEndpoint)
        append("oauth.registration_endpoint", oauth.registrationEndpoint)
        append("oauth.redirect_uri", oauth.redirectUri)
        append("oauth.scope", oauth.scope)
        append("oauth.access_token", oauth.accessToken)
        append("oauth.refresh_token", oauth.refreshToken)
        append("oauth.expires_at", oauth.expiresAt.toString())
    }
    append("connect_timeout", commonOptions.connectTimeoutSeconds?.toString())
    append("read_timeout", commonOptions.readTimeoutSeconds?.toString())
    append("write_timeout", commonOptions.writeTimeoutSeconds?.toString())
    append("call_timeout", commonOptions.callTimeoutSeconds?.toString())
    append("max_reconnect", commonOptions.maxReconnectAttempts?.toString())
    append("reconnect_base", commonOptions.reconnectBaseDelayMs?.toString())
    append("reconnect_max", commonOptions.reconnectMaxDelayMs?.toString())
    append("follow_redirects", commonOptions.followRedirects?.toString())
    commonOptions.tools
        .sortedBy { it.name }
        .forEach { tool ->
            append("tool.name", tool.name)
            append("tool.enabled", tool.enable.toString())
            append("tool.description", tool.description)
            append(
                "tool.input_schema",
                McpSchemaTools.run { tool.inputSchema.toJsonElement(tool.rawInputSchema).toString() },
            )
            append("tool.output_schema", tool.outputSchema?.toString())
        }
    commonOptions.secretFailures
        .sortedWith(compareBy({ it.kind }, { it.key.lowercase(Locale.ROOT) }, { it.encryptedValue }))
        .forEach { failure ->
            append("secret_failure.kind", failure.kind)
            append("secret_failure.key", failure.key.lowercase(Locale.ROOT))
            append("secret_failure.value", failure.encryptedValue)
        }
    return sha256Hex(builder.toString().toByteArray(Charsets.UTF_8))
}

internal fun parseExpectedRevision(args: JsonObject): String? {
    val revision = args.stringField("expected_revision")?.trim()?.takeIf { it.isNotEmpty() }
    val fingerprint = args.stringField("expected_fingerprint")?.trim()?.takeIf { it.isNotEmpty() }
    if (revision != null && fingerprint != null && !revision.equals(fingerprint, ignoreCase = true)) {
        toolFailure(
            "invalid_argument",
            "expected_revision 与 expected_fingerprint 不一致",
        )
    }
    return revision ?: fingerprint
}

internal fun requireExpectedRevision(current: McpServerConfig, expected: String?) {
    if (expected == null) return
    val actual = current.configFingerprint()
    if (!actual.equals(expected, ignoreCase = true)) {
        toolFailure(
            "conflict",
            "MCP 服务器配置已被修改，请重新读取后再操作",
            "expected_revision" to expected,
            "actual_revision" to actual,
            "server_id" to current.id.toString(),
        )
    }
}

internal data class McpImportMerge(
    val config: McpServerConfig,
    val warnings: List<String>,
    val preservedHeaders: List<String>,
    val preservedOAuthSecrets: List<String>,
    val restoredToolStates: Int,
    val urlOverridden: Boolean,
)

/**
 * 将配置包与现有服务器（覆盖导入时）合并。
 *
 * 配置包本身不包含任何敏感值；覆盖时仅在当前角色已有同一服务器、且
 * redacted_headers/redacted_oauth_secrets 指向旧配置时保留旧凭据。
 */
internal fun mergeImportedMcpConfig(
    current: McpServerConfig?,
    imported: McpServerConfig,
    packageObject: JsonObject,
    urlOverride: String? = null,
): McpImportMerge {
    val warnings = mutableListOf<String>()
    val preservedHeaders = mutableListOf<String>()
    val preservedOAuthSecrets = mutableListOf<String>()
    val urlOverridden = !urlOverride.isNullOrBlank()
    var url = if (urlOverridden) urlOverride!!.trim() else imported.serverUrl
    if (!urlOverridden && current != null && McpSecretPolicy.hasUrlPlaceholder(url)) {
        val resolution = McpSecretPolicy.replaceMaskedQueryValues(url, current.serverUrl)
        url = resolution.url
        if (resolution.resolvedKeys.isNotEmpty()) {
            warnings += "已从现有配置保留 URL 查询凭据：${resolution.resolvedKeys.joinToString()}"
        }
    }
    if (urlOverridden) {
        warnings += "已使用顶层 url 覆盖配置包中的服务器地址"
    }

    val redactedHeaderNames = packageObject.stringListField("redacted_headers").orEmpty()
    val headers = imported.commonOptions.headers.toMutableList()
    if (current != null) {
        redactedHeaderNames.forEach { requestedName ->
            val importedIndex = headers.indexOfFirst { it.first.equals(requestedName, ignoreCase = true) }
            val currentHeader = current.commonOptions.headers.firstOrNull {
                it.first.equals(requestedName, ignoreCase = true) &&
                    it.second.isNotBlank() &&
                    it.second != MCP_MASKED_SECRET &&
                    !McpSecretPolicy.isEncryptedValue(it.second)
            }
            if (currentHeader == null) {
                warnings += "未找到可保留的敏感请求头：$requestedName"
            } else if (importedIndex >= 0) {
                if (headers[importedIndex].second == MCP_MASKED_SECRET) {
                    headers[importedIndex] = headers[importedIndex].first to currentHeader.second
                    preservedHeaders += currentHeader.first
                }
            } else {
                headers += currentHeader
                preservedHeaders += currentHeader.first
            }
        }
        for (index in headers.indices) {
            val (name, value) = headers[index]
            if (isSensitiveHeader(name) && value == MCP_MASKED_SECRET) {
                val currentHeader = current.commonOptions.headers.firstOrNull {
                    it.first.equals(name, ignoreCase = true) &&
                        it.second.isNotBlank() &&
                        it.second != MCP_MASKED_SECRET &&
                        !McpSecretPolicy.isEncryptedValue(it.second)
                }
                if (currentHeader != null) {
                    preservedHeaders += currentHeader.first
                    headers[index] = name to currentHeader.second
                }
            }
        }
    }

    val redactedOAuthFields = packageObject.stringListField("redacted_oauth_secrets")
        .orEmpty()
        .map { it.lowercase(Locale.ROOT) }
        .toSet()
    val secretsOmitted = packageObject.boolFieldValue("secrets_omitted") ?: false
    val currentOAuth = current?.commonOptions?.oauth
    var mergedOAuth = imported.commonOptions.oauth
    if (mergedOAuth != null) {
        val importedOAuth = mergedOAuth
        val sameClient = importedOAuth.clientId != null && importedOAuth.clientId == currentOAuth?.clientId
        fun preserve(field: String): String? {
            if (!sameClient || currentOAuth == null) return null
            val existing = currentOAuth.secretField(field)
            if (existing.isNullOrBlank() ||
                existing == MCP_MASKED_SECRET ||
                McpSecretPolicy.isEncryptedValue(existing)
            ) {
                return null
            }
            preservedOAuthSecrets += field
            return existing
        }
        var clientSecret = importedOAuth.clientSecret
        var accessToken = importedOAuth.accessToken
        var refreshToken = importedOAuth.refreshToken
        if (clientSecret == MCP_MASKED_SECRET) {
            clientSecret = preserve("client_secret") ?: clientSecret
        } else if (clientSecret.isNullOrBlank() && (secretsOmitted || "client_secret" in redactedOAuthFields)) {
            clientSecret = preserve("client_secret") ?: clientSecret
            if (clientSecret.isNullOrBlank() && currentOAuth?.clientSecret?.isNotBlank() == true && !sameClient) {
                warnings += "OAuth client_id 已变化，未复用 client_secret"
            }
        }
        if (accessToken == MCP_MASKED_SECRET) {
            accessToken = preserve("access_token") ?: accessToken
        } else if (accessToken.isNullOrBlank() && (secretsOmitted || "access_token" in redactedOAuthFields)) {
            accessToken = preserve("access_token") ?: accessToken
            if (accessToken.isNullOrBlank() && currentOAuth?.accessToken?.isNotBlank() == true && !sameClient) {
                warnings += "OAuth client_id 已变化，未复用 access_token"
            }
        }
        if (refreshToken == MCP_MASKED_SECRET) {
            refreshToken = preserve("refresh_token") ?: refreshToken
        } else if (refreshToken.isNullOrBlank() && (secretsOmitted || "refresh_token" in redactedOAuthFields)) {
            refreshToken = preserve("refresh_token") ?: refreshToken
            if (refreshToken.isNullOrBlank() && currentOAuth?.refreshToken?.isNotBlank() == true && !sameClient) {
                warnings += "OAuth client_id 已变化，未复用 refresh_token"
            }
        }
        mergedOAuth = importedOAuth.copy(
            clientSecret = clientSecret,
            accessToken = accessToken,
            refreshToken = refreshToken,
        )
    }

    val importedToolStates = parseImportedToolStates(packageObject)
    val mergedTools = if (current != null) {
        val tools = current.commonOptions.tools.toMutableList()
        importedToolStates.forEach { (name, enabled) ->
            val index = tools.indexOfFirst { it.name == name }
            if (index >= 0) {
                tools[index] = tools[index].copy(enable = enabled)
            } else {
                tools += McpTool(name = name, enable = enabled)
            }
        }
        tools
    } else {
        importedToolStates.map { (name, enabled) -> McpTool(name = name, enable = enabled) }
    }

    val failures = current?.commonOptions?.secretFailures.orEmpty().filter { failure ->
        when (failure.kind) {
            "header" -> headers.none {
                it.first.equals(failure.key, ignoreCase = true) && it.second.isNotBlank()
            }
            "oauth" -> mergedOAuth?.secretField(failure.key).isNullOrBlank()
            "query" -> McpSecretPolicy.queryValue(url, failure.key).isNullOrEmpty()
            else -> false
        }
    }
    val mergedCommon = imported.commonOptions.copy(
        headers = headers,
        oauth = mergedOAuth,
        tools = mergedTools,
        secretFailures = failures,
    )
    val mergedConfig = withMcpUrlAndCommon(
        config = imported,
        url = url,
        common = mergedCommon,
        id = current?.id ?: imported.id,
    )

    if (preservedHeaders.isNotEmpty()) {
        warnings += "已保留现有敏感请求头：${preservedHeaders.distinct().joinToString()}"
    }
    if (preservedOAuthSecrets.isNotEmpty()) {
        warnings += "已保留现有 OAuth 凭据：${preservedOAuthSecrets.distinct().joinToString()}"
    }
    if (secretsOmitted && current == null) {
        warnings += "配置包不包含密钥与 OAuth 令牌，导入后需重新填写受保护凭据"
    } else if (secretsOmitted && mergedOAuth != null && preservedOAuthSecrets.isEmpty()) {
        warnings += "配置包不包含 OAuth 密钥，且未复用现有凭据，请重新填写"
    }
    if (importedToolStates.isNotEmpty()) {
        warnings += "已恢复 ${importedToolStates.size} 个 MCP 工具的启停状态"
    }

    return McpImportMerge(
        config = mergedConfig,
        warnings = warnings,
        preservedHeaders = preservedHeaders.distinct(),
        preservedOAuthSecrets = preservedOAuthSecrets.distinct(),
        restoredToolStates = importedToolStates.size,
        urlOverridden = urlOverridden,
    )
}

private fun parseImportedToolStates(packageObject: JsonObject): List<Pair<String, Boolean>> {
    val element = packageObject["tool_states"] ?: packageObject["tools"] ?: return emptyList()
    if (element is JsonNull) return emptyList()
    val array = element as? JsonArray
        ?: toolFailure("invalid_argument", "package.tool_states 必须是数组", "field" to "package.tool_states")
    return array.mapIndexed { index, item ->
        val entry = item as? JsonObject
            ?: toolFailure("invalid_argument", "package.tool_states[$index] 必须是对象")
        val name = entry.nonBlankStringField("name")
            ?: toolFailure("invalid_argument", "package.tool_states[$index].name 必填")
        val enabled = entry.boolFieldValue("enabled")
            ?: toolFailure("invalid_argument", "package.tool_states[$index].enabled 必填")
        name to enabled
    }
}

private fun McpOAuthState.secretField(field: String): String? = when (field.lowercase(Locale.ROOT)) {
    "client_secret" -> clientSecret
    "access_token" -> accessToken
    "refresh_token" -> refreshToken
    else -> null
}

private fun withMcpUrlAndCommon(
    config: McpServerConfig,
    url: String,
    common: McpCommonOptions,
    id: Uuid = config.id,
): McpServerConfig = when (config) {
    is McpServerConfig.SseTransportServer -> config.copy(id = id, url = url, commonOptions = common)
    is McpServerConfig.StreamableHTTPServer -> config.copy(id = id, url = url, commonOptions = common)
    is McpServerConfig.StdioTransportServer -> config.copy(id = id, commonOptions = common)
}
