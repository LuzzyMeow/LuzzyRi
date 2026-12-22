package me.rerere.rikkahub.utils

import okhttp3.Call
import okhttp3.EventListener
import java.io.IOException

/** Records request and response phase timing without retaining request metadata. */
internal class NetworkPerfEventListener private constructor() : EventListener() {
    private var callStartedAt = 0L
    private var requestBodyStartedAt = 0L
    private var requestBodyEndedAt = 0L
    private var responseHeadersStartedAt = 0L

    override fun callStart(call: Call) {
        callStartedAt = PerfTrace.nowNanos()
    }

    override fun requestBodyStart(call: Call) {
        requestBodyStartedAt = PerfTrace.nowNanos()
        PerfTrace.record(
            name = "network.request_body_start",
            startedAtNanos = callStartedAt,
        )
    }

    override fun requestBodyEnd(call: Call, byteCount: Long) {
        requestBodyEndedAt = PerfTrace.nowNanos()
        PerfTrace.record(
            name = "network.request_body_end",
            startedAtNanos = requestBodyStartedAt,
            counters = mapOf("body_bytes" to byteCount),
        )
    }

    override fun responseHeadersStart(call: Call) {
        responseHeadersStartedAt = PerfTrace.nowNanos()
        val startedAt = requestBodyEndedAt.takeIf { it != 0L } ?: callStartedAt
        PerfTrace.record(
            name = "network.response_headers_start",
            startedAtNanos = startedAt,
        )
    }

    override fun responseHeadersEnd(call: Call, response: okhttp3.Response) {
        PerfTrace.record(
            name = "network.response_headers_end",
            startedAtNanos = responseHeadersStartedAt,
        )
    }

    override fun callFailed(call: Call, ioe: IOException) {
        PerfTrace.record(
            name = "network.call_failed",
            startedAtNanos = callStartedAt,
            outcome = "failed",
        )
    }

    companion object Factory : EventListener.Factory {
        override fun create(call: Call): EventListener = NetworkPerfEventListener()
    }
}
