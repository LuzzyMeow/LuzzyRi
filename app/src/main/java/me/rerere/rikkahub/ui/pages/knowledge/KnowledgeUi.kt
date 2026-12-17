package me.rerere.rikkahub.ui.pages.knowledge

import androidx.annotation.StringRes
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseGroupEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeIndexRunEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeItemEntity
import me.rerere.rikkahub.data.knowledge.KnowledgeFileKind
import me.rerere.rikkahub.data.knowledge.isIndexable
import me.rerere.rikkahub.data.knowledge.kindOf
import me.rerere.rikkahub.data.knowledge.knowledgeImageMime
import java.util.Locale

/**
 * 知识库 UI 的纯逻辑层（`docs/knowledge-base-ui.md` §4 / §5 / §7）。
 *
 * 这里刻意不放任何 `@Composable`：状态映射、面包屑、目录栈、RAG 校验、Markdown 工具栏的
 * 光标运算都是纯函数，能被 JVM 单测直接覆盖（`app/src/test/.../ui/pages/knowledge/`）。
 * 颜色角色用枚举而不是 `Color`，避免在纯逻辑里绑死主题，也便于断言。
 */

// ---- 状态徽标（§7 文案表） ----

/** 状态 → 颜色角色。UI 侧再映射到 `MaterialTheme.colorScheme.*`，这里不出现具体颜色。 */
enum class KnowledgeStatusRole {
    /** 待处理 / 删除中：`onSurfaceVariant` */
    NEUTRAL,

    /** 解析 / 分段 / 向量化：`tertiary` */
    ACTIVE,

    /** 已就绪：`primary` */
    SUCCESS,

    /** 失败：`error` */
    ERROR,
}

data class KnowledgeStatusStyle(
    @StringRes val labelRes: Int,
    val role: KnowledgeStatusRole,
)

/**
 * 条目状态 → 文案与颜色角色。
 *
 * 未知状态按「待处理」处理而不是抛异常：`status` 是落库的字符串，将来加状态时旧版本 UI 不能崩。
 */
fun knowledgeStatusStyle(status: String?): KnowledgeStatusStyle = when (status) {
    KnowledgeItemEntity.STATUS_PARSING ->
        KnowledgeStatusStyle(R.string.knowledge_status_parsing, KnowledgeStatusRole.ACTIVE)

    KnowledgeItemEntity.STATUS_CHUNKING ->
        KnowledgeStatusStyle(R.string.knowledge_status_chunking, KnowledgeStatusRole.ACTIVE)

    KnowledgeItemEntity.STATUS_EMBEDDING ->
        KnowledgeStatusStyle(R.string.knowledge_status_embedding, KnowledgeStatusRole.ACTIVE)

    KnowledgeItemEntity.STATUS_COMPLETED ->
        KnowledgeStatusStyle(R.string.knowledge_status_completed, KnowledgeStatusRole.SUCCESS)

    KnowledgeItemEntity.STATUS_FAILED ->
        KnowledgeStatusStyle(R.string.knowledge_status_failed, KnowledgeStatusRole.ERROR)

    KnowledgeItemEntity.STATUS_DELETING ->
        KnowledgeStatusStyle(R.string.knowledge_status_deleting, KnowledgeStatusRole.NEUTRAL)

    else -> KnowledgeStatusStyle(R.string.knowledge_status_idle, KnowledgeStatusRole.NEUTRAL)
}

/** 进行中的状态：行内显示不确定进度条。 */
fun knowledgeStatusIsActive(status: String?): Boolean = knowledgeStatusStyle(status).role == KnowledgeStatusRole.ACTIVE

/**
 * 库级状态徽标：只有「索引中 / 失败」值得展示，`idle` 不占位。
 *
 * 库没有 `parsing`/`chunking` 这类条目状态，列表页用「待处理」会让人以为库还没建立，
 * 所以这里单独判定：其余状态一律返回 null，卡片上不显示徽标。
 */
fun knowledgeBaseStatusStyle(status: String?): KnowledgeStatusStyle? = when (status) {
    KnowledgeBaseEntity.STATUS_INDEXING ->
        KnowledgeStatusStyle(R.string.knowledge_detail_index_running_short, KnowledgeStatusRole.ACTIVE)

    KnowledgeBaseEntity.STATUS_FAILED ->
        KnowledgeStatusStyle(R.string.knowledge_status_failed, KnowledgeStatusRole.ERROR)

    else -> null
}

// ---- 条目类型 ----

@StringRes
fun knowledgeItemTypeLabelRes(type: String?): Int = when (type) {
    KnowledgeItemEntity.TYPE_FILE -> R.string.knowledge_add_tab_file
    KnowledgeItemEntity.TYPE_NOTE -> R.string.knowledge_type_note
    KnowledgeItemEntity.TYPE_URL -> R.string.knowledge_add_tab_link
    KnowledgeItemEntity.TYPE_DIRECTORY -> R.string.knowledge_add_tab_directory
    else -> R.string.knowledge_status_idle
}

fun knowledgeItemIsDirectory(type: String?): Boolean = type == KnowledgeItemEntity.TYPE_DIRECTORY

// ---- 目录栈与面包屑（§4.4） ----

/** 目录栈元素。只留 id + 名称，UI 不需要整条实体。 */
data class KnowledgeDirRef(val id: String, val name: String)

/** 下钻：把目录压栈。栈里已存在同一 id 时先截断，避免出现 A > B > A。 */
fun pushKnowledgeDirectory(stack: List<KnowledgeDirRef>, dir: KnowledgeDirRef): List<KnowledgeDirRef> {
    val existing = stack.indexOfFirst { it.id == dir.id }
    val base = if (existing >= 0) stack.subList(0, existing) else stack
    return base + dir
}

/** 返回上一级；已经在根时返回空栈（不抛异常）。 */
fun popKnowledgeDirectory(stack: List<KnowledgeDirRef>): List<KnowledgeDirRef> =
    if (stack.isEmpty()) emptyList() else stack.subList(0, stack.size - 1)

/** 当前目录 id：根为 null，与 `itemsFlow(baseId, parentId)` 的入参一致。 */
fun knowledgeCurrentParentId(stack: List<KnowledgeDirRef>): String? = stack.lastOrNull()?.id

/** 面包屑：库名 + 各级目录名。点击第 i 项回退到第 i 级（0 = 库根）。 */
fun knowledgeBreadcrumb(baseName: String, stack: List<KnowledgeDirRef>): List<String> =
    buildList {
        add(baseName)
        stack.forEach { add(it.name) }
    }

// ---- 分组分段（§2.1：未分组置顶） ----

data class KnowledgeGroupSection(
    /** `null` 表示「未分组」，UI 用它当 `stickyHeader` 的 key。 */
    val groupId: String?,
    val name: String?,
    val bases: List<KnowledgeBaseEntity>,
)

/**
 * 把库按分组切成段：**未分组置顶**，其余分组按 `sortOrder`（相同再按名称）稳定排序。
 * 空分组不输出——列表页没有内容的分组只是噪音。
 */
fun groupKnowledgeSections(
    groups: List<KnowledgeBaseGroupEntity>,
    bases: List<KnowledgeBaseEntity>,
): List<KnowledgeGroupSection> {
    val byGroup = bases.groupBy { it.groupId }
    val sections = mutableListOf<KnowledgeGroupSection>()

    val ungrouped = byGroup[null].orEmpty()
    if (ungrouped.isNotEmpty()) {
        sections += KnowledgeGroupSection(groupId = null, name = null, bases = ungrouped)
    }

    groups.sortedWith(compareBy({ it.sortOrder }, { it.name })).forEach { group ->
        val items = byGroup[group.id].orEmpty()
        if (items.isNotEmpty()) {
            sections += KnowledgeGroupSection(groupId = group.id, name = group.name, bases = items)
        }
    }

    // 分组已被删但库的 group_id 还指向它（外键 SET_NULL 之前的瞬时态）：兜进未分组段，避免条目消失。
    val knownIds = groups.map { it.id }.toSet()
    val orphans = bases.filter { it.groupId != null && it.groupId !in knownIds }
    if (orphans.isNotEmpty()) {
        val existing = sections.firstOrNull { it.groupId == null }
        if (existing == null) {
            sections.add(0, KnowledgeGroupSection(null, null, orphans))
        } else {
            sections[0] = existing.copy(bases = existing.bases + orphans)
        }
    }

    return sections
}

// ---- 文件过滤（§4.1：选择器阶段就拒绝） ----

/** 单文件大小上限，与 `KnowledgeParser` 的 `MAX_SOURCE_FILE_BYTES` 对齐（50 MB）。 */
const val KNOWLEDGE_MAX_SOURCE_FILE_BYTES: Long = 50L * 1024 * 1024

enum class KnowledgeFileRejection {
    /** 旧版 Office / RTF / ODF：P1 不解析，提示用 Craft 转换。 */
    LEGACY_OFFICE,

    /** 白名单外（含 html）：不支持。 */
    UNSUPPORTED,

    /** 超过 50 MB。 */
    TOO_LARGE,
}

/**
 * 选中文件后的准入判定。返回 `null` 表示可以入库。
 *
 * 与后端用**同一个** [kindOf] 白名单，不在 UI 另写一份扩展名表（§5.1 的唯一真值）。
 */
fun knowledgeFileRejection(fileName: String, sizeBytes: Long): KnowledgeFileRejection? = when {
    sizeBytes > KNOWLEDGE_MAX_SOURCE_FILE_BYTES -> KnowledgeFileRejection.TOO_LARGE
    kindOf(fileName) == KnowledgeFileKind.LEGACY_OFFICE -> KnowledgeFileRejection.LEGACY_OFFICE
    !isIndexable(kindOf(fileName)) && knowledgeImageMime(fileName) == null -> KnowledgeFileRejection.UNSUPPORTED
    else -> null
}

/** 文件选择器提示里列出的受支持扩展名（按字母序，便于阅读与断言）。 */
fun knowledgeSupportedExtensionList(): List<String> =
    (me.rerere.rikkahub.data.knowledge.INDEXABLE_EXTENSIONS + listOf("jpg", "jpeg", "png")).sorted()

/** 落盘用的安全文件名：去掉路径分隔符与 `..`，空名回退。 */
fun safeKnowledgeFileName(name: String): String {
    val trimmed = name.substringAfterLast('/').substringAfterLast('\\').trim()
    val cleaned = trimmed.replace(Regex("""[\u0000-\u001F<>:"|?*]"""), "_")
    return when {
        cleaned.isEmpty() -> "untitled"
        cleaned == "." || cleaned == ".." -> "untitled"
        else -> cleaned
    }
}

/** 人类可读大小（列表副标题）。0 或负数显示「大小未知」的调用方自己决定，这里给 "0 B"。 */
fun formatKnowledgeSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.ROOT, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.ROOT, "%.1f MB", mb)
    return String.format(Locale.ROOT, "%.1f GB", mb / 1024.0)
}

// ---- 索引进度（§4.1） ----

@StringRes
fun knowledgeIndexPhaseLabelRes(phase: String?): Int = when (phase) {
    KnowledgeIndexRunEntity.PHASE_PARSE -> R.string.knowledge_detail_index_phase_parse
    KnowledgeIndexRunEntity.PHASE_CHUNK -> R.string.knowledge_detail_index_phase_chunk
    KnowledgeIndexRunEntity.PHASE_EMBED -> R.string.knowledge_detail_index_phase_embed
    KnowledgeIndexRunEntity.PHASE_COMMIT -> R.string.knowledge_detail_index_phase_commit
    else -> R.string.knowledge_detail_index_phase_prepare
}

/** 库级进度：`done/total`，`total` 为 0 时返回 null（进度条走不确定态）。 */
fun knowledgeIndexProgress(doneItems: Int, totalItems: Int): Float? {
    if (totalItems <= 0) return null
    return (doneItems.toFloat() / totalItems.toFloat()).coerceIn(0f, 1f)
}

/**
 * 详情页顶部进度行该不该显示这条「活动 run」。
 *
 * `getActiveIndexRun` 是挂起查询，`KnowledgeBaseDetailVM.run` 只随条目 Flow 重读一次；
 * 而 Worker 结束时的最后一步（提交代次改 `generation`/`status=idle`，或 `abort()` 把 run 标成已结束）
 * **不会再改任何条目**，所以 `run` 的最后一个值会停在「仍在跑」的快照上：
 * 失败的库明明已 `failed`、成功的库已 `idle`，顶部却还挂着「解析中 · 0/1」和「取消」按钮，
 * 直到用户退出再进详情才消失（设备上实测到过）。
 *
 * 约定：[KnowledgeBaseEntity.STATUS_INDEXING] 是「正在跑」的唯一真值——Worker 开跑时写它、
 * 提交成功写回 `idle`、失败写 `failed`。库状态一旦离开 `indexing`，旧 run 快照一律不再算活动。
 */
fun knowledgeVisibleIndexRun(
    base: KnowledgeBaseEntity?,
    run: KnowledgeIndexRunEntity?,
): KnowledgeIndexRunEntity? {
    if (run == null) return null
    return run.takeIf { base?.status == KnowledgeBaseEntity.STATUS_INDEXING }
}

/**
 * 索引失败横幅要展示的内容（§4.1「失败必须有可读原因」）。
 *
 * 库状态不是 [KnowledgeBaseEntity.STATUS_FAILED] 时返回 null，页面不占位。
 * 失败时取最近一条 run 的 `error_message`；Worker 的 `abort()` 总会带上原因，
 * 但历史数据可能为空，这时用 [reason] 为 null 让 UI 落到「没有记录失败原因」的兜底文案，
 * 而不是把横幅整块藏起来（藏起来就又回到「失败不可见」的老问题）。
 */
data class KnowledgeIndexFailureNotice(
    val reason: String?,
)

fun knowledgeIndexFailureNotice(
    base: KnowledgeBaseEntity?,
    lastRun: KnowledgeIndexRunEntity?,
): KnowledgeIndexFailureNotice? {
    if (base == null) return null
    if (base.status != KnowledgeBaseEntity.STATUS_FAILED) return null
    return KnowledgeIndexFailureNotice(reason = lastRun?.errorMessage?.takeIf { it.isNotBlank() })
}

// ---- RAG 配置校验（§4.7） ----

const val KNOWLEDGE_CHUNK_SIZE_MIN = 128
const val KNOWLEDGE_CHUNK_SIZE_MAX = 8192
const val KNOWLEDGE_TOP_K_MIN = 1
const val KNOWLEDGE_TOP_K_MAX = 50

/** RAG 面板的编辑草稿。所有字段是字符串，因为用户可能在输入框里留空。 */
data class KnowledgeRagDraft(
    val embeddingModelId: String? = null,
    val chunkSize: String = "",
    val chunkOverlap: String = "",
    val chunkStrategy: String = KnowledgeBaseEntity.CHUNK_STRATEGY_STRUCTURED,
    val chunkSeparator: String = KnowledgeBaseEntity.DEFAULT_CHUNK_SEPARATOR,
    val topK: String = "",
    val threshold: String = "",
    val hybridSearch: Boolean = false,
) {
    companion object {
        fun from(base: KnowledgeBaseEntity): KnowledgeRagDraft = KnowledgeRagDraft(
            embeddingModelId = base.embeddingModelId,
            chunkSize = base.chunkSize.toString(),
            chunkOverlap = base.chunkOverlap.toString(),
            chunkStrategy = base.chunkStrategy,
            chunkSeparator = base.chunkSeparator,
            topK = base.topK.toString(),
            threshold = formatThreshold(base.threshold),
            hybridSearch = base.hybridSearch,
        )
    }
}

/** 校验结果：每个字段单独标红，保存按钮在 [isValid] 为 false 时禁用（与后端双重校验）。 */
data class KnowledgeRagValidation(
    val chunkSizeError: Boolean = false,
    val chunkOverlapError: Boolean = false,
    val topKError: Boolean = false,
    val thresholdError: Boolean = false,
) {
    val isValid: Boolean
        get() = !chunkSizeError && !chunkOverlapError && !topKError && !thresholdError
}

fun validateKnowledgeRagDraft(draft: KnowledgeRagDraft): KnowledgeRagValidation {
    val size = draft.chunkSize.trim().toIntOrNull()
    val overlap = draft.chunkOverlap.trim().toIntOrNull()
    val topK = draft.topK.trim().toIntOrNull()
    val threshold = draft.threshold.trim().toFloatOrNull()

    return KnowledgeRagValidation(
        chunkSizeError = size == null || size < KNOWLEDGE_CHUNK_SIZE_MIN || size > KNOWLEDGE_CHUNK_SIZE_MAX,
        // 重叠必须**严格**小于分块大小；分块大小本身非法时也一并标红，避免出现「重叠合法但无意义」的绿字。
        chunkOverlapError = overlap == null || overlap < 0 || size == null || overlap >= size,
        topKError = topK == null || topK < KNOWLEDGE_TOP_K_MIN || topK > KNOWLEDGE_TOP_K_MAX,
        thresholdError = threshold == null || threshold < 0f || threshold > 1f,
    )
}

/** 校验通过时把草稿落成实体字段；调用方必须先确认 [KnowledgeRagValidation.isValid]。 */
fun KnowledgeRagDraft.applyTo(base: KnowledgeBaseEntity): KnowledgeBaseEntity = base.copy(
    embeddingModelId = embeddingModelId,
    chunkSize = chunkSize.trim().toIntOrNull() ?: base.chunkSize,
    chunkOverlap = chunkOverlap.trim().toIntOrNull() ?: base.chunkOverlap,
    chunkStrategy = chunkStrategy,
    chunkSeparator = chunkSeparator,
    topK = topK.trim().toIntOrNull() ?: base.topK,
    threshold = threshold.trim().toFloatOrNull() ?: base.threshold,
    hybridSearch = hybridSearch,
)

/** 阈值展示：去掉多余的小数位（0.30000001 → "0.3"），供输入框与参数摘要复用。 */
fun formatThreshold(value: Float): String {
    val rounded = String.format(Locale.ROOT, "%.2f", value)
    return rounded.trimEnd('0').trimEnd('.').ifEmpty { "0" }
}

// ---- 召回测试（§4.6） ----

@StringRes
fun knowledgeScoreKindLabelRes(kind: String): Int = when (kind) {
    "rrf" -> R.string.knowledge_recall_score_rrf
    else -> R.string.knowledge_recall_score_cosine
}

/**
 * 分数展示：两种量纲的精度不同（§6.5）。
 * `cosine` 是 0–1，两位小数；`rrf` 是倒数排名融合，量级小得多，三位小数。
 */
fun formatKnowledgeScore(score: Float, kind: String): String = when (kind) {
    "rrf" -> String.format(Locale.ROOT, "%.3f", score)
    else -> String.format(Locale.ROOT, "%.2f", score)
}

/** 最近查询历史：去重、新的在前、最多 5 条（§4.6，只存 `rememberSaveable`，不落库）。 */
fun pushKnowledgeRecallHistory(history: List<String>, query: String): List<String> {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return history
    return (listOf(trimmed) + history.filterNot { it == trimmed }).take(5)
}

// ---- Markdown 工具栏（§3.6 / §4.5） ----

/** 一次文本编辑的结果：新正文 + 新选区（编辑器据此回写 `TextFieldValue`）。 */
data class MarkdownEdit(val text: String, val selectionStart: Int, val selectionEnd: Int)

/**
 * 有选区时用 `prefix`/`suffix` 包裹，并把选区落在被包裹的内容上；
 * 无选区时插入 `prefix + placeholder + suffix` 并选中 `placeholder`，方便直接打字覆盖。
 */
fun wrapMarkdownSelection(
    text: String,
    selectionStart: Int,
    selectionEnd: Int,
    prefix: String,
    suffix: String,
    placeholder: String,
): MarkdownEdit {
    val start = selectionStart.coerceIn(0, text.length)
    val end = selectionEnd.coerceIn(0, text.length)
    val from = minOf(start, end)
    val to = maxOf(start, end)
    val selected = text.substring(from, to)
    val body = selected.ifEmpty { placeholder }
    val newText = text.substring(0, from) + prefix + body + suffix + text.substring(to)
    val bodyStart = from + prefix.length
    return MarkdownEdit(
        text = newText,
        selectionStart = bodyStart,
        selectionEnd = bodyStart + body.length,
    )
}

/**
 * 给选中的每一行加/去行首标记（标题、列表、引用）。
 *
 * 选区跨越的行都处理；已经带同一前缀时视为取消（再点一次即撤销），这样工具栏按钮是幂等的。
 */
fun toggleMarkdownLinePrefix(
    text: String,
    selectionStart: Int,
    selectionEnd: Int,
    prefix: String,
): MarkdownEdit {
    val start = selectionStart.coerceIn(0, text.length)
    val end = selectionEnd.coerceIn(0, text.length)
    val from = minOf(start, end)
    val to = maxOf(start, end)

    val lineStart = text.lastIndexOf('\n', (from - 1).coerceAtLeast(0)).let { if (from == 0) 0 else it + 1 }
    val lineEnd = text.indexOf('\n', to).let { if (it < 0) text.length else it }
    val block = text.substring(lineStart, lineEnd)
    val lines = block.split('\n')
    val allPrefixed = lines.filter { it.isNotBlank() }.all { it.startsWith(prefix) }

    val rewritten = if (allPrefixed) {
        lines.joinToString("\n") { line -> if (line.startsWith(prefix)) line.removePrefix(prefix) else line }
    } else {
        lines.joinToString("\n") { line -> if (line.isBlank()) line else prefix + line }
    }

    val newText = text.substring(0, lineStart) + rewritten + text.substring(lineEnd)
    val delta = rewritten.length - block.length
    return MarkdownEdit(
        text = newText,
        selectionStart = (from + if (allPrefixed) -prefix.length else prefix.length).coerceIn(0, newText.length),
        selectionEnd = (to + delta).coerceIn(0, newText.length),
    )
}

/** 插入独占一行的块（代码块、分隔线）：前后补空行，避免和上下文粘连。 */
fun insertMarkdownBlock(text: String, cursor: Int, block: String): MarkdownEdit {
    val at = cursor.coerceIn(0, text.length)
    val needsLeading = at > 0 && text[at - 1] != '\n'
    val insert = buildString {
        if (needsLeading) append('\n')
        append(block)
        append('\n')
    }
    val newText = text.substring(0, at) + insert + text.substring(at)
    val caret = at + insert.length
    return MarkdownEdit(text = newText, selectionStart = caret, selectionEnd = caret)
}
