package me.rerere.rikkahub.data.ai.dedup

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.RP_DEDUP_TITLE
import me.rerere.rikkahub.data.model.stripRpMemoryCitations

internal data class RpDedupHistorySnapshot(
    val history: List<RpDedupHistoryMessage>,
    val prefixHash: String,
    val latestUserText: String,
)

private const val RP_DEDUP_BRANCH_SEED = "luzzyri-rp-dedup-branch-v1"

/**
 * 从当前分支消息中提取“已接受的助手 RP 正文”。
 *
 * [messages] 如果以助手消息结尾，视为正在生成/续写的当前回复，不进入历史。
 * 每一条历史记录保存它在该分支前缀中的 branchId；下一轮再遇到同一条已接受消息时，
 * 只要它之前的分支没有编辑、删除或切换，branchId 与文本 hash 都会保持一致，从而复用向量。
 */
internal fun extractRpDedupHistory(
    messages: List<UIMessage>,
    historyWindow: Int = 8,
): RpDedupHistorySnapshot {
    val baseMessages = if (messages.lastOrNull()?.role == MessageRole.ASSISTANT) {
        messages.dropLast(1)
    } else {
        messages
    }
    var prefixHash = sha256Hex(RP_DEDUP_BRANCH_SEED)
    val allHistory = mutableListOf<RpDedupHistoryMessage>()
    for (message in baseMessages) {
        prefixHash = extendRpDedupBranchHash(prefixHash, message)
        if (message.role != MessageRole.ASSISTANT || message.isContextCheckpoint) continue
        val text = collectAcceptedAssistantBody(message)
        if (text.isBlank()) continue
        allHistory += RpDedupHistoryMessage(
            messageId = message.id.toString(),
            branchId = prefixHash,
            text = text,
        )
    }
    val latestUser = baseMessages.asReversed()
        .firstOrNull { it.role == MessageRole.USER && !it.isContextCheckpoint }
        ?.let { message ->
            message.parts.filterIsInstance<UIMessagePart.Text>()
                .joinToString("\n") { it.text }
                .stripRpMemoryCitations()
                .trim()
        }
        .orEmpty()
    return RpDedupHistorySnapshot(
        history = allHistory.takeLast(historyWindow.coerceIn(1, 8)),
        prefixHash = prefixHash,
        latestUserText = latestUser,
    )
}

internal fun extendRpDedupBranchHash(
    prefixHash: String,
    message: UIMessage,
): String = sha256Hex(prefixHash + "\u001e" + stableMessageFingerprint(message))

/**
 * 最终接受回复的 branchId 与该回复成为历史后下一轮计算出的 branchId 完全一致；
 * 重写稿文本变化时会得到新的 branchId 与 textHash，不会误用初稿向量。
 */
internal fun candidateRpDedupBranchHash(
    prefixHash: String,
    candidateMessage: UIMessage,
): String = extendRpDedupBranchHash(prefixHash, candidateMessage)

internal fun collectAcceptedAssistantBody(message: UIMessage): String {
    if (message.role != MessageRole.ASSISTANT || message.isContextCheckpoint) return ""
    // 只有完成并已提交的助手消息才进入去重历史；流式中断、失败或取消留下的草稿 finishedAt 为空。
    if (message.finishedAt == null) return ""
    return message.parts.filterIsInstance<UIMessagePart.Text>()
        .map { it.text.stripRpMemoryCitations().trim() }
        .filter { it.isNotBlank() }
        .joinToString("\n\n")
        .trim()
}

private fun stableMessageFingerprint(message: UIMessage): String = buildString {
    append(message.role.name).append('|').append(message.id).append('|')
    message.parts
        .filterNot { it is UIMessagePart.Notice && it.title == RP_DEDUP_TITLE }
        .forEach { part ->
        append(partFingerprint(part)).append('\u001f')
    }
}

private fun partFingerprint(part: UIMessagePart): String = when (part) {
    is UIMessagePart.Text -> "text:${sha256Hex(part.text)}"
    is UIMessagePart.Reasoning -> "reasoning:${sha256Hex(part.reasoning)}"
    is UIMessagePart.Image -> "image:${sha256Hex(part.url)}"
    is UIMessagePart.Video -> "video:${sha256Hex(part.url)}"
    is UIMessagePart.Audio -> "audio:${sha256Hex(part.url)}"
    is UIMessagePart.Document -> "document:${part.fileName}:${sha256Hex(part.url)}"
    is UIMessagePart.Tool -> buildString {
        append("tool:").append(part.toolCallId).append(':').append(part.toolName).append(':')
        append(sha256Hex(part.input))
        append(':').append(sha256Hex(part.output.joinToString("\u001f") { partFingerprint(it) }))
    }

    is UIMessagePart.ServerTool -> buildString {
        append("server_tool:").append(part.toolCallId).append(':').append(part.toolName).append(':')
        append(sha256Hex(part.input?.toString().orEmpty()))
        append(':').append(sha256Hex(part.output?.toString().orEmpty()))
    }

    is UIMessagePart.Notice -> "notice:${part.title}:${sha256Hex(part.text)}"
    is UIMessagePart.ToolCall -> "tool_call:${part.toolCallId}:${sha256Hex(part.arguments)}"
    is UIMessagePart.ToolResult -> "tool_result:${part.toolCallId}:${sha256Hex(part.content.toString())}"
    UIMessagePart.Search -> "search"
}
