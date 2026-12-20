package me.rerere.rikkahub.data.knowledge

import me.rerere.common.android.Logging
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseEntity
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Lorebook
import java.util.UUID
import kotlin.uuid.Uuid

/**
 * 世界书与知识库合并后的稳定 ID 映射。
 *
 * 历史 `knowledge_base.id` 是字符串 UUID；优先原样解析，解析失败时使用基于原始 ID 的
 * name-based UUID，保证启动迁移可重复执行且不会重复创建 Lorebook。
 */
fun worldbookIdForKnowledgeBase(baseId: String): Uuid {
    runCatching { UUID.fromString(baseId) }.getOrNull()?.let { parsed ->
        return Uuid.parse(parsed.toString())
    }
    val namespace = UUID.fromString("6f1c5a44-13a3-4f4c-9f0b-9d7a5d1b2c3e")
    val stable = UUID.nameUUIDFromBytes("$namespace:$baseId".toByteArray(Charsets.UTF_8))
    return Uuid.parse(stable.toString())
}

fun KnowledgeBaseEntity.toLorebook(
    id: Uuid = worldbookIdForKnowledgeBase(this.id),
    fallbackName: String? = null,
): Lorebook = Lorebook(
    id = id,
    name = name.trim().ifEmpty { fallbackName ?: "世界书" },
    description = "由知识库「${name.ifBlank { this.id }}」迁移而来的世界书知识内容。",
    enabled = true,
    knowledgeEmbeddingModelId = embeddingModelId?.let { raw ->
        runCatching { Uuid.parse(raw) }.getOrNull()
    },
    knowledgeRecallEnabled = true,
    knowledgeTopK = topK.coerceIn(1, 20),
    knowledgeThreshold = threshold.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0.30f,
)

/**
 * 启动迁移：知识库 → 世界书，并把旧 `knowledge_base_assistant` 绑定迁入角色的 lorebookIds。
 *
 * 幂等：
 * - 每个 knowledge_base 只会在缺少对应 Lorebook 时补建；
 * - 绑定只增不减，已存在时不会重复添加；
 * - 不对内置角色的 `modeInjectionIds` / 其它锁定字段做任何修改，仅追加 `lorebookIds`。
 */
object WorldbookKnowledgeMigration {
    private const val TAG = "WorldbookKnowledgeMigration"

    data class Result(
        val createdLorebooks: Int = 0,
        val migratedBindings: Int = 0,
        val scannedBases: Int = 0,
        val scannedBindings: Int = 0,
    )

    suspend fun run(
        bases: List<KnowledgeBaseEntity>,
        bindings: List<Pair<String, String>>,
        lorebooks: List<Lorebook>,
        assistants: List<Assistant>,
        updateLorebooks: suspend (List<Lorebook>) -> Unit,
        updateAssistants: suspend (List<Assistant>) -> Unit,
    ): Result {
        val baseById = bases.associateBy { it.id }
        val lorebookIds = lorebooks.mapTo(mutableSetOf()) { it.id }
        val newLorebooks = mutableListOf<Lorebook>()
        var created = 0

        bases.forEach { base ->
            val id = worldbookIdForKnowledgeBase(base.id)
            if (id !in lorebookIds) {
                newLorebooks += base.toLorebook(id)
                lorebookIds += id
                created += 1
            }
        }
        if (newLorebooks.isNotEmpty()) {
            updateLorebooks(lorebooks + newLorebooks)
        }

        val bindingsByAssistant = linkedMapOf<String, MutableSet<Uuid>>()
        var migratedBindingRows = 0
        bindings.forEach { (assistantId, baseId) ->
            if (assistantId.isBlank() || baseId !in baseById) return@forEach
            val lorebookId = worldbookIdForKnowledgeBase(baseId)
            bindingsByAssistant.getOrPut(assistantId) { linkedSetOf() }.add(lorebookId)
            migratedBindingRows += 1
        }
        if (bindingsByAssistant.isNotEmpty()) {
            var changed = 0
            val updatedAssistants = assistants.map { assistant ->
                val additions = bindingsByAssistant[assistant.id.toString()].orEmpty()
                val missing = additions - assistant.lorebookIds
                if (missing.isEmpty()) assistant else {
                    changed += missing.size
                    assistant.copy(lorebookIds = assistant.lorebookIds + missing)
                }
            }
            if (changed > 0) updateAssistants(updatedAssistants)
        }
        Logging.log(
            TAG,
            "scanned ${bases.size} knowledge bases and $migratedBindingRows bindings; created $created worldbooks",
        )
        return Result(
            createdLorebooks = created,
            migratedBindings = migratedBindingRows,
            scannedBases = bases.size,
            scannedBindings = bindings.size,
        )
    }
}
