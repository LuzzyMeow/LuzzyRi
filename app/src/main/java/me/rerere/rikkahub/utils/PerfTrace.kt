package me.rerere.rikkahub.utils

import java.util.ArrayDeque

/**
 * Bounded, content-free timing events for request preparation and foreground embedding work.
 *
 * Consumers may observe the events and forward them to Perfetto or a debug logger. The built-in
 * buffer stays small so collecting measurements does not retain prompts or vectors.
 */
data class PerfTraceEvent(
    val name: String,
    val durationNanos: Long,
    val counters: Map<String, Long> = emptyMap(),
    val labels: Map<String, String> = emptyMap(),
    val outcome: String = "success",
    val timestampNanos: Long = System.nanoTime(),
)

object PerfTrace {
    private const val MAX_EVENTS = 256
    private val events = ArrayDeque<PerfTraceEvent>(MAX_EVENTS)

    @Volatile
    var observer: ((PerfTraceEvent) -> Unit)? = null

    fun nowNanos(): Long = System.nanoTime()

    fun record(
        name: String,
        startedAtNanos: Long,
        counters: Map<String, Long> = emptyMap(),
        labels: Map<String, String> = emptyMap(),
        outcome: String = "success",
    ) {
        val event = PerfTraceEvent(
            name = name,
            durationNanos = (System.nanoTime() - startedAtNanos).coerceAtLeast(0L),
            counters = counters,
            labels = labels,
            outcome = outcome,
            timestampNanos = System.nanoTime(),
        )
        synchronized(events) {
            if (events.size == MAX_EVENTS) events.removeFirst()
            events.addLast(event)
        }
        runCatching { observer?.invoke(event) }
    }

    fun recordEvent(
        name: String,
        startedAtNanos: Long,
        counters: Map<String, Long> = emptyMap(),
        labels: Map<String, String> = emptyMap(),
        outcome: String = "success",
    ) {
        record(name, startedAtNanos, counters, labels, outcome)
    }

    fun snapshot(): List<PerfTraceEvent> = synchronized(events) { events.toList() }

    fun clear() {
        synchronized(events) { events.clear() }
    }
}
