package me.rerere.rikkahub.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PerfTraceTest {
    @Test
    fun events_are_bounded_and_keep_only_explicit_content_free_metrics() {
        PerfTrace.clear()
        repeat(300) { index ->
            PerfTrace.record(
                name = "embedding.score",
                startedAtNanos = PerfTrace.nowNanos(),
                counters = mapOf("candidate_count" to index.toLong()),
                labels = mapOf("model_id" to "model"),
            )
        }

        val events = PerfTrace.snapshot()
        assertEquals(256, events.size)
        assertEquals(299L, events.last().counters["candidate_count"])
        assertTrue(events.all { it.name == "embedding.score" })
        PerfTrace.clear()
    }
}
