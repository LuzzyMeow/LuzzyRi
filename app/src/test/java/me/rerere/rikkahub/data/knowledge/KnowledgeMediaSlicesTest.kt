package me.rerere.rikkahub.data.knowledge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KnowledgeMediaSlicesTest {
    @Test
    fun `image tiles overlap and reach the final row and column`() {
        val plan = planKnowledgeImageTiles(3450, 2500)
        assertEquals(1, plan.sampleSize)
        assertEquals(6, plan.tiles.size)
        assertTrue(plan.tiles[0].right > plan.tiles[1].left)
        assertTrue(plan.tiles[0].bottom > plan.tiles[3].top)
        assertEquals(3450, plan.tiles.last().right)
        assertEquals(2500, plan.tiles.last().bottom)
    }

    @Test
    fun `very large image uses bounded decoding while retaining all edges`() {
        val plan = planKnowledgeImageTiles(50000, 42000)
        assertTrue(plan.sampleSize > 1)
        assertTrue(plan.tiles.size in 2..64)
        assertEquals(50000, plan.tiles.last().right)
        assertEquals(42000, plan.tiles.last().bottom)
        assertTrue(plan.tiles.all { it.right - it.left <= 1600 * plan.sampleSize })
    }
}
