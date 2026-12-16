package me.rerere.rikkahub.data.knowledge

import me.rerere.rikkahub.data.db.entity.KnowledgeItemEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [KnowledgeIndexPlanner] 的纯函数行为，对齐 `docs/knowledge-base-design.md` §8.3 / §9：
 * 跳过目录与 `deleting`、单次最多 50 条、同代次已完成的条目跳过。
 */
class KnowledgeIndexPlannerTest {

    private fun item(
        id: String,
        type: String = KnowledgeItemEntity.TYPE_NOTE,
        status: String = KnowledgeItemEntity.STATUS_IDLE,
        indexedGeneration: Int = 0,
    ) = KnowledgeItemEntity(
        id = id,
        baseId = "base-1",
        type = type,
        title = id,
        status = status,
        indexedGeneration = indexedGeneration,
        createdAt = 1L,
        updatedAt = 1L,
    )

    @Test
    fun `directory items are never candidates`() {
        assertFalse(KnowledgeIndexPlanner.isCandidate(item("d", type = KnowledgeItemEntity.TYPE_DIRECTORY)))
        assertTrue(KnowledgeIndexPlanner.isCandidate(item("f", type = KnowledgeItemEntity.TYPE_FILE)))
        assertTrue(KnowledgeIndexPlanner.isCandidate(item("n", type = KnowledgeItemEntity.TYPE_NOTE)))
        assertTrue(KnowledgeIndexPlanner.isCandidate(item("u", type = KnowledgeItemEntity.TYPE_URL)))
    }

    @Test
    fun `deleting items are never candidates`() {
        assertFalse(KnowledgeIndexPlanner.isCandidate(item("x", status = KnowledgeItemEntity.STATUS_DELETING)))
    }

    @Test
    fun `plan skips directories and deleting items`() {
        val plan = KnowledgeIndexPlanner.plan(
            listOf(
                item("dir", type = KnowledgeItemEntity.TYPE_DIRECTORY),
                item("gone", status = KnowledgeItemEntity.STATUS_DELETING),
                item("keep"),
            )
        )

        assertEquals(listOf("keep"), plan.items.map { it.id })
        assertEquals(1, plan.remainingCandidates)
        assertFalse(plan.hasMore)
    }

    @Test
    fun `plan caps at fifty items by default and flags more work`() {
        val candidates = List(120) { item("item-$it") }

        val plan = KnowledgeIndexPlanner.plan(candidates)

        assertEquals(KnowledgeIndexPlanner.MAX_ITEMS_PER_RUN, plan.items.size)
        assertEquals(50, plan.items.size)
        assertTrue(plan.hasMore)
        assertEquals(120, plan.remainingCandidates)
        assertEquals("item-0", plan.items.first().id)
        assertEquals("item-49", plan.items.last().id)
    }

    @Test
    fun `plan with exactly the cap has no more work`() {
        val plan = KnowledgeIndexPlanner.plan(List(50) { item("item-$it") })

        assertEquals(50, plan.items.size)
        assertFalse(plan.hasMore)
    }

    @Test
    fun `plan skips items already completed in the target generation`() {
        val plan = KnowledgeIndexPlanner.plan(
            candidates = listOf(
                item("done", status = KnowledgeItemEntity.STATUS_COMPLETED, indexedGeneration = 4),
                item("old", status = KnowledgeItemEntity.STATUS_COMPLETED, indexedGeneration = 3),
                item("fresh"),
            ),
            targetGeneration = 4,
        )

        assertEquals(listOf("old", "fresh"), plan.items.map { it.id })
    }

    @Test
    fun `null target generation disables the completed filter`() {
        val plan = KnowledgeIndexPlanner.plan(
            candidates = listOf(
                item("done", status = KnowledgeItemEntity.STATUS_COMPLETED, indexedGeneration = 4),
            ),
            targetGeneration = null,
        )

        assertEquals(listOf("done"), plan.items.map { it.id })
    }

    @Test
    fun `empty candidate list yields an empty plan`() {
        val plan = KnowledgeIndexPlanner.plan(emptyList())

        assertTrue(plan.isEmpty)
        assertFalse(plan.hasMore)
        assertEquals(0, plan.remainingCandidates)
    }

    @Test
    fun `custom max items is honoured`() {
        val plan = KnowledgeIndexPlanner.plan(List(10) { item("item-$it") }, maxItems = 3)

        assertEquals(3, plan.items.size)
        assertTrue(plan.hasMore)
        assertEquals(10, plan.remainingCandidates)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `non positive max items is rejected`() {
        KnowledgeIndexPlanner.plan(List(1) { item("item-$it") }, maxItems = 0)
    }

    /**
     * P1-B 的回归：`abort()` 不推进 `base.generation`，下一轮算出的目标代次与上一轮**同号**。
     * 所以「本轮已完成」的条目只要还被标成 `completed + indexedGeneration = 目标代次`，planner 就会
     * 永久跳过它——而它的 chunk 已在 abort 里删掉了。修复要求 `discardGeneration` 把这类条目
     * 退回 `idle / indexedGeneration = 0`；这里锁住 planner 那一侧的前提：回滚后的条目必定重新入选，
     * 未回滚的必定被跳过。
     */
    @Test
    fun `rollback is the only thing that makes an aborted generation item planned again`() {
        val targetGeneration = 4
        val notRolledBack = item(
            "not-rolled-back",
            status = KnowledgeItemEntity.STATUS_COMPLETED,
            indexedGeneration = targetGeneration,
        )
        val rolledBack = item("rolled-back", status = KnowledgeItemEntity.STATUS_IDLE, indexedGeneration = 0)

        val plan = KnowledgeIndexPlanner.plan(
            candidates = listOf(notRolledBack, rolledBack),
            targetGeneration = targetGeneration,
        )

        assertEquals(listOf("rolled-back"), plan.items.map { it.id })
    }

    /** 旧代次里已完成的条目（indexedGeneration 更小）本来就会重做，不能被「同代次过滤」放过。 */
    @Test
    fun `items completed in an older generation are replanned`() {
        val plan = KnowledgeIndexPlanner.plan(
            candidates = listOf(
                item("old", status = KnowledgeItemEntity.STATUS_COMPLETED, indexedGeneration = 3),
            ),
            targetGeneration = 4,
        )

        assertEquals(listOf("old"), plan.items.map { it.id })
    }
}
