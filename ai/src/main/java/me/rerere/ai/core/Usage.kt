package me.rerere.ai.core

import kotlinx.serialization.Serializable

@Serializable
data class TokenUsage(
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val cachedTokens: Int = 0,
    val totalTokens: Int = 0,
    /** 写入提示词缓存的 token 数（如 Claude cache_creation_input_tokens）。 */
    val cacheWriteTokens: Int = 0,
    /** 按缓存写入 TTL（分钟）拆分的 token 数。 */
    val cacheWriteTtlTokens: Map<Int, Int> = emptyMap(),
)

/**
 * 合并同一次请求内的 usage 快照：各字段取最新的非零值。
 * 跨请求（如多轮工具调用的各个步骤）累计请用 [sum]。
 */
fun TokenUsage?.merge(other: TokenUsage): TokenUsage {
    val promptTokens = if (other.promptTokens > 0) {
        other.promptTokens
    } else {
        this?.promptTokens ?: 0
    }
    val completionTokens = if (other.completionTokens > 0) {
        other.completionTokens
    } else {
        this?.completionTokens ?: 0
    }
    val totalTokens = promptTokens + completionTokens
    val cachedTokens = if (other.cachedTokens > 0) {
        other.cachedTokens
    } else {
        this?.cachedTokens ?: 0
    }
    val cacheWriteTokens = if (other.cacheWriteTokens > 0) {
        other.cacheWriteTokens
    } else {
        this?.cacheWriteTokens ?: 0
    }
    val cacheWriteTtlTokens = (this?.cacheWriteTtlTokens.orEmpty() + other.cacheWriteTtlTokens.filterValues { it > 0 })
    return TokenUsage(
        promptTokens = promptTokens,
        completionTokens = completionTokens,
        totalTokens = totalTokens,
        cachedTokens = cachedTokens,
        cacheWriteTokens = cacheWriteTokens,
        cacheWriteTtlTokens = cacheWriteTtlTokens,
    )
}

/**
 * 累加多次请求的 usage，每次请求都会按完整上下文计费，因此 prompt 也直接相加。
 */
fun TokenUsage?.sum(other: TokenUsage?): TokenUsage? {
    if (this == null) return other
    if (other == null) return this
    return TokenUsage(
        promptTokens = promptTokens + other.promptTokens,
        completionTokens = completionTokens + other.completionTokens,
        cachedTokens = cachedTokens + other.cachedTokens,
        totalTokens = totalTokens + other.totalTokens,
        cacheWriteTokens = cacheWriteTokens + other.cacheWriteTokens,
        cacheWriteTtlTokens = (cacheWriteTtlTokens.keys + other.cacheWriteTtlTokens.keys).associateWith { ttl ->
            (cacheWriteTtlTokens[ttl] ?: 0) + (other.cacheWriteTtlTokens[ttl] ?: 0)
        },
    )
}
