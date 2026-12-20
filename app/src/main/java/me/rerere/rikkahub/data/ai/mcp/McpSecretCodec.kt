package me.rerere.rikkahub.data.ai.mcp

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.rikkahub.utils.SecretCipher

internal const val MCP_MASKED_SECRET = "••••••••"
internal const val MCP_ENCRYPTED_PREFIX = "enc:"

internal interface McpSecretProtector {
    fun protect(plaintext: String): String
    fun unprotect(ciphertext: String): String
}

private object AndroidMcpSecretProtector : McpSecretProtector {
    override fun protect(plaintext: String): String = SecretCipher.encrypt(plaintext)
    override fun unprotect(ciphertext: String): String = SecretCipher.decrypt(ciphertext)
}

internal data class McpJsonRedaction(
    val sanitized: JsonElement,
    val redactedPaths: List<String>,
)

internal data class McpUrlPlaceholderMerge(
    val url: String,
    val resolvedKeys: List<String>,
    val unresolvedKeys: List<String>,
)

/**
 * MCP 敏感信息判定、脱敏与 URL 处理。
 *
 * [McpSecretCodec] 与工具层共用这一套判定，避免出现“保存时加密但工具读取明文”
 * 或相反的口径漂移。
 */
internal object McpSecretPolicy {
    private val WORD_SPLIT = Regex("[^A-Za-z0-9]+|(?<=[a-z0-9])(?=[A-Z])")
    private val SENSITIVE_COMPACT_FRAGMENTS = listOf(
        "authorization",
        "accesstoken",
        "refreshtoken",
        "idtoken",
        "authtoken",
        "bearertoken",
        "sessiontoken",
        "clientsecret",
        "apikey",
        "secret",
        "password",
        "passwd",
        "credential",
        "cookie",
        "privatekey",
        "signature",
    )
    private val SENSITIVE_WORDS = setOf(
        "authorization",
        "authentication",
        "auth",
        "cookie",
        "cookies",
        "setcookie",
        "apikey",
        "secret",
        "password",
        "passwd",
        "credential",
        "credentials",
        "signature",
        "privatekey",
    )
    private val TOKEN_COUNT_WORDS = setOf(
        "max", "min", "num", "number", "count", "total", "limit", "usage",
        "budget", "input", "output", "prompt", "completion", "context",
        "reasoning", "remaining", "window",
    )

    private fun wordsOf(key: String): List<String> =
        key.split(WORD_SPLIT).filter { it.isNotBlank() }.map { it.lowercase(Locale.ROOT) }

    private fun compactOf(key: String): String =
        key.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    private fun containsSecretToken(words: List<String>): Boolean {
        val index = words.indexOf("token")
        if (index < 0) return false
        val next = words.getOrNull(index + 1)
        if (next in setOf("count", "limit", "usage", "budget")) return false
        val prefix = words.take(index)
        if (prefix.isNotEmpty() && prefix.all { it in TOKEN_COUNT_WORDS }) return false
        return true
    }

    private fun isSensitiveKey(key: String, includeBareKeyWord: Boolean): Boolean {
        if (key.isBlank()) return false
        val words = wordsOf(key)
        val compact = compactOf(key)
        if (SENSITIVE_COMPACT_FRAGMENTS.any { it in compact }) return true
        if (words.any { it in SENSITIVE_WORDS }) return true
        if (containsSecretToken(words)) return true
        if (includeBareKeyWord) {
            if ("key" in words || "sig" in words) return true
            if (compact == "key" || compact == "sig") return true
        }
        return false
    }

    fun isSensitiveHeader(name: String): Boolean = isSensitiveKey(name, includeBareKeyWord = false)

    fun isSensitiveEnv(name: String): Boolean = isSensitiveKey(name, includeBareKeyWord = false)

    fun isSensitiveArgumentKey(name: String): Boolean = isSensitiveKey(name, includeBareKeyWord = false)

    fun isSensitiveQueryKey(key: String): Boolean {
        val decoded = runCatching {
            URLDecoder.decode(key, StandardCharsets.UTF_8)
        }.getOrDefault(key)
        return isSensitiveKey(decoded, includeBareKeyWord = true)
    }

    fun isEncryptedValue(value: String?): Boolean =
        value?.startsWith(MCP_ENCRYPTED_PREFIX) == true

    fun isUsableSecret(value: String?): Boolean =
        !value.isNullOrBlank() && !isEncryptedValue(value)

    private fun splitUrl(url: String): Triple<String, String?, String> {
        val hash = url.indexOf('#')
        val beforeHash = if (hash >= 0) url.substring(0, hash) else url
        val fragment = if (hash >= 0) url.substring(hash) else ""
        val question = beforeHash.indexOf('?')
        return if (question < 0) {
            Triple(beforeHash, null, fragment)
        } else {
            Triple(beforeHash.substring(0, question), beforeHash.substring(question + 1), fragment)
        }
    }

    private fun mapQueryPairs(
        query: String,
        transform: (keyRaw: String, valueRaw: String?, original: String) -> String,
    ): String {
        if (query.isEmpty()) return query
        return query.split('&').joinToString("&") { pair ->
            val separator = pair.indexOf('=')
            if (separator < 0) {
                transform(pair, null, pair)
            } else {
                transform(pair.substring(0, separator), pair.substring(separator + 1), pair)
            }
        }
    }

    private fun transformQuery(
        url: String,
        transform: (keyRaw: String, valueRaw: String?, original: String) -> String,
    ): String {
        val (base, query, fragment) = splitUrl(url)
        if (query == null) return url
        return "$base?${mapQueryPairs(query, transform)}$fragment"
    }

    fun transformUrlQueryValues(
        url: String,
        transform: (keyRaw: String, valueRaw: String, original: String) -> String,
    ): String = transformQuery(url) { keyRaw, valueRaw, original ->
        if (valueRaw == null) original else transform(keyRaw, valueRaw, original)
    }

    fun sanitizeUrl(url: String): String {
        if (url.isBlank()) return url
        return runCatching {
            transformQuery(url) { keyRaw, valueRaw, original ->
                if (!valueRaw.isNullOrEmpty() && isSensitiveQueryKey(keyRaw)) {
                    "$keyRaw=$MCP_MASKED_SECRET"
                } else {
                    original
                }
            }
        }.getOrElse {
            // 任何异常都不能回退到带明文查询参数的原始 URL。
            val (base, query, fragment) = splitUrl(url)
            when {
                query == null -> url
                query.isEmpty() -> "$base?$fragment"
                else -> "$base?[redacted]$fragment"
            }
        }
    }

    fun hasUrlPlaceholder(url: String): Boolean {
        val (_, query, _) = splitUrl(url)
        if (query == null) return false
        var found = false
        mapQueryPairs(query) { _, valueRaw, _ ->
            if (valueRaw?.contains(MCP_MASKED_SECRET) == true) found = true
            ""
        }
        return found
    }

    fun replaceMaskedQueryValues(url: String, currentUrl: String?): McpUrlPlaceholderMerge {
        if (!hasUrlPlaceholder(url)) {
            return McpUrlPlaceholderMerge(url, emptyList(), emptyList())
        }
        val currentValues = mutableMapOf<String, String>()
        if (!currentUrl.isNullOrBlank()) {
            val (_, currentQuery, _) = splitUrl(currentUrl)
            currentQuery?.let { query ->
                mapQueryPairs(query) { keyRaw, valueRaw, _ ->
                    if (valueRaw != null &&
                        valueRaw.isNotEmpty() &&
                        !isEncryptedValue(valueRaw) &&
                        isSensitiveQueryKey(keyRaw)
                    ) {
                        val normalizedKey = decodeQueryComponent(keyRaw).lowercase(Locale.ROOT)
                        currentValues[normalizedKey] = valueRaw
                    }
                    ""
                }
            }
        }
        val resolved = mutableListOf<String>()
        val unresolved = mutableListOf<String>()
        val replaced = transformQuery(url) { keyRaw, valueRaw, original ->
            if (valueRaw?.contains(MCP_MASKED_SECRET) == true) {
                val normalizedKey = decodeQueryComponent(keyRaw).lowercase(Locale.ROOT)
                val oldValue = currentValues[normalizedKey]
                if (!oldValue.isNullOrEmpty()) {
                    resolved += decodeQueryComponent(keyRaw)
                    "$keyRaw=$oldValue"
                } else {
                    unresolved += decodeQueryComponent(keyRaw)
                    original
                }
            } else {
                original
            }
        }
        return McpUrlPlaceholderMerge(replaced, resolved.distinct(), unresolved.distinct())
    }

    fun sensitiveQueryValues(url: String?): List<String> {
        if (url.isNullOrBlank()) return emptyList()
        val values = mutableListOf<String>()
        val (_, query, _) = splitUrl(url)
        query?.let { raw ->
            mapQueryPairs(raw) { keyRaw, valueRaw, _ ->
                if (!valueRaw.isNullOrBlank() && isSensitiveQueryKey(keyRaw)) {
                    values += valueRaw
                    val decoded = decodeQueryComponent(valueRaw)
                    if (decoded != valueRaw) values += decoded
                }
                ""
            }
        }
        runCatching {
            val uri = URI(url)
            val userInfo = uri.rawUserInfo
            if (!userInfo.isNullOrEmpty()) {
                val password = userInfo.substringAfter(':', "")
                if (password.isNotEmpty()) {
                    values += password
                    val decoded = decodeQueryComponent(password)
                    if (decoded != password) values += decoded
                }
            }
        }
        return values.filter { it.isNotBlank() && it != MCP_MASKED_SECRET }.distinct()
    }

    fun queryValue(url: String, key: String): String? {
        val (_, query, _) = splitUrl(url)
        if (query == null) return null
        var result: String? = null
        val wanted = decodeQueryComponent(key).lowercase(Locale.ROOT)
        mapQueryPairs(query) { keyRaw, valueRaw, _ ->
            if (decodeQueryComponent(keyRaw).lowercase(Locale.ROOT) == wanted && !valueRaw.isNullOrEmpty()) {
                result = valueRaw
            }
            ""
        }
        return result
    }

    fun replaceQueryValue(url: String, keyRaw: String, valueRaw: String): String {
        val wanted = decodeQueryComponent(keyRaw).lowercase(Locale.ROOT)
        var replaced = false
        val updated = transformQuery(url) { currentKeyRaw, _, original ->
            if (decodeQueryComponent(currentKeyRaw).lowercase(Locale.ROOT) == wanted) {
                replaced = true
                "$currentKeyRaw=$valueRaw"
            } else {
                original
            }
        }
        if (replaced) return updated
        val (base, query, fragment) = splitUrl(updated)
        val extra = "$keyRaw=$valueRaw"
        return if (query == null) {
            "$base?$extra$fragment"
        } else if (query.isEmpty()) {
            "$base?$extra$fragment"
        } else {
            "$base?$query&$extra$fragment"
        }
    }

    fun decodeQueryComponent(raw: String): String =
        runCatching { URLDecoder.decode(raw, StandardCharsets.UTF_8) }.getOrDefault(raw)

    fun resolveSecretQueryValues(
        config: McpServerConfig,
        resolver: (keyRaw: String, valueRaw: String) -> String?,
    ): String = transformQuery(config.serverUrl) { keyRaw, valueRaw, original ->
        if (valueRaw != null && isSensitiveQueryKey(keyRaw)) {
            val replaced = resolver(keyRaw, valueRaw)
            if (replaced != null) "$keyRaw=$replaced" else original
        } else {
            original
        }
    }

    fun runtimeSafeUrl(url: String, failures: List<McpSecretFailure>): String {
        val failedKeys = failures
            .filter { it.kind == "query" }
            .map { it.key.lowercase(Locale.ROOT) }
            .toSet()
        return transformQuery(url) { keyRaw, valueRaw, original ->
            when {
                valueRaw == null -> original
                isSensitiveQueryKey(keyRaw) &&
                    (valueRaw == MCP_MASKED_SECRET ||
                        isEncryptedValue(valueRaw) ||
                        decodeQueryComponent(keyRaw).lowercase(Locale.ROOT) in failedKeys) -> "$keyRaw="
                else -> original
            }
        }
    }

    fun redactJsonSecrets(element: JsonElement): McpJsonRedaction {
        val paths = mutableListOf<String>()
        fun walk(current: JsonElement, path: String): JsonElement = when (current) {
            is JsonObject -> JsonObject(
                current.mapValues { (key, value) ->
                    val childPath = if (path == "$") "$.$key" else "$path.$key"
                    if (isSensitiveArgumentKey(key) && value !is JsonNull) {
                        paths += childPath
                        JsonPrimitive(MCP_MASKED_SECRET)
                    } else {
                        walk(value, childPath)
                    }
                },
            )
            is JsonArray -> JsonArray(
                current.mapIndexed { index, value -> walk(value, "$path[$index]") },
            )
            else -> current
        }
        return McpJsonRedaction(
            sanitized = walk(element, "$"),
            redactedPaths = paths.distinct(),
        )
    }

    fun collectSecrets(config: McpServerConfig): List<String> {
        val secrets = mutableListOf<String>()
        fun addSecret(value: String?) {
            val raw = value?.takeIf { it.isNotBlank() } ?: return
            if (raw == MCP_MASKED_SECRET) return
            secrets += raw
            if (' ' in raw) {
                val tail = raw.substringAfter(' ').trim()
                if (tail.isNotEmpty()) secrets += tail
            }
        }
        config.commonOptions.headers.forEach { (name, value) ->
            if (isSensitiveHeader(name)) addSecret(value)
        }
        (config as? McpServerConfig.StdioTransportServer)?.env?.forEach { (name, value) ->
            if (isSensitiveEnv(name)) addSecret(value)
        }
        config.commonOptions.oauth?.let { oauth ->
            addSecret(oauth.clientSecret)
            addSecret(oauth.accessToken)
            addSecret(oauth.refreshToken)
        }
        sensitiveQueryValues(config.serverUrl).forEach(::addSecret)
        config.commonOptions.secretFailures.forEach { addSecret(it.encryptedValue) }
        return secrets.distinct().sortedByDescending { it.length }
    }

    fun redactLooseSecrets(message: String): String {
        var result = message
        result = BEARER_REGEX.replace(result) { match ->
            "${match.groupValues[1]}$MCP_MASKED_SECRET"
        }
        result = QUERY_PAIR_REGEX.replace(result) { match ->
            val separator = match.groupValues[1]
            val key = match.groupValues[2]
            if (isSensitiveQueryKey(key)) {
                "$separator$key=$MCP_MASKED_SECRET"
            } else {
                match.value
            }
        }
        result = HEADER_LINE_REGEX.replace(result) { match ->
            val indent = match.groupValues[1]
            val name = match.groupValues[2]
            val separator = match.groupValues[3]
            if (isSensitiveHeader(name)) {
                "$indent$name$separator$MCP_MASKED_SECRET"
            } else {
                match.value
            }
        }
        return result
    }

    fun redactConfigSecrets(config: McpServerConfig?, message: String): String {
        var result = redactLooseSecrets(message)
        if (config == null) return result
        collectSecrets(config).forEach { secret ->
            if (secret.isNotEmpty()) {
                result = result.replace(secret, MCP_MASKED_SECRET)
            }
        }
        return result
    }

    fun replaceLooseConnectionQueryValues(message: String): String = redactLooseSecrets(message)

    private val BEARER_REGEX = Regex("(?i)(\\b(?:bearer|basic|token)\\s+)([^\\s,;\"']+)")
    private val QUERY_PAIR_REGEX = Regex("(?i)([?&])([^=&#\\s]+)=([^&#\\s\"']+)")
    private val HEADER_LINE_REGEX = Regex(
        "(?m)^(\\s*)([A-Za-z0-9!#$%&'*+.^_`|~-]+)(\\s*:\\s*)(.+)$",
    )
}

/**
 * MCP 敏感配置在 DataStore 落盘前用 Android Keystore AES-GCM 加密。
 *
 * 内存中的 Settings 保存可用明文；盘上只保存 enc: 前缀密文。解密失败时，
 * 原密文移入 [McpCommonOptions.secretFailures] 且运行时字段被清空，不会把
 * 密文当成 token 发出去，也不会在下次保存时把原密文覆盖掉。
 */
internal object McpSecretCodec {
    fun encodeForStorage(
        servers: List<McpServerConfig>,
        protector: McpSecretProtector = AndroidMcpSecretProtector,
    ): List<McpServerConfig> = servers.map { encodeConfig(it, protector) }

    fun decodeForStorage(
        servers: List<McpServerConfig>,
        protector: McpSecretProtector = AndroidMcpSecretProtector,
    ): List<McpServerConfig> = servers.map { decodeConfig(it, protector) }

    fun decryptionFailureFields(config: McpServerConfig): List<String> =
        config.commonOptions.secretFailures.map { failure ->
            when (failure.kind) {
                "header" -> "headers.${failure.key}"
                "oauth" -> "oauth.${failure.key}"
                "query" -> "url.${failure.key}"
                else -> "${failure.kind}.${failure.key}"
            }
        }.distinct()

    fun runtimeSafeConfig(config: McpServerConfig): McpServerConfig {
        val common = config.commonOptions
        val failedOAuthKeys = common.secretFailures
            .filter { it.kind == "oauth" }
            .map { it.key.lowercase(Locale.ROOT) }
            .toSet()
        val failedHeaderKeys = common.secretFailures
            .filter { it.kind == "header" }
            .map { it.key.lowercase(Locale.ROOT) }
            .toSet()
        val headers = common.headers.filterNot { (name, value) ->
            value == MCP_MASKED_SECRET ||
                McpSecretPolicy.isEncryptedValue(value) ||
                name.lowercase(Locale.ROOT) in failedHeaderKeys
        }
        val failedEnvKeys = common.secretFailures
            .filter { it.kind == "env" }
            .map { it.key.lowercase(Locale.ROOT) }
            .toSet()
        val env = (config as? McpServerConfig.StdioTransportServer)?.env?.filterNot { (name, value) ->
            value == MCP_MASKED_SECRET ||
                McpSecretPolicy.isEncryptedValue(value) ||
                name.lowercase(Locale.ROOT) in failedEnvKeys
        }
        val oauth = common.oauth?.let { state ->
            state.copy(
                clientSecret = runtimeSecret(state.clientSecret, "client_secret", failedOAuthKeys),
                accessToken = runtimeSecret(state.accessToken, "access_token", failedOAuthKeys),
                refreshToken = runtimeSecret(state.refreshToken, "refresh_token", failedOAuthKeys),
            )
        }
        val safeCommon = common.copy(headers = headers, oauth = oauth)
        val safeUrl = McpSecretPolicy.runtimeSafeUrl(config.serverUrl, common.secretFailures)
        return withUrlAndCommon(config, safeUrl, safeCommon, env)
    }

    private fun runtimeSecret(value: String?, field: String, failedKeys: Set<String>): String? =
        value?.takeIf {
            it != MCP_MASKED_SECRET &&
                !McpSecretPolicy.isEncryptedValue(it) &&
                field !in failedKeys
        }

    private fun encodeConfig(
        config: McpServerConfig,
        protector: McpSecretProtector,
    ): McpServerConfig {
        val common = config.commonOptions
        val failures = reconcileFailures(config)
        val headers = common.headers.map { (name, value) ->
            if (McpSecretPolicy.isSensitiveHeader(name) &&
                value.isNotBlank() &&
                value != MCP_MASKED_SECRET
            ) {
                name to encryptValue(value, protector)
            } else {
                name to value
            }
        }
        val oauth = common.oauth?.let { state ->
            state.copy(
                clientSecret = state.clientSecret?.takeIf {
                    it.isNotBlank() && it != MCP_MASKED_SECRET
                }?.let { encryptValue(it, protector) },
                accessToken = state.accessToken?.takeIf {
                    it.isNotBlank() && it != MCP_MASKED_SECRET
                }?.let { encryptValue(it, protector) },
                refreshToken = state.refreshToken?.takeIf {
                    it.isNotBlank() && it != MCP_MASKED_SECRET
                }?.let { encryptValue(it, protector) },
            )
        }
        val url = McpSecretPolicy.transformUrlQueryValues(config.serverUrl) { keyRaw, valueRaw, original ->
            if (valueRaw.isNotEmpty() &&
                valueRaw != MCP_MASKED_SECRET &&
                McpSecretPolicy.isSensitiveQueryKey(keyRaw)
            ) {
                "$keyRaw=${encryptValue(valueRaw, protector)}"
            } else {
                original
            }
        }
        val encodedCommon = common.copy(
            headers = headers,
            oauth = oauth,
            secretFailures = failures,
        )
        val encodedEnv = (config as? McpServerConfig.StdioTransportServer)?.env?.map { (name, value) ->
            if (McpSecretPolicy.isSensitiveEnv(name) && value.isNotBlank() && value != MCP_MASKED_SECRET) {
                name to encryptValue(value, protector)
            } else {
                name to value
            }
        }
        return withUrlAndCommon(config, url, encodedCommon, encodedEnv)
    }

    private fun decodeConfig(
        config: McpServerConfig,
        protector: McpSecretProtector,
    ): McpServerConfig {
        val common = config.commonOptions
        val remainingFailures = mutableListOf<McpSecretFailure>()
        var headers = common.headers.toMutableList()
        var oauth = common.oauth
        var url = config.serverUrl
        var env = (config as? McpServerConfig.StdioTransportServer)?.env?.toMutableList()

        common.secretFailures.filter { it.encryptedValue.startsWith(MCP_ENCRYPTED_PREFIX) }
            .forEach { failure ->
                when (failure.kind) {
                    "header" -> {
                        val existingIndex = headers.indexOfFirst {
                            it.first.equals(failure.key, ignoreCase = true) && it.second.isNotBlank()
                        }
                        if (existingIndex >= 0) return@forEach
                        val decrypted = tryDecrypt(failure.encryptedValue, protector)
                        if (decrypted != null) {
                            val blankIndex = headers.indexOfFirst {
                                it.first.equals(failure.key, ignoreCase = true)
                            }
                            if (blankIndex >= 0) {
                                headers[blankIndex] = failure.key to decrypted
                            } else {
                                headers += failure.key to decrypted
                            }
                        } else {
                            remainingFailures += failure
                        }
                    }
                    "oauth" -> {
                        if (oauth?.secretField(failure.key)?.isNotBlank() == true) return@forEach
                        val decrypted = tryDecrypt(failure.encryptedValue, protector)
                        if (decrypted != null) {
                            oauth = (oauth ?: McpOAuthState()).withSecretField(failure.key, decrypted)
                        } else {
                            remainingFailures += failure
                        }
                    }
                    "query" -> {
                        if (!McpSecretPolicy.queryValue(url, failure.key).isNullOrEmpty()) return@forEach
                        val decrypted = tryDecrypt(failure.encryptedValue, protector)
                        if (decrypted != null) {
                            url = McpSecretPolicy.replaceQueryValue(url, failure.key, decrypted)
                        } else {
                            remainingFailures += failure
                        }
                    }
                    "env" -> {
                        val existing = env?.indexOfFirst {
                            it.first.equals(failure.key, ignoreCase = true) && it.second.isNotBlank()
                        } ?: -1
                        if (existing >= 0) return@forEach
                        val decrypted = tryDecrypt(failure.encryptedValue, protector)
                        if (decrypted != null) {
                            val list = env ?: mutableListOf()
                            val blankIndex = list.indexOfFirst {
                                it.first.equals(failure.key, ignoreCase = true)
                            }
                            if (blankIndex >= 0) {
                                list[blankIndex] = failure.key to decrypted
                            } else {
                                list += failure.key to decrypted
                            }
                            env = list
                        } else {
                            remainingFailures += failure
                        }
                    }
                    else -> remainingFailures += failure
                }
            }

        val decodedHeaders = mutableListOf<Pair<String, String>>()
        headers.forEach { (name, value) ->
            if (McpSecretPolicy.isSensitiveHeader(name) && value.startsWith(MCP_ENCRYPTED_PREFIX)) {
                val decrypted = tryDecrypt(value, protector)
                if (decrypted != null) {
                    decodedHeaders += name to decrypted
                } else {
                    remainingFailures += McpSecretFailure("header", name, value)
                }
            } else {
                decodedHeaders += name to value
            }
        }
        val decodedEnv = env?.map { (name, value) ->
            if (McpSecretPolicy.isSensitiveEnv(name) && value.startsWith(MCP_ENCRYPTED_PREFIX)) {
                val decrypted = tryDecrypt(value, protector)
                if (decrypted != null) {
                    name to decrypted
                } else {
                    remainingFailures += McpSecretFailure("env", name, value)
                    name to ""
                }
            } else {
                name to value
            }
        }

        val decodedOAuth = oauth?.let { state ->
            fun decodeField(field: String, value: String?): String? {
                if (value == null || !value.startsWith(MCP_ENCRYPTED_PREFIX)) return value
                val decrypted = tryDecrypt(value, protector)
                if (decrypted == null) {
                    remainingFailures += McpSecretFailure("oauth", field, value)
                }
                return decrypted
            }
            state.copy(
                clientSecret = decodeField("client_secret", state.clientSecret),
                accessToken = decodeField("access_token", state.accessToken),
                refreshToken = decodeField("refresh_token", state.refreshToken),
            )
        }

        val decodedUrl = McpSecretPolicy.transformUrlQueryValues(url) { keyRaw, valueRaw, original ->
            if (McpSecretPolicy.isSensitiveQueryKey(keyRaw) && valueRaw.startsWith(MCP_ENCRYPTED_PREFIX)) {
                val decrypted = tryDecrypt(valueRaw, protector)
                if (decrypted != null) {
                    "$keyRaw=$decrypted"
                } else {
                    remainingFailures += McpSecretFailure("query", keyRaw, valueRaw)
                    "$keyRaw="
                }
            } else {
                original
            }
        }

        val uniqueFailures = remainingFailures
            .distinctBy { it.kind to it.key.lowercase(Locale.ROOT) }
        val decodedCommon = common.copy(
            headers = decodedHeaders,
            oauth = decodedOAuth,
            secretFailures = uniqueFailures,
        )
        return withUrlAndCommon(config, decodedUrl, decodedCommon, decodedEnv)
    }

    private fun reconcileFailures(config: McpServerConfig): List<McpSecretFailure> {
        val common = config.commonOptions
        fun concrete(value: String?): Boolean =
            value != null && value.isNotBlank() &&
                value != MCP_MASKED_SECRET &&
                !McpSecretPolicy.isEncryptedValue(value)
        return common.secretFailures.filter { failure ->
            if (!failure.encryptedValue.startsWith(MCP_ENCRYPTED_PREFIX)) return@filter false
            when (failure.kind) {
                "header" -> common.headers.none {
                    it.first.equals(failure.key, ignoreCase = true) && concrete(it.second)
                }
                "env" -> (config as? McpServerConfig.StdioTransportServer)?.env?.none {
                    it.first.equals(failure.key, ignoreCase = true) && concrete(it.second)
                } ?: false
                "oauth" -> !concrete(common.oauth?.secretField(failure.key))
                "query" -> !concrete(McpSecretPolicy.queryValue(config.serverUrl, failure.key))
                else -> false
            }
        }
    }

    private fun encryptValue(value: String, protector: McpSecretProtector): String {
        if (value.startsWith(MCP_ENCRYPTED_PREFIX)) return value
        return MCP_ENCRYPTED_PREFIX + protector.protect(value)
    }

    private fun tryDecrypt(value: String, protector: McpSecretProtector): String? {
        if (!value.startsWith(MCP_ENCRYPTED_PREFIX)) return value
        return runCatching {
            protector.unprotect(value.removePrefix(MCP_ENCRYPTED_PREFIX))
        }.getOrNull()
    }

    private fun McpOAuthState.secretField(field: String): String? = when (field.lowercase(Locale.ROOT)) {
        "client_secret" -> clientSecret
        "access_token" -> accessToken
        "refresh_token" -> refreshToken
        else -> null
    }

    private fun McpOAuthState.withSecretField(field: String, value: String): McpOAuthState =
        when (field.lowercase(Locale.ROOT)) {
            "client_secret" -> copy(clientSecret = value)
            "access_token" -> copy(accessToken = value)
            "refresh_token" -> copy(refreshToken = value)
            else -> this
        }

    private fun withUrlAndCommon(
        config: McpServerConfig,
        url: String,
        common: McpCommonOptions,
        env: List<Pair<String, String>>? = null,
    ): McpServerConfig = when (config) {
        is McpServerConfig.SseTransportServer -> config.copy(url = url, commonOptions = common)
        is McpServerConfig.StreamableHTTPServer -> config.copy(url = url, commonOptions = common)
        is McpServerConfig.StdioTransportServer -> config.copy(
            commonOptions = common,
            env = env ?: config.env,
        )
    }
}
