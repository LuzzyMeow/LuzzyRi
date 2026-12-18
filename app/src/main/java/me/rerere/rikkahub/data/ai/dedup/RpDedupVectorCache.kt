package me.rerere.rikkahub.data.ai.dedup

import java.security.MessageDigest
import java.util.LinkedHashMap

internal data class RpDedupVectorKey(
    val conversationId: String,
    val branchId: String,
    val messageId: String,
    val embeddingModelId: String,
    val textHash: String,
)

internal data class RpDedupCachedVector(
    val vector: List<Float>,
    val dimensions: Int,
    val createdAtMs: Long,
)

/**
 * RP回复去重的短期向量缓存，只保存在内存中，不写入数据库或长期记忆。
 *
 * key 同时绑定 conversation / branch / message / embedding model / text hash；
 * 换模型、换分支、编辑或删除消息后都不会命中旧向量。
 */
internal class RpDedupVectorCache(
    private val maxEntries: Int = 512,
    private val ttlMs: Long = 6 * 60 * 60 * 1000L,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val entries = object : LinkedHashMap<RpDedupVectorKey, RpDedupCachedVector>(64, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<RpDedupVectorKey, RpDedupCachedVector>?,
        ): Boolean = size > maxEntries
    }

    @Synchronized
    fun get(key: RpDedupVectorKey): RpDedupCachedVector? {
        val value = entries[key] ?: return null
        if (
            clock() - value.createdAtMs > ttlMs ||
            value.dimensions <= 0 ||
            value.vector.size != value.dimensions ||
            value.vector.any { !it.isFinite() }
        ) {
            entries.remove(key)
            return null
        }
        return value
    }

    @Synchronized
    fun put(
        key: RpDedupVectorKey,
        vector: List<Float>,
    ): Boolean {
        if (vector.isEmpty() || vector.any { !it.isFinite() }) return false
        entries[key] = RpDedupCachedVector(
            vector = vector.toList(),
            dimensions = vector.size,
            createdAtMs = clock(),
        )
        return true
    }

    @Synchronized
    fun remove(key: RpDedupVectorKey) {
        entries.remove(key)
    }

    @Synchronized
    fun clearConversation(conversationId: String) {
        entries.keys.removeAll { it.conversationId == conversationId }
    }

    @Synchronized
    fun clearBranch(conversationId: String, branchId: String) {
        entries.keys.removeAll { it.conversationId == conversationId && it.branchId == branchId }
    }

    @Synchronized
    fun clearModel(embeddingModelId: String) {
        entries.keys.removeAll { it.embeddingModelId == embeddingModelId }
    }

    @Synchronized
    fun clear() {
        entries.clear()
    }

    @Synchronized
    fun size(): Int = entries.size

    companion object {
        fun buildKey(
            conversationId: String,
            branchId: String,
            messageId: String,
            embeddingModelId: String,
            text: String,
        ): RpDedupVectorKey = RpDedupVectorKey(
            conversationId = conversationId,
            branchId = branchId,
            messageId = messageId,
            embeddingModelId = embeddingModelId,
            textHash = textHash(text),
        )

        fun textHash(text: String): String = sha256Hex(text)
    }
}

internal fun sha256Hex(value: String): String = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray(Charsets.UTF_8))
    .joinToString("") { byte -> "%02x".format(byte) }
