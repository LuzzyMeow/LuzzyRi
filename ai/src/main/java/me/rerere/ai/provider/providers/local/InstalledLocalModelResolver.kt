package me.rerere.ai.provider.providers.local

import me.rerere.ai.util.HttpException
// Retired backend errors retained temporarily for knowledge-index compatibility.
enum class LocalModelProviderError {
    UNKNOWN_MODEL,
    NOT_INSTALLED,
    UNVERIFIED,
    INVALID_REQUEST,
    MODEL_LOAD,
    CONTEXT_OVERFLOW,
    UNAVAILABLE,
    PROTOCOL,
    BACKEND,
}

/** 继承现有 Provider 异常类型，保留本地分类和底层原因。 */
class LocalModelProviderException(
    val code: LocalModelProviderError,
    message: String,
    cause: Throwable? = null,
) : HttpException(message) {
    init {
        if (cause != null) initCause(cause)
    }
}
