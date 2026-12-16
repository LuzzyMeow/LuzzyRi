package me.rerere.rikkahub.data.ai.tools.local

import me.rerere.rikkahub.data.db.entity.KnowledgeBaseEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeItemEntity
import me.rerere.rikkahub.data.knowledge.KnowledgeRecallHit
import me.rerere.rikkahub.data.repository.KnowledgeRepository
import me.rerere.rikkahub.data.db.entity.KnowledgeNoteEntity
import java.nio.charset.StandardCharsets
import kotlin.uuid.Uuid

/**
 * [KnowledgeBaseScope] 的生产实现：把一个**角色**和知识库数据层绑在一起。
 *
 * 作用域在这里就定死了——`assistantId` 是构造参数，工具拿不到它，也就没法换角色。
 * 每次调用都重新查一遍 `accessibleBases()`，所以用户在设置页解绑后，下一次工具调用立刻失效，
 * 不需要重启会话或重新建工具。
 *
 * 这里只做「按角色过滤 + 转发」，不实现召回算法：召回仍然走
 * [me.rerere.rikkahub.data.knowledge.KnowledgeRecallTester]，索引链路一行没动。
 */
class KnowledgeBaseToolScope(
    private val repository: KnowledgeRepository,
    private val assistantId: String,
    private val recall: suspend (baseId: String, query: String, topK: Int, threshold: Float) -> List<KnowledgeRecallHit>,
    private val enqueueIndex: (baseId: String, itemId: String?) -> Unit = { _, _ -> },
) : KnowledgeBaseScope {

    override suspend fun accessibleBases(): List<KnowledgeBaseEntity> {
        if (assistantId.isBlank()) return emptyList()
        return repository.accessibleBases(assistantId)
    }

    override suspend fun recall(
        base: KnowledgeBaseEntity,
        query: String,
        topK: Int,
    ): List<KnowledgeRecallHit> {
        // 双保险：即使调用方传进来一个不属于本角色的库，这里也不会真的去查。
        if (base.id !in repository.accessibleBaseIds(assistantId)) {
            error("Library ${base.id} is not available to this character")
        }
        val configuredTopK = base.topK.coerceIn(1, KB_SEARCH_MAX_TOP_K)
        val configuredThreshold = base.threshold.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
        return recall(base.id, query, minOf(topK, configuredTopK), configuredThreshold)
    }

    override suspend fun chunks(itemId: String, generation: Int): List<String> {
        val item = repository.getItem(itemId) ?: return emptyList()
        requireBound(item.baseId)
        return repository.listChunksForItem(itemId, generation).map { it.text }
    }

    override suspend fun items(baseId: String): List<KnowledgeItemEntity> {
        requireBound(baseId)
        return repository.listItems(baseId)
    }

    override suspend fun addNote(base: KnowledgeBaseEntity, title: String, markdown: String): String {
        requireBound(base.id)
        require(markdown.length <= KnowledgeNoteEntity.MAX_MARKDOWN_LENGTH) {
            "Markdown exceeds the note size limit"
        }
        val now = System.currentTimeMillis()
        val itemId = Uuid.random().toString()
        val item = KnowledgeItemEntity(
            id = itemId,
            baseId = base.id,
            type = KnowledgeItemEntity.TYPE_NOTE,
            title = title.trim(),
            sizeBytes = markdown.toByteArray(StandardCharsets.UTF_8).size.toLong(),
            createdAt = now,
            updatedAt = now,
        )
        repository.createNoteItem(item, markdown)
        enqueueIndex(base.id, itemId)
        return itemId
    }

    override suspend fun editNote(
        base: KnowledgeBaseEntity,
        itemId: String,
        title: String?,
        markdown: String,
    ) {
        requireBound(base.id)
        require(markdown.length <= KnowledgeNoteEntity.MAX_MARKDOWN_LENGTH) {
            "Markdown exceeds the note size limit"
        }
        val item = repository.getItem(itemId) ?: error("Note $itemId was not found")
        require(item.baseId == base.id) { "Note $itemId is outside the selected library" }
        require(item.type == KnowledgeItemEntity.TYPE_NOTE) { "Only Markdown notes can be edited with this tool" }
        val updated = item.copy(
            title = title?.trim()?.takeIf { it.isNotBlank() } ?: item.title,
            sizeBytes = markdown.toByteArray(StandardCharsets.UTF_8).size.toLong(),
            status = KnowledgeItemEntity.STATUS_IDLE,
            errorCode = null,
            errorMessage = null,
        )
        repository.updateNoteItem(updated, markdown)
        enqueueIndex(base.id, itemId)
    }

    override suspend fun deleteItem(base: KnowledgeBaseEntity, itemId: String) {
        requireBound(base.id)
        val item = repository.getItem(itemId) ?: error("Item $itemId was not found")
        require(item.baseId == base.id) { "Item $itemId is outside the selected library" }
        require(item.type != KnowledgeItemEntity.TYPE_DIRECTORY) {
            "Directories cannot be deleted with this tool"
        }
        check(repository.deleteBoundItem(itemId, base.id, assistantId)) {
            "The item or its character binding is no longer available"
        }
    }

    override suspend fun rebuildLibrary(base: KnowledgeBaseEntity) {
        requireBound(base.id)
        enqueueIndex(base.id, null)
    }

    override suspend fun rebuildItem(base: KnowledgeBaseEntity, itemId: String) {
        requireBound(base.id)
        val item = repository.getItem(itemId) ?: error("Item $itemId was not found")
        require(item.baseId == base.id) { "Item $itemId is outside the selected library" }
        require(item.type != KnowledgeItemEntity.TYPE_DIRECTORY) { "Directories cannot be indexed" }
        enqueueIndex(base.id, itemId)
    }

    private suspend fun requireBound(baseId: String) {
        if (assistantId.isBlank() || baseId !in repository.accessibleBaseIds(assistantId)) {
            error("Library $baseId is not available to this character")
        }
    }
}
