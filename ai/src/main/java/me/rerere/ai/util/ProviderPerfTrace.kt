package me.rerere.ai.util

import java.util.ArrayDeque

/** Content-free, opt-in timing events for provider request preparation and media encoding. */
data class ProviderPerfEvent(
    val name: String,
    val durationNanos: Long,
    val counters: Map<String, Long> = emptyMap(),
    val labels: Map<String, String> = emptyMap(),
    val outcome: String = "success",
    val timestampNanos: Long = System.nanoTime(),
)

object ProviderPerfTrace {
    private const val MAX_EVENTS = 256
    private val events = ArrayDeque<ProviderPerfEvent>(MAX_EVENTS)

    @Volatile
    private var enabled = false

    @Volatile
    var observer: ((ProviderPerfEvent) -> Unit)? = null

    val isEnabled: Boolean
        get() = enabled || observer != null

    fun setEnabled(value: Boolean) {
        enabled = value
    }

    fun nowNanos(): Long = System.nanoTime()

    fun record(
        name: String,
        startedAtNanos: Long,
        counters: Map<String, Long> = emptyMap(),
        labels: Map<String, String> = emptyMap(),
        outcome: String = "success",
    ) {
        if (!isEnabled) return
        val event = ProviderPerfEvent(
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

    fun recordRequestEncoding(
        startedAtNanos: Long,
        body: String,
        provider: String,
        model: String,
    ) {
        if (!isEnabled) return
        record(
            name = "provider.request.encode",
            startedAtNanos = startedAtNanos,
            counters = mapOf("body_utf8_bytes" to utf8ByteCount(body)),
            labels = mapOf("provider" to safeLabel(provider), "model" to safeLabel(model)),
        )
    }

    fun snapshot(): List<ProviderPerfEvent> = synchronized(events) { events.toList() }

    fun clear() {
        synchronized(events) { events.clear() }
    }

    internal fun utf8ByteCount(value: String): Long {
        var byteCount = 0L
        var index = 0
        while (index < value.length) {
            val character = value[index]
            when {
                character.code <= 0x7f -> {
                    byteCount += 1
                    index++
                }
                character.code <= 0x7ff -> {
                    byteCount += 2
                    index++
                }
                character.isHighSurrogate() && index + 1 < value.length && value[index + 1].isLowSurrogate() -> {
                    byteCount += 4
                    index += 2
                }
                character.isHighSurrogate() || character.isLowSurrogate() -> {
                    byteCount += 1
                    index++
                }
                else -> {
                    byteCount += 3
                    index++
                }
            }
        }
        return byteCount
    }

    internal fun safeLabel(value: String): String =
        value.take(64).filter { it.isLetterOrDigit() || it in "._:-" }
}
