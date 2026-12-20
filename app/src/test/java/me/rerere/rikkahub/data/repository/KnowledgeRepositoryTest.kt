package me.rerere.rikkahub.data.repository

import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.dao.KnowledgeBaseDao
import me.rerere.rikkahub.data.db.dao.KnowledgeBaseAssistantDao
import me.rerere.rikkahub.data.db.dao.KnowledgeBaseGroupDao
import me.rerere.rikkahub.data.db.dao.KnowledgeChunkDao
import me.rerere.rikkahub.data.db.dao.KnowledgeEmbeddingDao
import me.rerere.rikkahub.data.db.dao.KnowledgeIndexRunDao
import me.rerere.rikkahub.data.db.dao.KnowledgeItemDao
import me.rerere.rikkahub.data.db.dao.KnowledgeNoteDao
import me.rerere.rikkahub.data.db.dao.KnowledgeUrlSnapshotDao
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseAssistantEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeBaseGroupEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeChunkEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeEmbeddingEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeEmbeddingRow
import me.rerere.rikkahub.data.db.entity.KnowledgeIndexRunEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeItemEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeNoteEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeUrlSnapshotEntity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 知识库数据层的单测。
 *
 * 这里用内存里的假 DAO 验证 **Repository 编排**（建组 → 建库 → 建条目 → 建笔记的链路、冗余计数、
 * 磁盘清理、代次提交的委托与顺序）。假 DAO **不覆盖** `KnowledgeBaseDao.switchGeneration`，
 * 所以测试跑的就是接口里那个 `@Transaction` 默认实现的真实组合顺序。
 *
 * SQL 层面的外键语义（`ON DELETE CASCADE` / `ON DELETE SET NULL`）由 Room 生成的 DDL 保证，
 * 不能靠假 DAO 证明，因此另由真实 SQLite 执行 `app/schemas/.../41.json` 的建表语句核对
 * （见交付说明的 TEST_RESULTS）。本项目没有 Robolectric，`room-testing` 只加在 `androidTest`，
 * 单测里无法起真实 Room 实例。
 */
class KnowledgeRepositoryTest {
    private val groupDao = FakeKnowledgeBaseGroupDao()
    private val baseDao = FakeKnowledgeBaseDao()
    private val bindingDao = FakeKnowledgeBaseAssistantDao()
    private val itemDao = FakeKnowledgeItemDao()
    private val noteDao = FakeKnowledgeNoteDao()
    private val urlSnapshotDao = FakeKnowledgeUrlSnapshotDao()
    private val chunkDao = FakeKnowledgeChunkDao()
    private val embeddingDao = FakeKnowledgeEmbeddingDao()
    private val indexRunDao = FakeKnowledgeIndexRunDao()

    private val filesRoot: File =
        File(System.getProperty("java.io.tmpdir"), "kb-repo-test-${UUID.randomUUID()}").apply { mkdirs() }

    private val repository = KnowledgeRepository(
        filesRoot = filesRoot,
        groupDao = groupDao,
        baseDao = baseDao,
        bindingDao = bindingDao,
        itemDao = itemDao,
        noteDao = noteDao,
        urlSnapshotDao = urlSnapshotDao,
        chunkDao = chunkDao,
        embeddingDao = embeddingDao,
        indexRunDao = indexRunDao,
    )

    @After
    fun tearDown() {
        FakeKnowledgeStore.reset()
        filesRoot.deleteRecursively()
    }

    private fun item(
        id: String,
        baseId: String,
        parentId: String? = null,
        type: String = KnowledgeItemEntity.TYPE_NOTE,
        title: String = "条目",
        contentHash: String? = null,
    ) = KnowledgeItemEntity(
        id = id,
        baseId = baseId,
        parentId = parentId,
        type = type,
        title = title,
        contentHash = contentHash,
        createdAt = 1L,
        updatedAt = 1L,
    )

    private fun chunk(
        id: String,
        itemId: String,
        baseId: String,
        generation: Int,
        ordinal: Int = 0,
    ) = KnowledgeChunkEntity(
        id = id,
        itemId = itemId,
        baseId = baseId,
        ordinal = ordinal,
        text = "分块正文 $id",
        tokenEstimate = 4,
        contentHash = "hash-$id",
        generation = generation,
        createdAt = 1L,
    )

    @Test
    fun `建组到建笔记的链路是通的`() = runBlocking {
        val groupId = repository.createGroup("技术资料")
        val baseId = repository.createBase("RikkaHub", groupId)
        val itemId = repository.createItem(item("item-1", baseId, title = "安装笔记"))

        repository.upsertNote(itemId, "# 安装\n\n内容")

        assertEquals(listOf("技术资料"), repository.groupsFlow().firstValue().map { it.name })
        assertEquals(listOf("RikkaHub"), repository.basesFlow().firstValue().map { it.name })
        assertEquals(listOf("安装笔记"), repository.itemsFlow(baseId, null).firstValue().map { it.title })
        assertEquals("# 安装\n\n内容", repository.getNote(itemId))
        assertEquals(groupId, repository.getBase(baseId)?.groupId)
        assertEquals("安装笔记", repository.getItem(itemId)?.title)
    }

    @Test
    fun `新建分组按已有最大 sort_order 递增`() = runBlocking {
        repository.createGroup("一")
        repository.createGroup("二")
        repository.createGroup("三")

        val orders = repository.groupsFlow().firstValue().map { it.sortOrder }
        assertEquals(listOf(0, 1, 2), orders)
    }

    @Test
    fun `建条目会刷新 knowledge_base 的 item_count`() = runBlocking {
        val baseId = repository.createBase("库", null)
        assertEquals(0, repository.getBase(baseId)?.itemCount)

        repository.createItem(item("item-1", baseId))
        repository.createItem(item("item-2", baseId))

        assertEquals(2, repository.getBase(baseId)?.itemCount)
        assertEquals(2, repository.countItems(baseId))
    }

    @Test
    fun `删条目后计数回落且条目目录被清掉`() = runBlocking {
        val baseId = repository.createBase("库", null)
        val itemId = repository.createItem(item("item-1", baseId))
        val dir = repository.itemDir(baseId, itemId).apply { mkdirs() }
        File(dir, "原文.txt").writeText("内容")
        assertTrue(dir.exists())

        repository.deleteItem(itemId)

        assertNull(repository.getItem(itemId))
        assertEquals(0, repository.getBase(baseId)?.itemCount)
        assertFalse("条目目录应随条目一起删除", dir.exists())
    }

    @Test
    fun `批量删条目会逐条清目录并按库刷新一次计数`() = runBlocking {
        val baseId = repository.createBase("库", null)
        repository.createItem(item("item-1", baseId))
        repository.createItem(item("item-2", baseId))
        repository.createItem(item("item-3", baseId))
        val dirs = listOf("item-1", "item-2").map { repository.itemDir(baseId, it).apply { mkdirs() } }

        repository.deleteItems(listOf("item-1", "item-2"))

        assertEquals(1, repository.countItems(baseId))
        assertEquals(1, repository.getBase(baseId)?.itemCount)
        dirs.forEach { assertFalse("$it 应被删除", it.exists()) }
    }

    @Test
    fun `删库后条目与目录一起消失`() = runBlocking {
        val baseId = repository.createBase("库", null)
        val itemId = repository.createItem(item("item-1", baseId))
        repository.upsertNote(itemId, "正文")
        repository.insertChunks(listOf(chunk("c-0", itemId, baseId, generation = 0)))
        repository.insertEmbeddings(
            listOf(KnowledgeEmbeddingEntity("c-0", "model", 8, "AAA=", 0.5f, "hash", 1L))
        )
        val baseDir = repository.baseDir(baseId).apply { mkdirs() }
        repository.itemDir(baseId, itemId).mkdirs()

        repository.deleteBase(baseId)

        assertNull(repository.getBase(baseId))
        assertEquals(0, repository.countItems(baseId))
        assertEquals("条目应随库级联删除", 0, repository.countChunks(baseId, 0))
        assertEquals("向量应随分块级联删除", 0, repository.countEmbeddings(baseId, 0))
        assertFalse("库目录应递归删除", baseDir.exists())
    }

    @Test
    fun `删世界书联动清理知识库条目与文件`() = runBlocking {
        val worldbookId = "88888888-8888-4888-8888-888888888888"
        val base = repository.ensureBaseForLorebook(
            baseId = worldbookId,
            name = "世界书知识",
            topK = 4,
            threshold = 0.3f,
        )
        assertEquals(worldbookId, base.id)
        val itemId = repository.createItem(item("item-1", worldbookId))
        repository.upsertNote(itemId, "正文")
        val baseDir = repository.baseDir(worldbookId).apply { mkdirs() }
        repository.itemDir(worldbookId, itemId).mkdirs()

        repository.deleteBaseForLorebook(worldbookId)

        assertNull(repository.getBase(worldbookId))
        assertEquals(0, repository.countItems(worldbookId))
        assertFalse("世界书删除后知识目录应递归清理", baseDir.exists())
    }

    @Test
    fun `删分组不删库而是把 group_id 置空`() = runBlocking {
        val groupId = repository.createGroup("临时分组")
        val baseId = repository.createBase("库", groupId)

        repository.deleteGroup(groupId)

        assertNull(repository.getBase(baseId)?.groupId)
        assertNotNull("库本身必须保留", repository.getBase(baseId))
        assertTrue(repository.groupsFlow().firstValue().isEmpty())
    }

    @Test
    fun `commitGeneration 切换代次并删掉旧代次的 chunk`() = runBlocking {
        val baseId = repository.createBase("库", null)
        val itemId = repository.createItem(item("item-1", baseId))
        repository.insertChunks(
            listOf(
                chunk("c-old-0", itemId, baseId, generation = 0, ordinal = 0),
                chunk("c-old-1", itemId, baseId, generation = 0, ordinal = 1),
                chunk("c-new-0", itemId, baseId, generation = 1, ordinal = 0),
            )
        )
        repository.insertEmbeddings(
            listOf(
                KnowledgeEmbeddingEntity("c-old-0", "model", 8, "AAA=", 0.5f, "hash", 1L),
                KnowledgeEmbeddingEntity("c-new-0", "model", 8, "BBB=", 0.5f, "hash", 1L),
            )
        )

        repository.commitGeneration(baseId, generation = 1)

        assertEquals(1, repository.getBase(baseId)?.generation)
        assertEquals(listOf("c-new-0"), repository.listChunks(baseId, 1).map { it.id })
        assertEquals(0, repository.countChunks(baseId, 0))
        // 旧代次的向量随 chunk 的外键 CASCADE 一起走；这里核对仓库把删除交给了同一个组合操作
        assertEquals(1, repository.countEmbeddings(baseId, 1))
    }

    @Test
    fun `missing staged item chunks leave the active item and index intact`() = runBlocking {
        val baseId = repository.createBase("库", null)
        val itemId = repository.createItem(item("item-1", baseId))
        repository.insertChunks(listOf(chunk("c-old", itemId, baseId, generation = 0)))

        val result = runCatching { repository.commitItemGeneration(baseId, itemId, generation = 1) }

        assertTrue(result.exceptionOrNull() is IllegalStateException)
        assertEquals(itemId, repository.getItem(itemId)?.id)
        assertEquals(listOf("c-old"), repository.listChunksForItem(itemId, generation = 0).map { it.id })
    }

    @Test
    fun `commitGeneration 在新代次为空时清空全部 chunk`() = runBlocking {
        val baseId = repository.createBase("库", null)
        val itemId = repository.createItem(item("item-1", baseId))
        repository.insertChunks(listOf(chunk("c-old", itemId, baseId, generation = 0)))

        repository.commitGeneration(baseId, generation = 3)

        assertEquals(3, repository.getBase(baseId)?.generation)
        assertTrue(repository.listChunks(baseId, 0).isEmpty())
        assertEquals(0, repository.countChunks(baseId, 3))
    }

    @Test
    fun `按代次删分块只删该代次，旧代次保留`() = runBlocking {
        val baseId = repository.createBase("库", null)
        val itemId = repository.createItem(item("item-1", baseId))
        repository.insertChunks(
            listOf(
                chunk("c-old-0", itemId, baseId, generation = 0, ordinal = 0),
                chunk("c-old-1", itemId, baseId, generation = 0, ordinal = 1),
                chunk("c-new-0", itemId, baseId, generation = 1, ordinal = 0),
            )
        )

        repository.deleteChunksByItemAndGeneration(itemId, generation = 1)

        assertEquals(listOf("c-old-0", "c-old-1"), repository.listChunks(baseId, 0).map { it.id })
        assertEquals(0, repository.countChunks(baseId, 1))
    }

    @Test
    fun `重建索引期间新旧代次的分块并存直到提交`() = runBlocking {
        val baseId = repository.createBase("库", null)
        val itemId = repository.createItem(item("item-1", baseId))
        repository.insertChunks(listOf(chunk("c-old-0", itemId, baseId, generation = 0)))

        // 模拟重建：写新代次前只清本代次残留（此处无残留），再写新代次分块。
        repository.deleteChunksByItemAndGeneration(itemId, generation = 1)
        repository.insertChunks(listOf(chunk("c-new-0", itemId, baseId, generation = 1, ordinal = 0)))

        assertEquals(1, repository.countChunks(baseId, 0))
        assertEquals(1, repository.countChunks(baseId, 1))

        repository.commitGeneration(baseId, generation = 1)

        assertEquals(0, repository.countChunks(baseId, 0))
        assertEquals(listOf("c-new-0"), repository.listChunks(baseId, 1).map { it.id })
    }

    @Test
    fun `放弃未提交代次会回滚本轮已完成条目，旧代次索引保留`() = runBlocking {
        val baseId = repository.createBase("库", null)
        val rebuilt = repository.createItem(item("item-rebuilt", baseId))
        val fresh = repository.createItem(item("item-fresh", baseId))
        repository.insertChunks(listOf(chunk("c-old", rebuilt, baseId, generation = 0)))

        // 本轮（generation=1）里 rebuilt 重做成功、fresh 也成功，但整轮随后被 abort。
        repository.insertChunks(listOf(chunk("c-new", rebuilt, baseId, generation = 1)))
        repository.updateItem(
            repository.getItem(rebuilt)!!.copy(
                status = KnowledgeItemEntity.STATUS_COMPLETED,
                chunkCount = 1,
                indexedGeneration = 1,
            )
        )
        repository.updateItem(
            repository.getItem(fresh)!!.copy(
                status = KnowledgeItemEntity.STATUS_COMPLETED,
                chunkCount = 1,
                indexedGeneration = 1,
            )
        )

        repository.discardGeneration(baseId, generation = 1)

        // 旧代次仍在，且 rebuilt 被指回旧代次，而不是「已完成但没有 chunk」。
        assertEquals(listOf("c-old"), repository.listChunks(baseId, 0).map { it.id })
        assertEquals(0, repository.countChunks(baseId, 1))
        assertEquals(KnowledgeItemEntity.STATUS_COMPLETED, repository.getItem(rebuilt)?.status)
        assertEquals(0, repository.getItem(rebuilt)?.indexedGeneration)
        assertEquals(1, repository.getItem(rebuilt)?.chunkCount)
        // fresh 在旧代次没有分块 → 退回 idle，下一轮重做。
        assertEquals(KnowledgeItemEntity.STATUS_IDLE, repository.getItem(fresh)?.status)
        assertEquals(0, repository.getItem(fresh)?.indexedGeneration)
        assertEquals(0, repository.getItem(fresh)?.chunkCount)
    }

    @Test
    fun `放弃已提交代次不会删掉在用索引`() = runBlocking {
        val baseId = repository.createBase("库", null)
        val itemId = repository.createItem(item("item-1", baseId))
        repository.insertChunks(listOf(chunk("c-0", itemId, baseId, generation = 0)))

        // 提交失败收尾等场景可能拿已提交的代次调进来：必须什么都不做。
        repository.discardGeneration(baseId, generation = 0)

        assertEquals(listOf("c-0"), repository.listChunks(baseId, 0).map { it.id })
    }

    @Test
    fun `同库按 content_hash 能找到已有条目`() = runBlocking {
        val baseId = repository.createBase("库", null)
        repository.createItem(item("item-1", baseId, contentHash = "abc"))

        assertEquals("item-1", repository.findByContentHash(baseId, "abc")?.id)
        assertNull(repository.findByContentHash(baseId, "def"))
    }

    @Test
    fun `子条目按 parent 分流，根条目列表不含子条目`() = runBlocking {
        val baseId = repository.createBase("库", null)
        val dirId = repository.createItem(item("dir", baseId, type = KnowledgeItemEntity.TYPE_DIRECTORY))
        repository.createItem(item("child", baseId, parentId = dirId, title = "子条目"))

        assertEquals(listOf("dir"), repository.itemsFlow(baseId, null).firstValue().map { it.id })
        assertEquals(listOf("child"), repository.itemsFlow(baseId, dirId).firstValue().map { it.id })
    }

    @Test
    fun `链接快照可读回`() = runBlocking {
        val baseId = repository.createBase("库", null)
        val itemId = repository.createItem(item("item-1", baseId, type = KnowledgeItemEntity.TYPE_URL))

        repository.upsertUrlSnapshot(
            KnowledgeUrlSnapshotEntity(
                itemId = itemId,
                url = "https://example.com/doc",
                title = "示例",
                httpStatus = 200,
                fetchedAt = 42L,
            )
        )

        val snapshot = repository.getUrlSnapshot(itemId)
        assertEquals("https://example.com/doc", snapshot?.url)
        assertEquals(200, snapshot?.httpStatus)
    }

    @Test
    fun `索引任务可写入并读回进行中的那一条`() = runBlocking {
        val baseId = repository.createBase("库", null)
        repository.upsertIndexRun(
            KnowledgeIndexRunEntity(
                id = "run-1",
                baseId = baseId,
                generation = 1,
                phase = KnowledgeIndexRunEntity.PHASE_PARSE,
                totalItems = 3,
                startedAt = 10L,
            )
        )

        val active = repository.getActiveIndexRun(baseId)
        assertEquals("run-1", active?.id)
        assertEquals(KnowledgeIndexRunEntity.PHASE_PARSE, active?.phase)

        repository.upsertIndexRun(active!!.copy(finishedAt = 20L))
        assertNull("结束的任务不算进行中", repository.getActiveIndexRun(baseId))
        assertEquals(1, repository.listIndexRuns(baseId).size)
    }

    @Test
    fun `条目相对路径落在 knowledge 目录下`() {
        assertEquals("knowledge/base-1/item-1", repository.relativeItemPath("base-1", "item-1"))
        assertEquals(
            File(filesRoot, "knowledge/base-1/item-1"),
            repository.itemDir("base-1", "item-1"),
        )
        assertEquals(
            File(filesRoot, "knowledge/base-1/item-1/原文.txt"),
            repository.resolve(repository.relativeItemPath("base-1", "item-1") + "/原文.txt"),
        )
    }

    @Test
    fun `删目录条目会连带删掉子条目与其分块`() = runBlocking {
        val baseId = repository.createBase("库", null)
        val dirId = repository.createItem(item("dir", baseId, type = KnowledgeItemEntity.TYPE_DIRECTORY))
        val childId = repository.createItem(item("child", baseId, parentId = dirId))
        repository.insertChunks(listOf(chunk("c-child", childId, baseId, generation = 0)))

        repository.deleteItem(dirId)

        assertNull("目录应删除", repository.getItem(dirId))
        assertNull("子条目应随 parent_id 级联删除", repository.getItem(childId))
        assertEquals(0, repository.countChunks(baseId, 0))
        assertEquals(0, repository.getBase(baseId)?.itemCount)
    }

    // ---- 知识库 ↔ 角色绑定（knowledge_base_assistant） ----

    @Test
    fun `绑定后角色只能看到自己绑定的库`() = runBlocking {
        val b1 = repository.createBase("技术笔记", null)
        val b2 = repository.createBase("生活笔记", null)

        repository.bindAssistant(b1, "assistant-a")
        repository.bindAssistant(b1, "assistant-b")
        repository.bindAssistant(b2, "assistant-b")

        assertEquals(setOf(b1), repository.accessibleBaseIds("assistant-a"))
        assertEquals(setOf(b1, b2), repository.accessibleBaseIds("assistant-b"))
        assertEquals("未绑定的角色看不到任何库", emptySet<String>(), repository.accessibleBaseIds("assistant-unbound"))

        assertEquals(setOf(b1), repository.accessibleBases("assistant-a").map { it.id }.toSet())
        assertEquals(setOf(b1, b2), repository.accessibleBases("assistant-b").map { it.id }.toSet())
        assertTrue("未绑定角色的可访问库必须为空", repository.accessibleBases("assistant-unbound").isEmpty())

        assertEquals(listOf("assistant-a", "assistant-b"), repository.boundAssistantIds(b1))
        assertEquals(listOf("assistant-b"), repository.boundAssistantIds(b2))
    }

    @Test
    fun `解绑只移除对应的那一对，不影响其它绑定且幂等`() = runBlocking {
        val b1 = repository.createBase("技术笔记", null)
        repository.bindAssistant(b1, "assistant-a")
        repository.bindAssistant(b1, "assistant-b")

        repository.unbindAssistant(b1, "assistant-a")

        assertTrue(repository.accessibleBaseIds("assistant-a").isEmpty())
        assertEquals(setOf(b1), repository.accessibleBaseIds("assistant-b"))
        assertEquals(listOf("assistant-b"), repository.boundAssistantIds(b1))

        // 重复解绑 / 解绑不存在的关系都是 no-op，不抛错
        repository.unbindAssistant(b1, "assistant-a")
        repository.unbindAssistant("no-such-base", "assistant-a")
        assertEquals(listOf("assistant-b"), repository.boundAssistantIds(b1))
    }

    @Test
    fun `setBoundAssistants 整体覆盖该库的绑定并忽略空串与重复`() = runBlocking {
        val b1 = repository.createBase("技术笔记", null)
        val b2 = repository.createBase("生活笔记", null)
        repository.bindAssistant(b2, "assistant-keep")
        repository.bindAssistant(b1, "assistant-old")

        repository.setBoundAssistants(b1, listOf("assistant-a", "assistant-a", "", "assistant-b"))

        assertEquals(setOf("assistant-a", "assistant-b"), repository.boundAssistantIds(b1).toSet())
        assertTrue("被覆盖掉的角色不应再能访问该库", repository.accessibleBaseIds("assistant-old").isEmpty())
        assertEquals("不应影响其它库的绑定", setOf(b2), repository.accessibleBaseIds("assistant-keep"))

        repository.setBoundAssistants(b1, emptyList())
        assertTrue(repository.boundAssistantIds(b1).isEmpty())
        assertTrue(repository.accessibleBaseIds("assistant-a").isEmpty())
    }

    @Test
    fun `bindingsFlow 发出全部绑定关系供列表页展示`() = runBlocking {
        val b1 = repository.createBase("技术笔记", null)
        val b2 = repository.createBase("生活笔记", null)
        repository.bindAssistant(b1, "assistant-a")
        repository.bindAssistant(b2, "assistant-b")
        repository.bindAssistant(b2, "assistant-c")

        val rows = repository.bindingsFlow().first()
        assertEquals(3, rows.size)
        assertEquals(
            setOf(b1 to "assistant-a", b2 to "assistant-b", b2 to "assistant-c"),
            rows.map { it.baseId to it.assistantId }.toSet(),
        )
    }

    @Test
    fun `删库时绑定跟着 CASCADE 消失，其它库的绑定不受影响`() = runBlocking {
        val b1 = repository.createBase("技术笔记", null)
        val b2 = repository.createBase("生活笔记", null)
        repository.bindAssistant(b1, "assistant-a")
        repository.bindAssistant(b2, "assistant-a")

        repository.deleteBase(b1)

        assertEquals(setOf(b2), repository.accessibleBaseIds("assistant-a"))
        assertEquals(emptyList<String>(), repository.boundAssistantIds(b1))
    }

    @Test
    fun `pruneAssistantBindings 清理已删除角色的孤儿绑定并保留现存角色`() = runBlocking {
        val b1 = repository.createBase("技术笔记", null)
        val b2 = repository.createBase("生活笔记", null)
        repository.bindAssistant(b1, "assistant-alive")
        repository.bindAssistant(b1, "assistant-deleted")
        repository.bindAssistant(b2, "assistant-deleted")

        repository.pruneAssistantBindings(listOf("assistant-alive"))

        assertEquals(setOf(b1), repository.accessibleBaseIds("assistant-alive"))
        assertTrue("已删除角色的绑定应被清掉", repository.accessibleBaseIds("assistant-deleted").isEmpty())
        assertEquals(listOf("assistant-alive"), repository.boundAssistantIds(b1))

        // 一个角色都不剩时清空全部绑定
        repository.pruneAssistantBindings(emptyList())
        assertTrue(repository.bindingsFlow().first().isEmpty())
    }

    @Test
    fun `listItems 返回整库条目，listChunksForItem 只取指定代次`() = runBlocking {
        val baseId = repository.createBase("库", null)
        val i1 = repository.createItem(item("i1", baseId, title = "一"))
        val i2 = repository.createItem(item("i2", baseId, title = "二"))
        repository.insertChunks(
            listOf(
                chunk("c0", i1, baseId, generation = 0, ordinal = 0),
                chunk("c1", i1, baseId, generation = 1, ordinal = 0),
                chunk("c2", i1, baseId, generation = 1, ordinal = 1),
            )
        )

        assertEquals(listOf("i1", "i2"), repository.listItems(baseId).map { it.id })
        assertEquals(
            "只应返回当前代次的分块，旧代次不能混进来",
            listOf("c1", "c2"),
            repository.listChunksForItem(i1, 1).map { it.id },
        )
        assertEquals(listOf("c0"), repository.listChunksForItem(i1, 0).map { it.id })
        assertTrue(repository.listChunksForItem("no-such-item", 1).isEmpty())
        assertTrue(repository.listItems("no-such-base").isEmpty())
    }

    @Test
    fun `Room schema 里知识库表的引用动作与设计一致`() {
        val schema = readSchemaVersion(41)
        val expected = mapOf(
            "knowledge_base" to listOf("group_id:knowledge_base_group:SET NULL"),
            "knowledge_item" to listOf(
                "base_id:knowledge_base:CASCADE",
                "parent_id:knowledge_item:CASCADE",
            ),
            "knowledge_note" to listOf("item_id:knowledge_item:CASCADE"),
            "knowledge_url_snapshot" to listOf("item_id:knowledge_item:CASCADE"),
            "knowledge_chunk" to listOf("item_id:knowledge_item:CASCADE"),
            "knowledge_embedding" to listOf("chunk_id:knowledge_chunk:CASCADE"),
            "knowledge_index_run" to listOf("base_id:knowledge_base:CASCADE"),
        )

        expected.forEach { (table, foreignKeys) ->
            val sql = schema.tableSql(table)
            foreignKeys.forEach { fk ->
                val (column, parent, action) = fk.split(":")
                assertTrue(
                    "$table.$column 应声明 REFERENCES $parent ... ON DELETE $action，实际：$sql",
                    sql.contains("FOREIGN KEY(`$column`) REFERENCES `$parent`(`id`)") &&
                        sql.contains("ON DELETE $action"),
                )
            }
        }
        assertTrue(
            "knowledge_chunk 的唯一索引必须含 generation（重建时新旧代次并存），实际：" +
                schema.indexSql("knowledge_chunk"),
            schema.indexSql("knowledge_chunk").any {
                it.contains("UNIQUE") &&
                    it.contains("item_id") &&
                    it.contains("generation") &&
                    it.contains("ordinal")
            },
        )
        assertFalse(
            "knowledge_chunk 不应再有 (item_id, ordinal) 唯一索引——它会逼写入方提前删旧代次",
            schema.indexSql("knowledge_chunk").any {
                it.contains("UNIQUE") &&
                    it.contains("item_id") &&
                    it.contains("ordinal") &&
                    !it.contains("generation")
            },
        )
    }

    @Test
    fun `Room schema 里知识库表的列数与设计一致`() {
        val schema = readSchemaVersion(41)
        assertEquals(
            mapOf(
                "knowledge_base_group" to 5,
                "knowledge_base" to 20,
                "knowledge_item" to 18,
                "knowledge_note" to 3,
                "knowledge_url_snapshot" to 8,
                "knowledge_chunk" to 12,
                "knowledge_embedding" to 7,
                "knowledge_index_run" to 12,
            ),
            schema.columnCounts().filterKeys { it.startsWith("knowledge_") },
        )
    }

    private companion object {
        /**
         * 读 Room 导出的 schema（`ksp { arg("room.schemaLocation", ...) }` 生成）。
         * 单测的工作目录是模块目录，所以从 `schemas/` 直接取。
         */
        fun readSchemaVersion(version: Int): SchemaJson {
            val file = File("schemas/me.rerere.rikkahub.data.db.AppDatabase/$version.json")
            assertTrue("缺少导出的 schema：${file.absolutePath}", file.exists())
            return SchemaJson(file.readText())
        }
    }
}

/** 极简 JSON 读取：只取建表/建索引语句与列名，避免为单测引入解析依赖。 */
private class SchemaJson(private val raw: String) {
    fun tableSql(table: String): String {
        val start = raw.indexOf("\"tableName\": \"$table\"")
        assertTrue("schema 里没有表 $table", start >= 0)
        val createSql = raw.indexOf("\"createSql\":", start)
        assertTrue("表 $table 没有 createSql", createSql >= 0)
        val end = raw.indexOf('\n', createSql).takeIf { it > 0 } ?: raw.length
        return raw.substring(createSql, end)
    }

    fun indexSql(table: String): List<String> {
        val start = raw.indexOf("\"tableName\": \"$table\"")
        if (start < 0) return emptyList()
        val end = raw.indexOf("\"tableName\":", start + 1).takeIf { it > 0 } ?: raw.length
        return Regex("\"createSql\": \"([^\"]*CREATE (?:UNIQUE )?INDEX[^\"]*)\"")
            .findAll(raw.substring(start, end))
            .map { it.groupValues[1] }
            .toList()
    }

    fun columnCounts(): Map<String, Int> {
        val counts = linkedMapOf<String, Int>()
        Regex("\"tableName\": \"(knowledge_[a-z_]+)\"").findAll(raw).forEach { match ->
            val table = match.groupValues[1]
            val entityStart = match.range.first
            val entityEnd = raw.indexOf("\"tableName\":", entityStart + 1).takeIf { it > 0 } ?: raw.length
            counts[table] = Regex("\"columnName\":").findAll(raw.substring(entityStart, entityEnd)).count()
        }
        return counts
    }
}

private suspend fun <T> Flow<T>.firstValue(): T = this.first()

// ---- 假 DAO ----
//
// 全部挂在一个共享的内存存储上，并且**忠实模拟 `41.json` 里声明的引用动作**：
// group 删除 → base.group_id 置空（SET NULL）；base 删除 → item/run 级联 → chunk 级联 → embedding 级联；
// item 删除（含自引用 parent_id）→ 子条目级联 → chunk → embedding。
// 这样 Repository 的编排（含 @Transaction 默认实现 switchGeneration 的真实顺序）跑在
// 与真实 schema 相同的语义上，而不是靠每个假 DAO 各自猜。

private object FakeKnowledgeStore {
    val groups = MutableStateFlow<List<KnowledgeBaseGroupEntity>>(emptyList())
    val bases = MutableStateFlow<List<KnowledgeBaseEntity>>(emptyList())
    val items = MutableStateFlow<List<KnowledgeItemEntity>>(emptyList())
    val notes = MutableStateFlow<Map<String, KnowledgeNoteEntity>>(emptyMap())
    val snapshots = MutableStateFlow<Map<String, KnowledgeUrlSnapshotEntity>>(emptyMap())
    val chunks = MutableStateFlow<List<KnowledgeChunkEntity>>(emptyList())
    val embeddings = MutableStateFlow<List<KnowledgeEmbeddingEntity>>(emptyList())
    val runs = MutableStateFlow<List<KnowledgeIndexRunEntity>>(emptyList())
    val bindings = MutableStateFlow<List<KnowledgeBaseAssistantEntity>>(emptyList())

    fun reset() {
        groups.value = emptyList()
        bases.value = emptyList()
        items.value = emptyList()
        notes.value = emptyMap()
        snapshots.value = emptyMap()
        chunks.value = emptyList()
        embeddings.value = emptyList()
        runs.value = emptyList()
        bindings.value = emptyList()
    }

    /** `knowledge_base_group` ON DELETE SET NULL。 */
    fun deleteGroup(id: String) {
        groups.value = groups.value.filterNot { it.id == id }
        bases.value = bases.value.map { if (it.groupId == id) it.copy(groupId = null) else it }
    }

    /** `knowledge_base` ON DELETE CASCADE，并把自引用子树的级联一路做到底。 */
    fun deleteBase(id: String) {
        val itemIds = items.value.filter { it.baseId == id }.map { it.id }.toSet()
        bases.value = bases.value.filterNot { it.id == id }
        runs.value = runs.value.filterNot { it.baseId == id }
        bindings.value = bindings.value.filterNot { it.baseId == id }
        deleteItems(itemIds)
    }

    /** `knowledge_item` ON DELETE CASCADE（含 `parent_id` 自引用）。 */
    fun deleteItems(ids: Set<String>) {
        if (ids.isEmpty()) return
        var targets = ids
        while (true) {
            val children = items.value.filter { it.parentId in targets }.map { it.id }.toSet()
            val next = targets + children
            if (next.size == targets.size) break
            targets = next
        }
        items.value = items.value.filterNot { it.id in targets }
        notes.value = notes.value - targets
        snapshots.value = snapshots.value - targets
        deleteChunks { it.itemId in targets }
    }

    /** `knowledge_chunk` ON DELETE CASCADE → `knowledge_embedding`。 */
    fun deleteChunks(predicate: (KnowledgeChunkEntity) -> Boolean) {
        val removed = chunks.value.filter(predicate).map { it.id }.toSet()
        chunks.value = chunks.value.filterNot(predicate)
        embeddings.value = embeddings.value.filterNot { it.chunkId in removed }
    }
}

private class FakeKnowledgeBaseGroupDao : KnowledgeBaseGroupDao {
    private val rows get() = FakeKnowledgeStore.groups

    override fun listFlow(): Flow<List<KnowledgeBaseGroupEntity>> =
        rows.map { all -> all.sortedWith(compareBy({ it.sortOrder }, { it.createdAt })) }

    override suspend fun getById(id: String): KnowledgeBaseGroupEntity? = rows.value.find { it.id == id }

    override suspend fun maxSortOrder(): Int = rows.value.maxOfOrNull { it.sortOrder } ?: -1

    override suspend fun upsert(group: KnowledgeBaseGroupEntity) {
        rows.value = rows.value.filterNot { it.id == group.id } + group
    }

    override suspend fun updateName(id: String, name: String, updatedAt: Long) {
        rows.value = rows.value.map { if (it.id == id) it.copy(name = name, updatedAt = updatedAt) else it }
    }

    override suspend fun updateSortOrder(id: String, sortOrder: Int, updatedAt: Long) {
        rows.value = rows.value.map {
            if (it.id == id) it.copy(sortOrder = sortOrder, updatedAt = updatedAt) else it
        }
    }

    override suspend fun delete(id: String) = FakeKnowledgeStore.deleteGroup(id)
}

/**
 * `knowledge_base_assistant` 的假表，挂在 [FakeKnowledgeStore] 上。
 *
 * 忠实模拟 43.json 声明的引用动作：`base_id` 外键 `ON DELETE CASCADE`（删库时绑定消失，
 * 见 [FakeKnowledgeStore.deleteBase]）；`assistant_id` 没有外键，由 Repository 的
 * `pruneAssistantBindings` 清理。
 */
private class FakeKnowledgeBaseAssistantDao : KnowledgeBaseAssistantDao {
    private val rows get() = FakeKnowledgeStore.bindings

    override suspend fun listBaseIdsByAssistant(assistantId: String): List<String> =
        rows.value.filter { it.assistantId == assistantId }.map { it.baseId }

    override suspend fun listBasesByAssistant(assistantId: String): List<KnowledgeBaseEntity> {
        val ids = listBaseIdsByAssistant(assistantId).toSet()
        if (ids.isEmpty()) return emptyList()
        return FakeKnowledgeStore.bases.value
            .filter { it.id in ids }
            .sortedByDescending { it.updatedAt }
    }

    override suspend fun listAssistantIdsByBase(baseId: String): List<String> =
        rows.value.filter { it.baseId == baseId }.sortedBy { it.createdAt }.map { it.assistantId }

    override fun listAllFlow(): Flow<List<KnowledgeBaseAssistantEntity>> =
        rows.map { all -> all.sortedBy { it.createdAt } }

    override suspend fun listAll(): List<KnowledgeBaseAssistantEntity> =
        rows.value.sortedBy { it.createdAt }

    override suspend fun upsertAll(bindings: List<KnowledgeBaseAssistantEntity>) {
        val replaced = bindings.map { it.baseId to it.assistantId }.toSet()
        rows.value = rows.value.filterNot { (it.baseId to it.assistantId) in replaced } + bindings
    }

    override suspend fun delete(baseId: String, assistantId: String) {
        rows.value = rows.value.filterNot { it.baseId == baseId && it.assistantId == assistantId }
    }

    override suspend fun deleteByBase(baseId: String) {
        rows.value = rows.value.filterNot { it.baseId == baseId }
    }

    override suspend fun deleteNotInAssistants(assistantIds: List<String>) {
        val keep = assistantIds.toSet()
        rows.value = rows.value.filter { it.assistantId in keep }
    }

    override suspend fun clearAll() {
        rows.value = emptyList()
    }
}

private class FakeKnowledgeBaseDao : KnowledgeBaseDao {
    private val rows get() = FakeKnowledgeStore.bases

    override fun listFlow(): Flow<List<KnowledgeBaseEntity>> =
        rows.map { all -> all.sortedByDescending { it.updatedAt } }

    override fun listFlowByGroup(groupId: String): Flow<List<KnowledgeBaseEntity>> =
        listFlow().map { all -> all.filter { it.groupId == groupId } }

    override suspend fun getById(id: String): KnowledgeBaseEntity? = rows.value.find { it.id == id }

    override suspend fun upsert(base: KnowledgeBaseEntity) {
        rows.value = rows.value.filterNot { it.id == base.id } + base
    }

    override suspend fun rename(id: String, name: String, updatedAt: Long) = Unit

    override suspend fun move(id: String, groupId: String?, updatedAt: Long) = Unit

    override suspend fun updateRagSettings(
        id: String, chunkSize: Int, chunkOverlap: Int, chunkStrategy: String,
        chunkSeparator: String, topK: Int, threshold: Float, hybridSearch: Boolean, updatedAt: Long,
    ): Int = 1

    override suspend fun updateEmbeddingBinding(id: String, modelId: String, providerId: String, dimensions: Int) = Unit

    override suspend fun hasIncompatibleStagedEmbeddings(baseId: String, generation: Int, modelId: String, dimensions: Int) = false

    override suspend fun writeIndexRun(run: KnowledgeIndexRunEntity) = Unit

    override suspend fun updateStatus(id: String, status: String, updatedAt: Long) {
        rows.value = rows.value.map { if (it.id == id) it.copy(status = status, updatedAt = updatedAt) else it }
    }

    override suspend fun updateItemCount(id: String, itemCount: Int, updatedAt: Long) {
        rows.value = rows.value.map {
            if (it.id == id) it.copy(itemCount = itemCount, updatedAt = updatedAt) else it
        }
    }

    override suspend fun updateGeneration(id: String, generation: Int, updatedAt: Long) {
        rows.value = rows.value.map {
            if (it.id == id) it.copy(generation = generation, updatedAt = updatedAt) else it
        }
    }

    override suspend fun delete(id: String) = FakeKnowledgeStore.deleteBase(id)

    // switchGeneration 故意不覆盖：测试跑的就是接口里那个 @Transaction 默认实现的真实顺序。

    override suspend fun deleteStaleChunks(baseId: String, generation: Int) {
        FakeKnowledgeStore.deleteChunks { it.baseId == baseId && it.generation != generation }
    }

    override suspend fun deleteItemChunksExceptGeneration(itemId: String, generation: Int) {
        FakeKnowledgeStore.deleteChunks { it.itemId == itemId && it.generation != generation }
    }

    override suspend fun getChunkCountForItemGeneration(itemId: String, generation: Int): Int =
        FakeKnowledgeStore.chunks.value.count { it.itemId == itemId && it.generation == generation }

    override suspend fun deleteChunksForItem(itemId: String) {
        FakeKnowledgeStore.deleteChunks { it.itemId == itemId }
    }

    override suspend fun deleteItem(itemId: String) {
        FakeKnowledgeStore.deleteItems(setOf(itemId))
    }

    override suspend fun moveItemChunksToGeneration(itemId: String, generation: Int, activeGeneration: Int) {
        FakeKnowledgeStore.chunks.value = FakeKnowledgeStore.chunks.value.map {
            if (it.itemId == itemId && it.generation == generation) it.copy(generation = activeGeneration) else it
        }
    }

    override suspend fun markItemIndexed(itemId: String, activeGeneration: Int, updatedAt: Long) {
        FakeKnowledgeStore.items.value = FakeKnowledgeStore.items.value.map {
            if (it.id == itemId) it.copy(status = KnowledgeItemEntity.STATUS_COMPLETED, indexedGeneration = activeGeneration, updatedAt = updatedAt) else it
        }
    }
}

private class FakeKnowledgeItemDao : KnowledgeItemDao {
    private val rows get() = FakeKnowledgeStore.items

    override fun listRootFlow(baseId: String): Flow<List<KnowledgeItemEntity>> =
        listByBaseFlow(baseId).map { all -> all.filter { it.parentId == null } }

    override fun listChildFlow(baseId: String, parentId: String): Flow<List<KnowledgeItemEntity>> =
        listByBaseFlow(baseId).map { all -> all.filter { it.parentId == parentId } }

    override fun listByBaseFlow(baseId: String): Flow<List<KnowledgeItemEntity>> =
        rows.map { all ->
            all.filter { it.baseId == baseId }.sortedWith(compareBy({ it.sortOrder }, { it.createdAt }))
        }

    override suspend fun listByBase(baseId: String): List<KnowledgeItemEntity> =
        rows.value.filter { it.baseId == baseId }.sortedWith(compareBy({ it.sortOrder }, { it.createdAt }))

    override suspend fun getById(id: String): KnowledgeItemEntity? = rows.value.find { it.id == id }

    override suspend fun listByStatus(baseId: String, statuses: List<String>): List<KnowledgeItemEntity> =
        rows.value.filter { it.baseId == baseId && it.status in statuses }

    override suspend fun findByContentHash(baseId: String, contentHash: String): KnowledgeItemEntity? =
        rows.value.find { it.baseId == baseId && it.contentHash == contentHash }

    override suspend fun countByBase(baseId: String): Int = rows.value.count { it.baseId == baseId }

    override suspend fun upsert(item: KnowledgeItemEntity) = upsertAll(listOf(item))

    override suspend fun upsertNoteEntity(note: KnowledgeNoteEntity) {
        FakeKnowledgeStore.notes.value = FakeKnowledgeStore.notes.value + (note.itemId to note)
    }

    override suspend fun upsertAll(items: List<KnowledgeItemEntity>) {
        val replaced = items.map { it.id }.toSet()
        rows.value = rows.value.filterNot { it.id in replaced } + items
    }

    override suspend fun updateStatus(id: String, status: String, updatedAt: Long) {
        rows.value = rows.value.map { if (it.id == id) it.copy(status = status, updatedAt = updatedAt) else it }
    }

    override suspend fun updateProgress(
        id: String,
        status: String,
        chunkCount: Int,
        indexedGeneration: Int,
        errorCode: String?,
        errorMessage: String?,
        updatedAt: Long,
    ) {
        rows.value = rows.value.map {
            if (it.id == id) {
                it.copy(
                    status = status,
                    chunkCount = chunkCount,
                    indexedGeneration = indexedGeneration,
                    errorCode = errorCode,
                    errorMessage = errorMessage,
                    updatedAt = updatedAt,
                )
            } else {
                it
            }
        }
    }

    override suspend fun delete(id: String) = FakeKnowledgeStore.deleteItems(setOf(id))

    override suspend fun deleteBoundItem(itemId: String, baseId: String, assistantId: String, directoryType: String): Int =
        error("Unexpected role-scoped delete in this test")

    override suspend fun deleteAll(ids: List<String>) = FakeKnowledgeStore.deleteItems(ids.toSet())

    override suspend fun deleteChildren(baseId: String, parentId: String) {
        val children = rows.value
            .filter { it.baseId == baseId && it.parentId == parentId }
            .map { it.id }
            .toSet()
        FakeKnowledgeStore.deleteItems(children)
    }

    override suspend fun listByIndexedGeneration(baseId: String, generation: Int): List<KnowledgeItemEntity> =
        rows.value.filter { it.baseId == baseId && it.indexedGeneration == generation }
}

private class FakeKnowledgeNoteDao : KnowledgeNoteDao {
    private val rows get() = FakeKnowledgeStore.notes

    override suspend fun upsert(note: KnowledgeNoteEntity) {
        rows.value = rows.value + (note.itemId to note)
    }

    override suspend fun getByItemId(itemId: String): KnowledgeNoteEntity? = rows.value[itemId]

    override suspend fun delete(itemId: String) {
        rows.value = rows.value - itemId
    }
}

private class FakeKnowledgeUrlSnapshotDao : KnowledgeUrlSnapshotDao {
    private val rows get() = FakeKnowledgeStore.snapshots

    override suspend fun upsert(snapshot: KnowledgeUrlSnapshotEntity) {
        rows.value = rows.value + (snapshot.itemId to snapshot)
    }

    override suspend fun getByItemId(itemId: String): KnowledgeUrlSnapshotEntity? = rows.value[itemId]

    override suspend fun delete(itemId: String) {
        rows.value = rows.value - itemId
    }
}

private class FakeKnowledgeChunkDao : KnowledgeChunkDao {
    private val chunks get() = FakeKnowledgeStore.chunks

    override suspend fun insertAll(chunks: List<KnowledgeChunkEntity>) {
        FakeKnowledgeStore.chunks.value = FakeKnowledgeStore.chunks.value + chunks
    }

    override suspend fun listByBaseGeneration(baseId: String, generation: Int): List<KnowledgeChunkEntity> =
        chunks.value
            .filter { it.baseId == baseId && it.generation == generation }
            .sortedWith(compareBy({ it.itemId }, { it.ordinal }))

    override suspend fun listByItem(itemId: String): List<KnowledgeChunkEntity> =
        chunks.value.filter { it.itemId == itemId }.sortedBy { it.ordinal }

    override suspend fun listByItemAndGeneration(itemId: String, generation: Int): List<KnowledgeChunkEntity> =
        chunks.value.filter { it.itemId == itemId && it.generation == generation }.sortedBy { it.ordinal }

    override suspend fun countByBase(baseId: String, generation: Int): Int =
        chunks.value.count { it.baseId == baseId && it.generation == generation }

    override suspend fun deleteByItemAndGeneration(itemId: String, generation: Int) =
        FakeKnowledgeStore.deleteChunks { it.itemId == itemId && it.generation == generation }

    override suspend fun deleteByBaseGeneration(baseId: String, generation: Int) =
        FakeKnowledgeStore.deleteChunks { it.baseId == baseId && it.generation == generation }

    override suspend fun deleteByBaseExceptGeneration(baseId: String, generation: Int) =
        FakeKnowledgeStore.deleteChunks { it.baseId == baseId && it.generation != generation }

    override suspend fun deleteByBase(baseId: String) =
        FakeKnowledgeStore.deleteChunks { it.baseId == baseId }
}

private class FakeKnowledgeEmbeddingDao : KnowledgeEmbeddingDao {
    private val embeddings get() = FakeKnowledgeStore.embeddings

    override suspend fun insertAll(embeddings: List<KnowledgeEmbeddingEntity>) {
        FakeKnowledgeStore.embeddings.value = FakeKnowledgeStore.embeddings.value + embeddings
    }

    override suspend fun listByBase(
        baseId: String,
        generation: Int,
        modelId: String,
    ): List<KnowledgeEmbeddingRow> {
        val chunks = FakeKnowledgeStore.chunks.value
            .filter { it.baseId == baseId && it.generation == generation }
            .associateBy { it.id }
        return embeddings.value
            .filter { it.modelId == modelId && it.chunkId in chunks }
            .mapNotNull { embedding ->
                val chunk = chunks[embedding.chunkId] ?: return@mapNotNull null
                KnowledgeEmbeddingRow(
                    embedding = embedding,
                    text = chunk.text,
                    itemId = chunk.itemId,
                    baseId = chunk.baseId,
                    ordinal = chunk.ordinal,
                    heading = chunk.heading,
                )
            }
    }

    override suspend fun countByBase(baseId: String, generation: Int): Int {
        val alive = FakeKnowledgeStore.chunks.value
            .filter { it.baseId == baseId && it.generation == generation }
            .map { it.id }
            .toSet()
        return embeddings.value.count { it.chunkId in alive }
    }

    override suspend fun deleteByChunkIds(chunkIds: List<String>) {
        val targets = chunkIds.toSet()
        FakeKnowledgeStore.embeddings.value =
            FakeKnowledgeStore.embeddings.value.filterNot { it.chunkId in targets }
    }

    override suspend fun deleteByBaseGeneration(baseId: String, generation: Int) {
        val targets = FakeKnowledgeStore.chunks.value
            .filter { it.baseId == baseId && it.generation == generation }
            .map { it.id }
            .toSet()
        FakeKnowledgeStore.embeddings.value =
            FakeKnowledgeStore.embeddings.value.filterNot { it.chunkId in targets }
    }
}

private class FakeKnowledgeIndexRunDao : KnowledgeIndexRunDao {
    private val rows get() = FakeKnowledgeStore.runs

    override suspend fun upsert(run: KnowledgeIndexRunEntity) {
        rows.value = rows.value.filterNot { it.id == run.id } + run
    }

    override suspend fun getActiveByBase(baseId: String): KnowledgeIndexRunEntity? =
        rows.value
            .filter { it.baseId == baseId && it.finishedAt == null }
            .maxByOrNull { it.startedAt }

    override suspend fun listByBase(baseId: String): List<KnowledgeIndexRunEntity> =
        rows.value.filter { it.baseId == baseId }.sortedByDescending { it.startedAt }

    override suspend fun deleteByBase(baseId: String) {
        rows.value = rows.value.filterNot { it.baseId == baseId }
    }
}
