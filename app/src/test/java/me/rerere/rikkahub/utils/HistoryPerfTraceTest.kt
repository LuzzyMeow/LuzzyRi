package me.rerere.rikkahub.utils

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryPerfTraceTest {
    private val events = mutableListOf<HistoryPerfEvent>()

    @After
    fun tearDown() {
        HistoryPerfTrace.clearSink()
    }

    @Test
    fun `disabled trace runs block without reporting`() {
        HistoryPerfTrace.clearSink()
        val result = timedHistoryPerf(name = "noop", fields = { error("fields must not be evaluated") }) {
            42
        }
        assertEquals(42, result)
        assertTrue(events.isEmpty())
    }

    @Test
    fun `installed sink receives nested timings and numeric fields only`() {
        HistoryPerfTrace.setSink { events += it }
        var inner = 0L
        val result = timedHistoryPerf(
            name = "outer",
            fields = { mapOf("nodes" to 2L, "inner" to inner) },
        ) {
            val child = timedHistoryPerf(name = "inner", fields = { mapOf("rows" to 3L) }) {
                inner = 3L
                7
            }
            child + 1
        }

        assertEquals(8, result)
        assertEquals(listOf("inner", "outer"), events.map { it.name })
        assertEquals(mapOf("rows" to 3L), events[0].fields)
        assertEquals(mapOf("nodes" to 2L, "inner" to 3L), events[1].fields)
        assertTrue(events.all { it.durationNanos >= 0 })
        assertTrue(events.all { event -> event.fields.keys.all { key -> key.matches(Regex("[a-z_]+")) } })
    }

    @Test
    fun `exception still records timing and propagates`() {
        HistoryPerfTrace.setSink { events += it }
        var caught: IllegalStateException? = null
        try {
            timedHistoryPerf(name = "failing", fields = { mapOf("pages" to 1L) }) {
                throw IllegalStateException("boom")
            }
        } catch (e: IllegalStateException) {
            caught = e
        }
        assertEquals("boom", requireNotNull(caught).message)
        assertEquals(1, events.size)
        assertEquals("failing", events.single().name)
        assertEquals(mapOf("pages" to 1L), events.single().fields)
    }
}
