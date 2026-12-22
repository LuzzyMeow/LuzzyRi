package me.rerere.ai.util

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

open class HttpException(
    message: String,
    val statusCode: Int? = null,
    val errorType: String? = null,
    val errorCode: String? = null,
) : RuntimeException(message)

fun JsonElement.parseErrorDetail(statusCode: Int? = null): HttpException =
    HttpException(
        message = errorMessage(),
        statusCode = statusCode,
        errorType = findErrorField("type", "error_type", "status"),
        errorCode = findErrorField("error_code", "code", "reason"),
    )

internal fun providerHttpFailure(statusCode: Int?, body: String?, fallback: Throwable?): Throwable {
    if (fallback is CancellationException) return fallback
    val parsed = body?.takeIf { it.isNotBlank() }?.let { responseBody ->
        runCatching { Json.parseToJsonElement(responseBody).parseErrorDetail(statusCode) }.getOrNull()
    }
    if (parsed != null) return parsed
    if (fallback is HttpException) {
        return HttpException(fallback.message.orEmpty(), statusCode ?: fallback.statusCode, fallback.errorType, fallback.errorCode)
    }

    val message = body?.takeIf { it.isNotBlank() }
        ?: fallback?.message
        ?: statusCode?.let { "HTTP $it" }
        ?: "Provider request failed"
    return HttpException(message, statusCode)
}

private fun JsonElement.errorMessage(): String = when (this) {
    is JsonObject -> {
        // Keep the established display message extraction order used by provider error handling.
        val errorFields = listOf("error", "detail", "message", "description")
        val foundField = errorFields.firstOrNull { this[it] != null }
        if (foundField != null) {
            this[foundField]!!.errorMessage()
        } else {
            Json.encodeToString(JsonElement.serializer(), this)
        }
    }

    is JsonArray -> if (isEmpty()) "Unknown error: Empty JSON array" else first().errorMessage()
    is JsonPrimitive -> jsonPrimitive.content
    JsonNull -> "null"
}

private fun JsonElement.findErrorField(vararg names: String): String? = when (this) {
    is JsonObject -> {
        names.firstNotNullOfOrNull { name ->
            this[name]?.let { value -> runCatching { value.jsonPrimitive.contentOrNull }.getOrNull() }
        } ?: values.firstNotNullOfOrNull { it.findErrorField(*names) }
    }

    is JsonArray -> firstNotNullOfOrNull { it.findErrorField(*names) }
    else -> null
}
