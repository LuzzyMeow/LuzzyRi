package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.compaction.CompactionArchive
import me.rerere.rikkahub.data.db.fts.MessageSearchResult
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.utils.JsonInstant
import kotlin.uuid.Uuid

private const val HISTORY_SEARCH_LIMIT = 20
private const val HISTORY_READ_DEFAULT_LINES = 120

suspend fun createHistoryToolsIfNeeded(
    conversationId: Uuid,
    conversationRepository: ConversationRepository,
    archive: CompactionArchive,
): List<Tool> = createHistoryTools(
    conversationId = conversationId,
    archive = archive,
    searchMessages = { query, id -> conversationRepository.searchMessages(query, id) },
    findConversation = { id -> conversationRepository.getConversationById(id) },
)

internal fun createHistoryTools(
    conversationId: Uuid,
    archive: CompactionArchive,
    searchMessages: suspend (String, Uuid) -> List<MessageSearchResult>,
    findConversation: suspend (Uuid) -> Conversation?,
): List<Tool> {
    // 工具 schema 必须随对话稳定存在：以前按“当前有没有 4000 字符工具输出”动态注册，
    // 输出一长一短就会让工具列表在步骤之间变化，破坏提示词前缀缓存，也会让模型看到的
    // [weave-mask ... call history_read(...)] 指引指向不存在的工具。NORMAL 记忆模式
    // 下固定注册这三个只读历史工具，由 compaction 开关决定是否调用即可。
    return listOf(
        historyListTool(conversationId, archive),
        historySearchTool(conversationId, archive, searchMessages),
        historyReadTool(conversationId, archive, findConversation),
    )
}

private fun historyListTool(conversationId: Uuid, archive: CompactionArchive): Tool = Tool(
    name = "history_list",
    description = "List archived context ranges for this conversation. Use it to find an archiveId before history_search or history_read.",
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("limit", buildJsonObject {
                    put("type", "integer")
                    put("description", "Maximum number of ranges to return, default 20.")
                })
            },
        )
    },
    execute = {
        val limit = it.jsonObject["limit"]?.jsonPrimitive?.content?.toIntOrNull() ?: 20
        val entries = archive.list(conversationId.toString()).takeLast(limit.coerceIn(1, 100))
        val payload = entries.joinToString(",") { entry ->
            """{"archiveId":"${entry.checkpointId}","startNode":${entry.startNodeIndex},"endNode":${entry.endNodeIndex},"messages":${entry.messageCount},"createdAt":${entry.createdAt}}"""
        }
        listOf(UIMessagePart.Text("""{"archives":[$payload]}"""))
    },
)

private fun historySearchTool(
    conversationId: Uuid,
    archive: CompactionArchive,
    searchMessages: suspend (String, Uuid) -> List<MessageSearchResult>,
): Tool = Tool(
    name = "history_search",
    description = "Search archived and current conversation history for exact text. Returns archiveId/messageId and physical [L#] line numbers; follow with history_read for full slices.",
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("query", buildJsonObject {
                    put("type", "string")
                    put("description", "Text or pattern to search for.")
                })
            },
            required = listOf("query"),
        )
    },
    execute = { args ->
        val query = args.jsonObject["query"]?.jsonPrimitive?.content.orEmpty()
        if (query.isBlank()) {
            listOf(UIMessagePart.Text("""{"error":"query is required"}"""))
        } else {
            val hits = mutableListOf<String>()
            for (entry in archive.list(conversationId.toString())) {
                if (hits.size >= HISTORY_SEARCH_LIMIT) break
                val text = archive.lineText(conversationId.toString(), entry.checkpointId, query).orEmpty()
                for (line in text.lineSequence().filter { it.isNotBlank() }) {
                    if (hits.size >= HISTORY_SEARCH_LIMIT) break
                    hits += """{"archiveId":"${entry.checkpointId}","text":${jsonEscape(line)}}"""
                }
            }
            if (hits.size < HISTORY_SEARCH_LIMIT) {
                searchMessages(query, conversationId)
                    .take(HISTORY_SEARCH_LIMIT - hits.size)
                    .forEach { hit ->
                        hits += """{"messageId":"${hit.messageId}","nodeId":"${hit.nodeId}","text":${jsonEscape(hit.snippet)}}"""
                    }
            }
            listOf(UIMessagePart.Text("""{"hits":[${hits.joinToString(",")}]}"""))
        }
    },
)

private fun historyReadTool(
    conversationId: Uuid,
    archive: CompactionArchive,
    findConversation: suspend (Uuid) -> Conversation?,
): Tool = Tool(
    name = "history_read",
    description = "Read a slice of archived or current conversation history. Provide archiveId or messageId, optional lineStart/lineEnd (1-based), or pattern. Output lines are prefixed with physical [L#] numbers.",
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("archiveId", buildJsonObject { put("type", "string") })
                put("messageId", buildJsonObject { put("type", "string") })
                put("lineStart", buildJsonObject { put("type", "integer") })
                put("lineEnd", buildJsonObject { put("type", "integer") })
                put("pattern", buildJsonObject { put("type", "string") })
            },
        )
    },
    execute = { args ->
        val params = args.jsonObject
        val archiveId = params["archiveId"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
        val messageId = params["messageId"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
        val lineStart = params["lineStart"]?.jsonPrimitive?.content?.toIntOrNull()
        val lineEnd = params["lineEnd"]?.jsonPrimitive?.content?.toIntOrNull()
        val pattern = params["pattern"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
        val text = when {
            archiveId != null -> archive.lineText(conversationId.toString(), archiveId, pattern)
            messageId != null -> {
                val conversation = findConversation(conversationId)
                conversation?.messageNodes?.firstNotNullOfOrNull { node ->
                    node.messages.firstOrNull { it.id.toString() == messageId }
                }?.parts?.flatMap { part ->
                    when (part) {
                        is UIMessagePart.Text -> listOf(part.text)
                        is UIMessagePart.Tool -> part.output
                            .filterIsInstance<UIMessagePart.Text>()
                            .map { it.text }
                        else -> emptyList()
                    }
                }
                    ?.joinToString("\n")
                    ?.split('\n')
                    ?.mapIndexed { index, line -> "[L${index + 1}] $line" }
                    ?.filter { pattern == null || it.contains(pattern, ignoreCase = true) }
                    ?.joinToString("\n")
            }
            else -> null
        }
        if (text.isNullOrBlank()) {
            listOf(UIMessagePart.Text("""{"error":"archiveId or messageId with matching content was not found"}"""))
        } else {
            val start = lineStart ?: 1
            val sliced = sliceLines(text, start, lineEnd ?: start + HISTORY_READ_DEFAULT_LINES - 1)
            listOf(UIMessagePart.Text("""{"content":${jsonEscape(sliced)}}"""))
        }
    },
)

private fun sliceLines(text: String, start: Int?, end: Int?): String {
    if (start == null) return text
    val lines = text.split('\n')
    val from = (start - 1).coerceIn(0, lines.size)
    val to = (end ?: lines.size).coerceIn(from, lines.size)
    return lines.subList(from, to).joinToString("\n")
}

private fun jsonEscape(value: String): String = JsonInstant.encodeToString(
    kotlinx.serialization.json.JsonPrimitive(value)
)
