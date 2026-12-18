package me.rerere.rikkahub.data.ai

import kotlinx.datetime.LocalDateTime
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.ai.transformers.applyTimeReminder
import me.rerere.rikkahub.data.ai.transformers.resolvePlaceholderDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import kotlin.uuid.Uuid

class KvCachePrefixTest {
    private fun at(hour: Int, minute: Int = 0) = LocalDateTime(2026, 12, 18, hour, minute)

    private fun List<UIMessage>.providerVisiblePrefix() = map { it.role to it.toText() }

    @Test
    fun `time reminders append with new turns without rewriting earlier messages`() {
        val base = listOf(
            UIMessage.system("system").copy(createdAt = at(9)),
            UIMessage.user("first").copy(createdAt = at(9)),
            UIMessage.assistant("reply").copy(createdAt = at(9, 1)),
        )
        val extended = base + UIMessage.user("second").copy(createdAt = at(10, 11))

        val small = applyTimeReminder(base, intervalMinutes = 60)
        val large = applyTimeReminder(extended, intervalMinutes = 60)

        assertEquals(small.providerVisiblePrefix(), large.take(small.size).providerVisiblePrefix())
        assertEquals(4, small.size)
        assertEquals(6, large.size)
        assertTrue(large[large.lastIndex - 1].toText().contains("1 h since last message"))
    }

    @Test
    fun `continuation hint stays attached to the same checkpoint when history grows`() {
        val checkpoint = UIMessage.user("summary").copy(isContextCheckpoint = true)
        val base = listOf(
            UIMessage.user("q1"),
            checkpoint,
            UIMessage.assistant("a1"),
        )
        val extended = base + listOf(
            UIMessage.user("q2"),
            UIMessage.assistant("a2"),
        )

        val small = base.withContinuationHint()
        val large = extended.withContinuationHint()

        assertEquals(small, large.take(small.size))
    }

    @Test
    fun `message date placeholder uses message time so history does not change across days`() {
        val oldDate = LocalDate.of(2024, 1, 2)

        assertEquals(oldDate, resolvePlaceholderDate(oldDate))
        val today = resolvePlaceholderDate(null)
        assertTrue(today in LocalDate.now().minusDays(1)..LocalDate.now().plusDays(1))
    }

    @Test
    fun `cache session id binds conversation assistant and model without changing per turn`() {
        val conversation = Uuid.random()
        val assistant = Uuid.random()
        val model = Uuid.random()

        val first = cacheSessionId(conversation, assistant, model)
        assertTrue("prompt_cache_key must fit provider limits", first.length <= 64)
        assertEquals(first, cacheSessionId(conversation, assistant, model))
        assertNotEquals(first, cacheSessionId(conversation, Uuid.random(), model))
        assertNotEquals(first, cacheSessionId(conversation, assistant, Uuid.random()))
        assertNotEquals(first, cacheSessionId(Uuid.random(), assistant, model))
    }
}
