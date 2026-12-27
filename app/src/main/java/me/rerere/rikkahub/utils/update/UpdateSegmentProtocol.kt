package me.rerere.rikkahub.utils.update

import kotlinx.serialization.Serializable
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.ceil

/**
 * Current offset for one byte range of the APK. A segment is closed when pos > end.
 * The serialized form is persisted so a process restart can resume all segments.
 */
@Serializable
data class UpdateSegmentState(
    val index: Int,
    val start: Long,
    val endInclusive: Long,
    val position: Long = start,
) {
    val complete: Boolean get() = position > endInclusive
    val remaining: Long get() = if (complete) 0L else (endInclusive - position + 1).coerceAtLeast(0L)
    val downloaded: Long get() = (position - start).coerceIn(0L, endInclusive - start + 1)
}

object UpdateSegmentPlan {
    const val DEFAULT_SEGMENT_COUNT = 4
    private const val MIN_SEGMENT_BYTES = 1L * 1024L * 1024L
    private const val MAX_SEGMENT_COUNT = 8

    /**
     * Splits [totalBytes] into aligned byte ranges. Small files use one connection so mirrors that
     * do not support range requests still work. Returns null when total size is unknown.
     */
    fun plan(totalBytes: Long, preferredSegments: Int = DEFAULT_SEGMENT_COUNT): List<UpdateSegmentState>? {
        if (totalBytes <= 0L) return null
        if (totalBytes < MIN_SEGMENT_BYTES) {
            return listOf(UpdateSegmentState(index = 0, start = 0L, endInclusive = totalBytes - 1L))
        }
        val wanted = preferredSegments.coerceIn(1, MAX_SEGMENT_COUNT)
        val bySize = (totalBytes / MIN_SEGMENT_BYTES).coerceAtLeast(1L).toInt()
        val count = minOf(wanted, bySize)
        val base = totalBytes / count
        val remainder = totalBytes % count
        var cursor = 0L
        return buildList {
            repeat(count) { index ->
                val length = base + if (index < remainder) 1L else 0L
                if (length <= 0L) return@repeat
                val start = cursor
                val end = cursor + length - 1L
                add(UpdateSegmentState(index = index, start = start, endInclusive = end))
                cursor = end + 1L
            }
        }.takeIf { it.isNotEmpty() }
    }

    fun rangeHeader(segment: UpdateSegmentState): String =
        "bytes=${segment.position}-${segment.endInclusive}"

    /** Validate a 206 Content-Range against the segment request; prevents corrupt concatenation. */
    fun acceptsPartial(
        segment: UpdateSegmentState,
        contentRange: UpdateResumeProtocol.ContentRange?,
        expectedTotal: Long? = null,
    ): Boolean {
        if (contentRange == null) return false
        return contentRange.start == segment.position &&
            contentRange.end == segment.endInclusive &&
            (contentRange.total == null ||
                (contentRange.total > segment.endInclusive &&
                    (expectedTotal == null || contentRange.total == expectedTotal)))
    }

    fun mergeSegments(completed: List<UpdateSegmentState>, totalBytes: Long): Boolean {
        if (totalBytes <= 0L || completed.isEmpty()) return false
        var expected = 0L
        for ((index, segment) in completed.withIndex()) {
            if (segment.index != index || segment.position !in segment.start..(segment.endInclusive + 1L)) return false
            if (segment.start != expected) return false
            if (segment.endInclusive < segment.start) return false
            expected = segment.endInclusive + 1L
        }
        return expected == totalBytes
    }

    fun isComplete(segments: List<UpdateSegmentState>, totalBytes: Long): Boolean =
        mergeSegments(segments, totalBytes) && segments.all { it.complete }

    fun downloadedBytes(segments: List<UpdateSegmentState>): Long = segments.sumOf { it.downloaded }
}

/**
 * Writes disjoint ranges into one preallocated file. Uses a RandomAccessFile guarded by a lock so
 * parallel segment workers never interleave bytes outside their own range.
 */
class UpdateSegmentWriter(
    private val file: java.io.File,
    private val totalBytes: Long,
) : AutoCloseable {
    private val raf = RandomAccessFile(file, "rw")
    private val lock = Any()

    init {
        synchronized(lock) {
            if (raf.length() != totalBytes) {
                raf.setLength(totalBytes)
            }
        }
    }

    fun write(segmentStart: Long, offset: Long, buffer: ByteArray, count: Int): Long {
        val absolute = segmentStart + offset
        synchronized(lock) {
            raf.seek(absolute)
            raf.write(buffer, 0, count)
        }
        return absolute + count
    }

    fun flush() {
        synchronized(lock) { raf.fd.sync() }
    }

    override fun close() {
        synchronized(lock) {
            runCatching { raf.fd.sync() }
            runCatching { raf.close() }
        }
    }
}

/**
 * Shared progress aggregator for parallel chunks. It never touches disk; workers report byte
 * deltas and the UI/service reads a consistent total and sliding-window speed.
 */
class UpdateProgressAggregator(
    initialBytes: Long,
    private val totalBytes: Long,
    private val clock: () -> Long = { android.os.SystemClock.elapsedRealtime() },
) {
    private var bytes = initialBytes
    private val speed = DownloadSpeedEstimator()

    init {
        speed.reset(clock(), initialBytes)
    }

    @Synchronized
    fun add(count: Int) {
        if (count <= 0) return
        bytes += count
        speed.onSample(clock(), bytes)
    }

    @Synchronized
    fun resetTo(value: Long) {
        bytes = value
        speed.reset(clock(), value)
    }

    @Synchronized
    fun snapshot(): Pair<Long, Long> {
        val now = clock()
        return bytes to speed.bytesPerSecond(now)
    }

    fun total(): Long = totalBytes
}

/** Bounded worker queue for segment tasks; guarantees each segment runs exactly once. */
class UpdateSegmentSchedule<T>(items: List<T>) {
    private val queue = ConcurrentLinkedQueue(items)
    private val stopped = AtomicBoolean(false)

    fun next(): T? = if (stopped.get()) null else queue.poll()
    fun stop() { stopped.set(true) }
    val isEmpty: Boolean get() = queue.isEmpty()
}

fun segmentCountLabel(segments: Int): String = when (segments) {
    1 -> "单线程"
    else -> "${segments} 线程"
}
