package me.rerere.rikkahub.utils

import okhttp3.Call
import okhttp3.Callback
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okio.Timeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import kotlin.reflect.KClass

class NetworkPerfEventListenerTest {
    @Test
    fun request_events_keep_only_phase_metrics_and_no_request_metadata() {
        PerfTrace.clear()
        val call = TestCall()
        val listener = NetworkPerfEventListener.create(call)

        listener.callStart(call)
        listener.requestBodyStart(call)
        listener.requestBodyEnd(call, 128)
        listener.responseHeadersStart(call)
        listener.responseHeadersEnd(
            call,
            Response.Builder()
                .request(call.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .build(),
        )
        listener.callFailed(call, IOException("Authorization: secret-token"))

        val events = PerfTrace.snapshot()
        assertEquals(5, events.size)
        assertEquals(128L, events.first { it.name == "network.request_body_end" }.counters["body_bytes"])
        assertTrue(events.any { it.name == "network.response_headers_end" })
        assertTrue(events.any { it.name == "network.call_failed" && it.outcome == "failed" })
        assertFalse(events.toString().contains("private-query-value"))
        assertFalse(events.toString().contains("secret-token"))
        PerfTrace.clear()
    }

    private class TestCall : Call {
        private val request = Request.Builder()
            .url("https://example.test/path?token=private-query-value")
            .header("Authorization", "secret-token")
            .build()

        override fun request(): Request = request

        override fun execute(): Response = error("Not used by this test")

        override fun enqueue(responseCallback: Callback) = Unit

        override fun cancel() = Unit

        override fun isExecuted(): Boolean = false

        override fun isCanceled(): Boolean = false

        override fun timeout(): Timeout = Timeout.NONE

        override fun clone(): Call = TestCall()

        override fun addEventListener(eventListener: okhttp3.EventListener) = Unit

        override fun <T : Any> tag(type: KClass<T>): T? = null

        override fun <T> tag(type: Class<out T>): T? = null

        override fun <T : Any> tag(type: KClass<T>, computeIfAbsent: () -> T): T = computeIfAbsent()

        override fun <T : Any> tag(type: Class<T>, computeIfAbsent: () -> T): T = computeIfAbsent()
    }
}
