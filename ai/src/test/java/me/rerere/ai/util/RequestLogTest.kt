package me.rerere.ai.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class RequestLogTest {
    @Test
    fun debug_reuses_serialized_body_and_production_does_not_evaluate_logger_body() {
        val encodes = AtomicInteger()
        val serializedBody = "{\"messages\":[{\"content\":\"same text\"}]}"

        val debugBody = requestLogBody(debug = true) {
            encodes.incrementAndGet()
            serializedBody
        }
        assertEquals(serializedBody, debugBody)
        assertEquals(1, encodes.get())
        assertEquals(serializedBody, requestLogContent(serializedBody))

        val productionBody = requestLogBody(debug = false) {
            encodes.incrementAndGet()
            serializedBody
        }
        assertNull(productionBody)
        assertEquals(1, encodes.get())
    }
}
