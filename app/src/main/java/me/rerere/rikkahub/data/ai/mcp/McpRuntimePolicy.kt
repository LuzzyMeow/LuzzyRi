package me.rerere.rikkahub.data.ai.mcp

internal data class McpHttpPolicy(
    val connectTimeoutSeconds: Int? = null,
    val readTimeoutSeconds: Int? = null,
    val writeTimeoutSeconds: Int? = null,
    val followRedirects: Boolean? = null,
)

internal fun McpServerConfig.httpPolicy(): McpHttpPolicy = McpHttpPolicy(
    connectTimeoutSeconds = commonOptions.connectTimeoutSeconds,
    readTimeoutSeconds = commonOptions.readTimeoutSeconds,
    writeTimeoutSeconds = commonOptions.writeTimeoutSeconds,
    followRedirects = commonOptions.followRedirects,
)

internal data class McpFailure(
    val category: String,
    val message: String,
    val retryable: Boolean,
)

internal data class McpConnectionTestResult(
    val success: Boolean,
    val durationMs: Long,
    val toolNames: List<String> = emptyList(),
    val failure: McpFailure? = null,
)

internal object McpFailureClassifier {
    fun classify(throwable: Throwable, config: McpServerConfig? = null): McpFailure {
        val chain = generateSequence(throwable) { it.cause }.toList()
        val message = chain.mapNotNull { it.message }.firstOrNull { it.isNotBlank() }
            ?: throwable.javaClass.simpleName
        return classifyMessage(
            message = message,
            extra = chain.joinToString(" ") { it.javaClass.name },
            config = config,
        )
    }

    fun classifyMessage(
        message: String,
        extra: String = "",
        config: McpServerConfig? = null,
    ): McpFailure {
        val combined = "$message $extra"
        val lower = combined.lowercase()
        val safeMessage = McpSecretPolicy.redactConfigSecrets(config, message)
            .lineSequence()
            .joinToString(" ")
            .take(1000)
        val failure = when {
            listOf("403", "forbidden", "permission denied", "access denied", "insufficient permission").any {
                it in lower
            } -> McpFailure("permission_error", safeMessage, retryable = false)

            listOf("401", "407", "unauthorized", "needs authorization", "authentication", "invalid_token", "invalid token").any {
                it in lower
            } -> McpFailure("auth_error", safeMessage, retryable = false)

            listOf("timeout", "timed out", "sockettimeout").any { it in lower } ->
                McpFailure("timeout", safeMessage, retryable = true)

            listOf("429", "too many requests", "rate limit").any { it in lower } ->
                McpFailure("rate_limited", safeMessage, retryable = true)

            listOf("500", "502", "503", "504", "internal server error", "bad gateway", "service unavailable").any {
                it in lower
            } -> McpFailure("server_error", safeMessage, retryable = true)

            listOf("404", "405", "not found", "method not allowed").any { it in lower } ->
                McpFailure("endpoint_error", safeMessage, retryable = false)

            listOf("400", "bad request", "invalid params", "validation").any { it in lower } ->
                McpFailure("invalid_request", safeMessage, retryable = false)

            listOf(
                "unknownhost", "connectexception", "connection refused", "failed to connect",
                "network is unreachable", "no route to host", "connection reset", "broken pipe",
                "failed to connect to", "unable to resolve host",
            ).any { it in lower } -> McpFailure("connection_error", safeMessage, retryable = true)

            listOf("serialization", "json", "parse", "unexpected token", "protocol").any { it in lower } ->
                McpFailure("protocol_error", safeMessage, retryable = false)

            else -> McpFailure("protocol_error", safeMessage, retryable = false)
        }
        return failure
    }
}
