package me.rerere.rikkahub.data.ai.compaction

import java.util.Locale

/**
 * 识别供应商因上下文超限返回的错误。
 *
 * provider 的错误文本有的来自 JSON `error.message`，有的是一整段 JSON 对象，
 * 因此只匹配明确的上下文超限短语，避免把普通 400（例如工具参数错误）当成溢出。
 */
object CompactionRecovery {
    private val overflowPatterns = listOf(
        "context_length_exceeded",
        "context length exceeded",
        "maximum context length",
        "max context length",
        "maximum context window",
        "context window exceeded",
        "exceed context limit",
        "exceeds context limit",
        "context limit exceeded",
        "prompt is too long",
        "input is too long",
        "request is too long",
        "reduce the length of the messages",
        "too many tokens",
        "token limit exceeded",
        "maximum number of tokens",
        "token count exceeds",
        "tokens exceeds the maximum",
        "exceeds the maximum number of tokens",
        "exceeds the context window",
        "context window is full",
        "上下文长度超出",
        "超出上下文长度",
        "上下文长度超过",
        "超过最大上下文",
        "上下文过长",
        "输入过长",
    )

    fun isContextOverflow(error: Throwable): Boolean {
        var current: Throwable? = error
        val seen = mutableSetOf<Throwable>()
        var depth = 0
        while (depth < 8) {
            val candidate = current ?: break
            if (!seen.add(candidate)) break
            val message = candidate.message?.lowercase(Locale.ROOT).orEmpty()
            if (message.isNotEmpty() && overflowPatterns.any { it in message }) return true
            current = candidate.cause
            depth++
        }
        return false
    }
}

internal fun Throwable.isContextOverflowError(): Boolean = CompactionRecovery.isContextOverflow(this)
