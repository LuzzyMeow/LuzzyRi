package me.rerere.ai.provider

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import me.rerere.ai.util.HttpException
import me.rerere.ai.util.parseErrorDetail

/** Identifies provider errors that can plausibly differ between keys for the same model. */
internal object ProviderKeyFailureClassifier {
    private val codeMarkers = listOf(
        "invalid_api_key",
        "model_not_found",
        "model_access_denied",
        "permission_denied",
        "permission_error",
        "insufficient_permissions",
        "authentication_error",
        "unauthenticated",
        "not_authorized",
        "access_denied",
        "model_not_accessible",
        "unauthorized",
        "no_access",
    )

    private val accessPhrases = listOf(
        "invalid api key",
        "incorrect api key",
        "invalid key",
        "unauthorized",
        "authentication failed",
        "authentication error",
        "permission denied",
        "permission error",
        "forbidden",
        "access denied",
        "no access",
        "not authorized",
        "does not have access",
        "do not have access",
        "not permitted to access",
    )

    fun shouldRetry(error: Throwable): Boolean {
        if (error.causes().any { it is CancellationException }) return false

        return error.causes().any { cause ->
            val message = cause.message.orEmpty()
            val status = (cause as? HttpException)?.statusCode ?: requestStatus(message)
            val structured = (cause as? HttpException) ?: structuredHttpError(message, status)
            val details = listOfNotNull(
                message,
                structured?.errorType,
                structured?.errorCode,
                structured?.message,
            ).joinToString(" ").lowercase()

            codeMarkers.any(details::contains) ||
                accessPhrases.any(details::contains) ||
                isModelUnavailable(details) ||
                status == 401
        }
    }

    private fun isModelUnavailable(details: String): Boolean {
        if (!details.contains("model")) return false
        return listOf(
            "not found",
            "unavailable",
            "not available",
            "does not exist",
            "unknown model",
            "unsupported model",
        ).any(details::contains)
    }

    private fun requestStatus(message: String): Int? {
        val statusText = message.substringAfter("Failed to get response: ", missingDelimiterValue = "")
            .substringBefore(' ')
        return statusText.toIntOrNull()
    }

    private fun structuredHttpError(message: String, status: Int?): HttpException? {
        val bodyStart = message.indexOf('{')
        if (bodyStart < 0) return null
        return runCatching {
            Json.parseToJsonElement(message.substring(bodyStart)).parseErrorDetail(status)
        }.getOrNull()
    }

    private fun Throwable.causes(): Sequence<Throwable> = sequence {
        val visited = HashSet<Throwable>()
        var current: Throwable? = this@causes
        while (current != null && visited.add(current)) {
            yield(current)
            current = current.cause
        }
    }
}
