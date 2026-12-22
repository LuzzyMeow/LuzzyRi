package me.rerere.ai.util

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class ProviderPerfTraceTest {
    @After
    fun resetTrace() {
        ProviderPerfTrace.observer = null
        ProviderPerfTrace.setEnabled(false)
        ProviderPerfTrace.clear()
    }

    @Test
    fun disabled_trace_does_not_collect_events() {
        ProviderPerfTrace.clear()
        ProviderPerfTrace.record("provider.request.encode", ProviderPerfTrace.nowNanos())

        assertFalse(ProviderPerfTrace.isEnabled)
        assertTrue(ProviderPerfTrace.snapshot().isEmpty())
    }

    @Test
    fun events_are_bounded_and_request_size_is_utf8_bytes() {
        ProviderPerfTrace.setEnabled(true)
        repeat(300) { index ->
            ProviderPerfTrace.record(
                name = "provider.request.encode",
                startedAtNanos = ProviderPerfTrace.nowNanos(),
                counters = mapOf("index" to index.toLong()),
            )
        }
        val boundedEvents = ProviderPerfTrace.snapshot()
        assertEquals(256, boundedEvents.size)
        assertEquals(299L, boundedEvents.last().counters["index"])
        ProviderPerfTrace.clear()
        ProviderPerfTrace.recordRequestEncoding(
            startedAtNanos = ProviderPerfTrace.nowNanos(),
            body = "{\"text\":\"a中😀\"}",
            provider = "openai-chat",
            model = "safe-model",
        )
        val encoded = ProviderPerfTrace.snapshot().single()

        assertEquals("openai-chat", encoded.labels["provider"])
        assertEquals(19L, encoded.counters["body_utf8_bytes"])
    }

    @Test
    fun concurrent_recording_keeps_a_bounded_consistent_snapshot() {
        ProviderPerfTrace.setEnabled(true)
        val pool = Executors.newFixedThreadPool(8)
        val latch = CountDownLatch(8)
        val emitted = AtomicInteger()
        repeat(8) { worker ->
            pool.execute {
                repeat(100) { index ->
                    ProviderPerfTrace.record(
                        name = "provider.test",
                        startedAtNanos = ProviderPerfTrace.nowNanos(),
                        counters = mapOf("value" to (worker * 100 + index).toLong()),
                    )
                    emitted.incrementAndGet()
                }
                latch.countDown()
            }
        }

        assertTrue(latch.await(10, TimeUnit.SECONDS))
        pool.shutdownNow()
        val snapshot = ProviderPerfTrace.snapshot()
        assertEquals(800, emitted.get())
        assertEquals(256, snapshot.size)
        assertTrue(snapshot.all { it.name == "provider.test" && it.counters["value"] != null })
    }
}
