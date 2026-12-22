package me.rerere.rikkahub.ui.pages.chat

import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.utils.timedHistoryPerf
import java.util.AbstractMap.SimpleImmutableEntry
import kotlin.uuid.Uuid

internal class MessageSlot(
    val nodeIndex: Int,
    val messageIndex: Int,
    val nodeId: Uuid,
)

internal class HistoryMessageIndex(
    private val slots: Map<String, MessageSlot>,
) {
    val size: Int get() = slots.size

    fun slot(id: String): MessageSlot? = slots[id]

    internal fun slotEntries(): Set<Map.Entry<String, MessageSlot>> = slots.entries
}

internal fun buildHistoryMessageIndex(nodes: List<MessageNode>): HistoryMessageIndex {
    val slots = HashMap<String, MessageSlot>()
    nodes.forEachIndexed { nodeIndex, node ->
        node.messages.forEachIndexed { messageIndex, message ->
            slots[message.id.toString()] = MessageSlot(nodeIndex, messageIndex, node.id)
        }
    }
    return HistoryMessageIndex(slots)
}

/**
 * 全历史消息引用查找表，保持与 flatMap + associateBy 相同的语义（同 ID 后者覆盖前者）。
 *
 * 结构按 [HistoryMessageIndex] 共享，节点列表只存引用；流式只更新最后一个节点时
 * 索引与其它节点都不重建，查询直接读取该快照对应节点列表里的消息。
 */
internal class IndexedMemoryMessages(
    private val nodes: List<MessageNode>,
    private val index: HistoryMessageIndex,
) : AbstractMap<String, UIMessage>() {
    override val size: Int get() = index.size

    override fun get(key: String): UIMessage? {
        val slot = index.slot(key) ?: return null
        if (slot.nodeIndex !in nodes.indices) return null
        val node = nodes[slot.nodeIndex]
        if (node.id != slot.nodeId) return null
        return node.messages.getOrNull(slot.messageIndex)
    }

    override fun containsKey(key: String): Boolean = index.slot(key) != null

    private val entrySetCache: Set<Map.Entry<String, UIMessage>> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        index.slotEntries().mapNotNull { entry ->
            get(entry.key)?.let { value -> SimpleImmutableEntry(entry.key, value) }
        }.toSet()
    }

    override val entries: Set<Map.Entry<String, UIMessage>>
        get() = entrySetCache
}

internal data class HistoryProjection(
    val conversationId: Uuid,
    val sourceConversation: Conversation,
    val sourceNodes: List<MessageNode>,
    val visibleStart: Int,
    val visibleNodes: List<MessageNode>,
    val visibleConversation: Conversation,
    val memoryMessages: Map<String, UIMessage>,
    val index: HistoryMessageIndex,
    val lastNodeMessageIds: List<Uuid>,
    val incremental: Boolean,
    val indexReused: Boolean,
    val windowReused: Boolean,
)

/**
 * 聊天页历史投影缓存。
 *
 * 流式输出每块只替换最后一个节点时，只在该节点上做增量更新：
 * - 消息 ID/分支位置不变时复用全历史索引（O(1) 生成新的查找视图）；
 * - 可见窗口起点不变时复用前缀节点，只替换窗口内对应的最后一个节点；
 * - 删除、新增、编辑分支、切分支、节点顺序/会话变化时完整重建。
 */
internal class HistoryProjectionCache {
    private var cached: HistoryProjection? = null

    fun update(conversation: Conversation, visibleStartInput: Int): HistoryProjection {
        val nodes = conversation.messageNodes
        val start = visibleStartInput.coerceIn(0, nodes.size)
        val previous = cached
        if (previous != null && previous.sourceConversation === conversation && previous.visibleStart == start) {
            return previous
        }

        var incremental = false
        var indexReused = false
        var windowReused = false
        var nodeCount = 0
        var messageCount = 0
        var visibleCount = 0
        var memoryIdCount = 0
        var traceVisibleStart = start

        val projection = timedHistoryPerf(
            name = "chat.history_projection",
            fields = {
                mapOf(
                    "nodes" to nodeCount.toLong(),
                    "messages" to messageCount.toLong(),
                    "visible_start" to traceVisibleStart.toLong(),
                    "visible_nodes" to visibleCount.toLong(),
                    "memory_ids" to memoryIdCount.toLong(),
                    "incremental" to if (incremental) 1L else 0L,
                    "index_reused" to if (indexReused) 1L else 0L,
                    "window_reused" to if (windowReused) 1L else 0L,
                )
            },
        ) {
            val canReuseIndex = previous != null &&
                previous.conversationId == conversation.id &&
                hasSameStructureExceptLastContent(previous, conversation)
            val index = if (canReuseIndex) {
                indexReused = true
                previous.index
            } else {
                timedHistoryPerf(
                    name = "chat.history_projection.memory_index",
                    fields = {
                        mapOf(
                            "nodes" to nodes.size.toLong(),
                            "messages" to nodes.sumOf { it.messages.size.toLong() },
                        )
                    },
                ) {
                    buildHistoryMessageIndex(nodes)
                }
            }
            val totalMessages = nodes.sumOf { it.messages.size }
            val memoryMessages = if (
                previous != null &&
                previous.sourceNodes === nodes &&
                previous.conversationId == conversation.id
            ) {
                previous.memoryMessages
            } else {
                IndexedMemoryMessages(nodes, index)
            }
            val lastNodeMessageIds = if (canReuseIndex) {
                previous.lastNodeMessageIds
            } else {
                nodes.lastOrNull()?.messages?.map { it.id }.orEmpty()
            }
            val reusedWindow = if (previous != null && canReuseIndex && previous.visibleStart == start) {
                val previousVisible = previous.visibleNodes
                val windowIncludesLast = previousVisible.isNotEmpty() &&
                    previousVisible.last() === previous.sourceNodes.lastOrNull()
                when {
                    previous.sourceNodes === nodes ->
                        previousVisible to conversation.copy(messageNodes = previousVisible)

                    previousVisible.isEmpty() ->
                        previousVisible to conversation.copy(messageNodes = previousVisible)

                    windowIncludesLast && previousVisible.size == nodes.size - start -> {
                        val updated = previousVisible.toMutableList().also { list ->
                            list[list.lastIndex] = nodes.last()
                        }
                        updated to conversation.copy(messageNodes = updated)
                    }

                    else -> null
                }
            } else {
                null
            }
            val (visibleNodes, visibleConversation) = reusedWindow
                ?: buildVisibleWindow(conversation, start)
            windowReused = reusedWindow != null
            incremental = canReuseIndex
            nodeCount = nodes.size
            messageCount = totalMessages
            visibleCount = visibleNodes.size
            memoryIdCount = index.size
            traceVisibleStart = start
            HistoryProjection(
                conversationId = conversation.id,
                sourceConversation = conversation,
                sourceNodes = nodes,
                visibleStart = start,
                visibleNodes = visibleNodes,
                visibleConversation = visibleConversation,
                memoryMessages = memoryMessages,
                index = index,
                lastNodeMessageIds = lastNodeMessageIds,
                incremental = canReuseIndex,
                indexReused = indexReused,
                windowReused = windowReused,
            )
        }
        cached = projection
        return projection
    }
}

private fun hasSameStructureExceptLastContent(
    previous: HistoryProjection,
    conversation: Conversation,
): Boolean {
    if (previous.conversationId != conversation.id) return false
    val newNodes = conversation.messageNodes
    val oldNodes = previous.sourceNodes
    if (newNodes.size != oldNodes.size) return false
    if (newNodes.isEmpty()) return true
    val lastIndex = newNodes.lastIndex
    for (index in 0 until lastIndex) {
        if (newNodes[index] !== oldNodes[index]) return false
    }
    val newLast = newNodes[lastIndex]
    val oldLast = oldNodes[lastIndex]
    if (newLast === oldLast) return true
    if (newLast.id != oldLast.id) return false
    if (newLast.selectIndex != oldLast.selectIndex) return false
    if (newLast.messages.size != oldLast.messages.size) return false
    if (previous.lastNodeMessageIds.size != newLast.messages.size) return false
    for (index in newLast.messages.indices) {
        if (newLast.messages[index].id != previous.lastNodeMessageIds[index]) return false
    }
    return true
}

private fun buildVisibleWindow(
    conversation: Conversation,
    start: Int,
): Pair<List<MessageNode>, Conversation> {
    val nodes = conversation.messageNodes
    val visible = if (start <= 0) nodes else nodes.subList(start, nodes.size).toList()
    return visible to conversation.copy(messageNodes = visible)
}
