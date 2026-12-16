package me.rerere.rikkahub.ui.pages.knowledge

import me.rerere.rikkahub.data.db.entity.KnowledgeBaseEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseGroupEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeIndexRunEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeItemEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 知识库 UI 纯逻辑的单测。
 *
 * 这些规则都直接对应用户可见行为：状态徽标文案、目录下钻、未分组置顶、文件准入、
 * RAG 参数校验、召回分数精度。放到 UI 手测会漏掉边界（空栈、未知状态、非法的重叠值等）。
 */
class KnowledgeUiLogicTest {

    private fun base(
        id: String,
        name: String = id,
        groupId: String? = null,
        itemCount: Int = 0,
        status: String = KnowledgeBaseEntity.STATUS_IDLE,
    ) = KnowledgeBaseEntity(
        id = id,
        name = name,
        groupId = groupId,
        status = status,
        itemCount = itemCount,
        createdAt = 0L,
        updatedAt = 0L,
    )

    private fun group(id: String, name: String = id, sortOrder: Int = 0) = KnowledgeBaseGroupEntity(
        id = id,
        name = name,
        sortOrder = sortOrder,
        createdAt = 0L,
        updatedAt = 0L,
    )

    private fun item(
        id: String,
        type: String = KnowledgeItemEntity.TYPE_FILE,
        title: String = id,
        status: String = KnowledgeItemEntity.STATUS_IDLE,
        parentId: String? = null,
        createdAt: Long = 0L,
        sortOrder: Int = 0,
    ) = KnowledgeItemEntity(
        id = id,
        baseId = "base",
        parentId = parentId,
        type = type,
        title = title,
        status = status,
        sortOrder = sortOrder,
        createdAt = createdAt,
        updatedAt = createdAt,
    )

    // ---- 状态映射（§7） ----

    @Test
    fun `每个已知状态映射到对应文案与颜色角色`() {
        assertEquals(KnowledgeStatusRole.NEUTRAL, knowledgeStatusStyle(KnowledgeItemEntity.STATUS_IDLE).role)
        assertEquals(KnowledgeStatusRole.ACTIVE, knowledgeStatusStyle(KnowledgeItemEntity.STATUS_PARSING).role)
        assertEquals(KnowledgeStatusRole.ACTIVE, knowledgeStatusStyle(KnowledgeItemEntity.STATUS_CHUNKING).role)
        assertEquals(KnowledgeStatusRole.ACTIVE, knowledgeStatusStyle(KnowledgeItemEntity.STATUS_EMBEDDING).role)
        assertEquals(KnowledgeStatusRole.SUCCESS, knowledgeStatusStyle(KnowledgeItemEntity.STATUS_COMPLETED).role)
        assertEquals(KnowledgeStatusRole.ERROR, knowledgeStatusStyle(KnowledgeItemEntity.STATUS_FAILED).role)
        assertEquals(KnowledgeStatusRole.NEUTRAL, knowledgeStatusStyle(KnowledgeItemEntity.STATUS_DELETING).role)
    }

    @Test
    fun `未知状态与 null 都回退到待处理而不是崩溃`() {
        assertEquals(
            knowledgeStatusStyle(KnowledgeItemEntity.STATUS_IDLE),
            knowledgeStatusStyle("brand_new_status"),
        )
        assertEquals(
            knowledgeStatusStyle(KnowledgeItemEntity.STATUS_IDLE),
            knowledgeStatusStyle(null),
        )
    }

    @Test
    fun `只有解析分段向量化算进行中`() {
        assertTrue(knowledgeStatusIsActive(KnowledgeItemEntity.STATUS_PARSING))
        assertTrue(knowledgeStatusIsActive(KnowledgeItemEntity.STATUS_CHUNKING))
        assertTrue(knowledgeStatusIsActive(KnowledgeItemEntity.STATUS_EMBEDDING))
        assertFalse(knowledgeStatusIsActive(KnowledgeItemEntity.STATUS_COMPLETED))
        assertFalse(knowledgeStatusIsActive(KnowledgeItemEntity.STATUS_FAILED))
        assertFalse(knowledgeStatusIsActive(KnowledgeItemEntity.STATUS_IDLE))
    }

    // ---- 目录栈与面包屑（§4.4） ----

    @Test
    fun `目录下钻压栈并在根目录时 parentId 为 null`() {
        val stack = pushKnowledgeDirectory(emptyList(), KnowledgeDirRef("d1", "A"))
        assertEquals(listOf("d1"), stack.map { it.id })
        assertEquals("d1", knowledgeCurrentParentId(stack))
        assertNull(knowledgeCurrentParentId(emptyList()))
    }

    @Test
    fun `重复下钻同一目录会截断旧路径避免出现环`() {
        val stack = listOf(
            KnowledgeDirRef("d1", "A"),
            KnowledgeDirRef("d2", "B"),
        )
        val pushed = pushKnowledgeDirectory(stack, KnowledgeDirRef("d1", "A"))
        assertEquals(listOf("d1"), pushed.map { it.id })
    }

    @Test
    fun `返回上一级在根目录时保持空栈`() {
        assertEquals(emptyList<KnowledgeDirRef>(), popKnowledgeDirectory(emptyList()))
        val popped = popKnowledgeDirectory(listOf(KnowledgeDirRef("d1", "A")))
        assertTrue(popped.isEmpty())
    }

    @Test
    fun `面包屑第一项是库名后续是目录名`() {
        val crumbs = knowledgeBreadcrumb(
            baseName = "手册",
            stack = listOf(KnowledgeDirRef("d1", "A"), KnowledgeDirRef("d2", "B")),
        )
        assertEquals(listOf("手册", "A", "B"), crumbs)
    }

    @Test
    fun `空目录栈的面包屑只有库名`() {
        assertEquals(listOf("手册"), knowledgeBreadcrumb("手册", emptyList()))
    }

    // ---- 分组分段（§2.1） ----

    @Test
    fun `未分组永远排在最前`() {
        val sections = groupKnowledgeSections(
            groups = listOf(group("g1", "分组一", sortOrder = 0)),
            bases = listOf(base("b2", groupId = "g1"), base("b1", groupId = null)),
        )
        assertEquals(listOf(null, "g1"), sections.map { it.groupId })
        assertEquals(listOf("b1"), sections.first().bases.map { it.id })
    }

    @Test
    fun `分组按 sortOrder 再按名称排序`() {
        val sections = groupKnowledgeSections(
            groups = listOf(
                group("g2", "B", sortOrder = 2),
                group("g1", "A", sortOrder = 1),
                group("g3", "A", sortOrder = 1),
            ),
            bases = listOf(
                base("b1", groupId = "g1"),
                base("b2", groupId = "g2"),
                base("b3", groupId = "g3"),
            ),
        )
        assertEquals(listOf("g1", "g3", "g2"), sections.map { it.groupId })
    }

    @Test
    fun `空分组不输出`() {
        val sections = groupKnowledgeSections(
            groups = listOf(group("g1"), group("g2")),
            bases = listOf(base("b1", groupId = "g2")),
        )
        assertEquals(listOf("g2"), sections.map { it.groupId })
    }

    @Test
    fun `分组已被删但库还指向它时兜进未分组`() {
        val sections = groupKnowledgeSections(
            groups = emptyList(),
            bases = listOf(base("b1", groupId = "gone")),
        )
        assertEquals(1, sections.size)
        assertNull(sections.single().groupId)
        assertEquals(listOf("b1"), sections.single().bases.map { it.id })
    }

    // ---- 文件准入（§4.1） ----

    @Test
    fun `白名单格式可以入库`() {
        listOf("a.txt", "b.md", "c.pdf", "d.docx", "e.xlsx", "f.pptx", "g.epub", "h.csv").forEach { name ->
            assertNull("$name 应该可以入库", knowledgeFileRejection(name, 1024L))
        }
    }

    @Test
    fun `旧版 Office 单独提示 Craft 转换`() {
        listOf("a.doc", "b.xls", "c.ppt", "d.rtf", "e.odt").forEach { name ->
            assertEquals(
                "$name 应判为旧版 Office",
                KnowledgeFileRejection.LEGACY_OFFICE,
                knowledgeFileRejection(name, 1024L),
            )
        }
    }

    @Test
    fun `白名单外格式拒绝`() {
        assertEquals(KnowledgeFileRejection.UNSUPPORTED, knowledgeFileRejection("page.html", 1024L))
        assertEquals(KnowledgeFileRejection.UNSUPPORTED, knowledgeFileRejection("archive.zip", 1024L))
        assertEquals(KnowledgeFileRejection.UNSUPPORTED, knowledgeFileRejection("noext", 1024L))
    }

    @Test
    fun `超过 50 MB 直接拒绝且优先级高于格式判定`() {
        val oversize = KNOWLEDGE_MAX_SOURCE_FILE_BYTES + 1
        assertEquals(KnowledgeFileRejection.TOO_LARGE, knowledgeFileRejection("big.pdf", oversize))
        // 旧版 Office 且超限时先报大小：用户改格式也没用，先要缩小文件
        assertEquals(KnowledgeFileRejection.TOO_LARGE, knowledgeFileRejection("big.doc", oversize))
        assertNull(knowledgeFileRejection("exact.pdf", KNOWLEDGE_MAX_SOURCE_FILE_BYTES))
    }

    @Test
    fun `受支持扩展名列表包含常见格式且有序`() {
        val list = knowledgeSupportedExtensionList()
        assertTrue(list.contains("pdf"))
        assertTrue(list.contains("md"))
        assertFalse("html 不在 P1 白名单", list.contains("html"))
        assertEquals(list.sorted(), list)
    }

    @Test
    fun `文件名清洗去掉路径分隔符与控制字符`() {
        assertEquals("a.txt", safeKnowledgeFileName("../a.txt"))
        assertEquals("b.txt", safeKnowledgeFileName("dir\\b.txt"))
        assertEquals("untitled", safeKnowledgeFileName("   "))
        assertEquals("untitled", safeKnowledgeFileName(".."))
        assertEquals("a_b.txt", safeKnowledgeFileName("a:b.txt"))
    }

    @Test
    fun `大小格式化覆盖 B KB MB GB 与零值`() {
        assertEquals("0 B", formatKnowledgeSize(0))
        assertEquals("512 B", formatKnowledgeSize(512))
        assertEquals("1.0 KB", formatKnowledgeSize(1024))
        assertEquals("1.5 MB", formatKnowledgeSize((1.5 * 1024 * 1024).toLong()))
        assertTrue(formatKnowledgeSize(3L * 1024 * 1024 * 1024).endsWith("GB"))
    }

    // ---- 索引进度（§4.1） ----

    @Test
    fun `库级进度在 total 为零时返回 null 走不确定态`() {
        assertNull(knowledgeIndexProgress(0, 0))
        assertEquals(0.5f, knowledgeIndexProgress(5, 10)!!, 0.0001f)
        assertEquals(1f, knowledgeIndexProgress(99, 10)!!, 0.0001f)
    }

    @Test
    fun `未知 phase 回退到准备中`() {
        assertEquals(
            knowledgeIndexPhaseLabelRes(KnowledgeIndexRunEntity.PHASE_PREPARE),
            knowledgeIndexPhaseLabelRes("unknown_phase"),
        )
    }

    // ---- 索引失败横幅（§4.1「失败必须有可读原因」） ----

    private fun run(
        errorMessage: String? = null,
        finishedAt: Long? = 1L,
    ) = KnowledgeIndexRunEntity(
        id = "run",
        baseId = "base",
        generation = 0,
        phase = KnowledgeIndexRunEntity.PHASE_PREPARE,
        startedAt = 0L,
        finishedAt = finishedAt,
        errorMessage = errorMessage,
    )

    @Test
    fun `只有库状态失败才出失败横幅`() {
        val failed = base("base", status = KnowledgeBaseEntity.STATUS_FAILED)
        assertNotNull(knowledgeIndexFailureNotice(failed, run("未配置可用的嵌入模型，无法建立索引")))

        assertNull(knowledgeIndexFailureNotice(base("base"), run("x")))
        assertNull(knowledgeIndexFailureNotice(base("base", status = KnowledgeBaseEntity.STATUS_INDEXING), run("x")))
        // 库还没加载完时不要抢着报错
        assertNull(knowledgeIndexFailureNotice(null, run("x")))
    }

    @Test
    fun `失败横幅展示最近一条 run 的原因`() {
        val notice = knowledgeIndexFailureNotice(
            base("base", status = KnowledgeBaseEntity.STATUS_FAILED),
            run("未配置可用的嵌入模型，无法建立索引"),
        )
        assertEquals("未配置可用的嵌入模型，无法建立索引", notice?.reason)
    }

    @Test
    fun `失败但 run 缺失或原因为空时仍出横幅并交给兜底文案`() {
        val failed = base("base", status = KnowledgeBaseEntity.STATUS_FAILED)
        // run 整条没有：横幅不能消失，否则又回到「失败不可见」
        assertNull(knowledgeIndexFailureNotice(failed, null)?.reason)
        assertNotNull(knowledgeIndexFailureNotice(failed, null))
        // 原因为空白串：同样按「没有记录原因」处理，不要把空串渲染成一行空行
        assertNull(knowledgeIndexFailureNotice(failed, run("   "))?.reason)
        assertNull(knowledgeIndexFailureNotice(failed, run(null))?.reason)
    }

    // ---- RAG 校验（§4.7） ----

    private fun draft(
        chunkSize: String = "1024",
        chunkOverlap: String = "200",
        topK: String = "6",
        threshold: String = "0",
    ) = KnowledgeRagDraft(
        chunkSize = chunkSize,
        chunkOverlap = chunkOverlap,
        topK = topK,
        threshold = threshold,
    )

    @Test
    fun `默认草稿合法`() {
        assertTrue(validateKnowledgeRagDraft(draft()).isValid)
    }

    @Test
    fun `重叠必须严格小于分块大小`() {
        assertTrue(validateKnowledgeRagDraft(draft(chunkSize = "512", chunkOverlap = "512")).chunkOverlapError)
        assertTrue(validateKnowledgeRagDraft(draft(chunkSize = "512", chunkOverlap = "513")).chunkOverlapError)
        assertFalse(validateKnowledgeRagDraft(draft(chunkSize = "512", chunkOverlap = "511")).chunkOverlapError)
    }

    @Test
    fun `分块大小越界与空值都标红`() {
        assertTrue(validateKnowledgeRagDraft(draft(chunkSize = "127")).chunkSizeError)
        assertTrue(validateKnowledgeRagDraft(draft(chunkSize = "8193")).chunkSizeError)
        assertTrue(validateKnowledgeRagDraft(draft(chunkSize = "")).chunkSizeError)
        assertFalse(validateKnowledgeRagDraft(draft(chunkSize = "128", chunkOverlap = "0")).chunkSizeError)
        assertFalse(validateKnowledgeRagDraft(draft(chunkSize = "8192", chunkOverlap = "0")).chunkSizeError)
    }

    @Test
    fun `分块大小非法时重叠一并标红避免绿字误导`() {
        val validation = validateKnowledgeRagDraft(draft(chunkSize = "", chunkOverlap = "200"))
        assertTrue(validation.chunkSizeError)
        assertTrue(validation.chunkOverlapError)
        assertFalse(validation.isValid)
    }

    @Test
    fun `TopK 与阈值范围校验`() {
        assertTrue(validateKnowledgeRagDraft(draft(topK = "0")).topKError)
        assertTrue(validateKnowledgeRagDraft(draft(topK = "51")).topKError)
        assertFalse(validateKnowledgeRagDraft(draft(topK = "1")).topKError)
        assertFalse(validateKnowledgeRagDraft(draft(topK = "50")).topKError)

        assertTrue(validateKnowledgeRagDraft(draft(threshold = "-0.1")).thresholdError)
        assertTrue(validateKnowledgeRagDraft(draft(threshold = "1.1")).thresholdError)
        assertFalse(validateKnowledgeRagDraft(draft(threshold = "0.3")).thresholdError)
    }

    @Test
    fun `校验通过后写回实体字段`() {
        val original = base("b1").copy(chunkSize = 1024, chunkOverlap = 200, topK = 6, threshold = 0f)
        val next = draft(chunkSize = "512", chunkOverlap = "64", topK = "8", threshold = "0.25")
            .applyTo(original)
        assertEquals(512, next.chunkSize)
        assertEquals(64, next.chunkOverlap)
        assertEquals(8, next.topK)
        assertEquals(0.25f, next.threshold, 0.0001f)
    }

    @Test
    fun `阈值格式化去掉多余小数位`() {
        assertEquals("0", formatThreshold(0f))
        assertEquals("0.3", formatThreshold(0.3f))
        assertEquals("1", formatThreshold(1f))
        assertEquals("0.25", formatThreshold(0.25f))
    }

    // ---- 召回测试（§4.6） ----

    @Test
    fun `分数精度按量纲区分`() {
        assertEquals("0.83", formatKnowledgeScore(0.8312f, "cosine"))
        assertEquals("0.021", formatKnowledgeScore(0.0214f, "rrf"))
        assertEquals("0.91", formatKnowledgeScore(0.9134f, "cosine"))
    }

    @Test
    fun `未知 scoreKind 按 cosine 处理`() {
        assertEquals(formatKnowledgeScore(0.5f, "cosine"), formatKnowledgeScore(0.5f, "something"))
    }

    @Test
    fun `查询历史去重且新的在前最多五条`() {
        var history = emptyList<String>()
        listOf("a", "b", "a", "c", "d", "e", "f").forEach { history = pushKnowledgeRecallHistory(history, it) }
        // 重复的 "a" 被移到最前，随后被后来的 5 条挤出窗口
        assertEquals(listOf("f", "e", "d", "c", "a"), history)
    }

    @Test
    fun `重复查询只保留一条并置顶`() {
        val history = pushKnowledgeRecallHistory(listOf("b", "a"), "a")
        assertEquals(listOf("a", "b"), history)
    }

    @Test
    fun `空白查询不进入历史`() {
        val history = pushKnowledgeRecallHistory(listOf("a"), "   ")
        assertEquals(listOf("a"), history)
    }

    // ---- 条目排序 ----

    @Test
    fun `目录排在文件前面其余按 sortOrder 与创建时间`() {
        val sorted = listOf(
            item("f2", type = KnowledgeItemEntity.TYPE_FILE, sortOrder = 0, createdAt = 2),
            item("d1", type = KnowledgeItemEntity.TYPE_DIRECTORY, sortOrder = 5, createdAt = 9),
            item("f1", type = KnowledgeItemEntity.TYPE_FILE, sortOrder = 0, createdAt = 1),
        ).sortedWith(KNOWLEDGE_ITEM_ORDER)
        assertEquals(listOf("d1", "f1", "f2"), sorted.map { it.id })
    }

    // ---- 条目类型 ----

    @Test
    fun `只有 directory 类型算目录`() {
        assertTrue(knowledgeItemIsDirectory(KnowledgeItemEntity.TYPE_DIRECTORY))
        assertFalse(knowledgeItemIsDirectory(KnowledgeItemEntity.TYPE_FILE))
        assertFalse(knowledgeItemIsDirectory(null))
    }

    // ---- 库级进度行可见性 ----

    @Test
    fun `库处于 indexing 时活动 run 才显示进度行`() {
        val indexing = base("base", status = KnowledgeBaseEntity.STATUS_INDEXING)
        assertNotNull(knowledgeVisibleIndexRun(indexing, run(finishedAt = null)))
    }

    @Test
    fun `库已 failed 或 idle 时残留的活动 run 不再显示为仍在跑`() {
        val active = run(finishedAt = null)
        // Worker 结束时不再改条目，run 的最后一个快照可能仍是 finished_at=null；以库状态为准。
        assertNull(knowledgeVisibleIndexRun(base("base", status = KnowledgeBaseEntity.STATUS_FAILED), active))
        assertNull(knowledgeVisibleIndexRun(base("base", status = KnowledgeBaseEntity.STATUS_IDLE), active))
        assertNull(knowledgeVisibleIndexRun(null, active))
        assertNull(knowledgeVisibleIndexRun(base("base", status = KnowledgeBaseEntity.STATUS_INDEXING), null))
    }
}
