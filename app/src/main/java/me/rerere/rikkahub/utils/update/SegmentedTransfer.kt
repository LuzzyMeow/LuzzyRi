package me.rerere.rikkahub.utils.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import me.rerere.rikkahub.utils.UpdateDownload
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

class RangeUnsupportedException(message: String) : IOException(message)

data class SegmentedTransferResult(
    val bytes: Long,
    val total: Long,
    val source: String,
    val segments: List<UpdateSegmentState>,
)

/**
 * Parallel HTTP Range transfer into a preallocated `.part` file.
 *
 * Every segment owns a disjoint byte range and is the only writer for that range. Mirrors are
 * rotated per segment so one slow mirror cannot bottleneck all workers; a mirror that fails or
 * violates Content-Range is skipped and the next candidate is tried from the segment's last saved
 * position.
 */
class SegmentedTransfer(
    private val update: UpdateDownload,
    private val partFile: File,
    initialSegments: List<UpdateSegmentState>,
    private val totalBytes: Long,
    private val initialSource: String,
    private val openResponse: suspend (url: String, rangeHeader: String?) -> Response,
    private val onProgress: (bytes: Long, total: Long, speed: Long, source: String, segments: List<UpdateSegmentState>) -> Unit,
    private val onPersist: (bytes: Long, total: Long, source: String, segments: List<UpdateSegmentState>) -> Unit,
) {
    private val segmentsLock = Any()
    private val latestSegments: MutableList<UpdateSegmentState> = initialSegments.toMutableList()
    private val bytes = AtomicLong(UpdateSegmentPlan.downloadedBytes(initialSegments))
    private val total = totalBytes
    private val startedAt = android.os.SystemClock.elapsedRealtime()
    private val lastReportAt = AtomicLong(0L)
    private val lastPersistAt = AtomicLong(0L)
    private var lastSource: String = initialSource
    private val aggregator = UpdateProgressAggregator(bytes.get(), total)

    fun snapshotSegments(): List<UpdateSegmentState> = synchronized(segmentsLock) { latestSegments.toList() }

    fun snapshotBytes(): Long = bytes.get()

    fun snapshotSource(): String = synchronized(segmentsLock) { lastSource }

    suspend fun run(): SegmentedTransferResult {
        val writer = UpdateSegmentWriter(partFile, total)
        try {
            val initial = snapshotSegments()
            if (initial.isEmpty()) throw IOException("没有可用的下载分段")
            onProgress(bytes.get(), total, 0L, initialSource, initial)
            coroutineScope {
                initial.map { segment ->
                    async(Dispatchers.IO) {
                        downloadSegment(writer, segment)
                    }
                }.awaitAll()
            }
            writer.flush()
            val done = snapshotSegments()
            if (!UpdateSegmentPlan.mergeSegments(done.map { it.copy(position = it.endInclusive + 1L) }, total)) {
                throw IOException("下载分段未完整覆盖安装包")
            }
            return SegmentedTransferResult(
                bytes = bytes.get(),
                total = total,
                source = snapshotSource(),
                segments = done.map { it.copy(position = it.endInclusive + 1L) },
            )
        } finally {
            writer.close()
        }
    }

    private suspend fun downloadSegment(writer: UpdateSegmentWriter, initial: UpdateSegmentState) {
        var segment = initial
        var position = segment.position
        if (position > segment.endInclusive) return
        val candidates = UpdateUrlPolicy.rotate(UpdateUrlPolicy.downloadCandidates(update.url), segment.index)
        if (candidates.isEmpty()) throw IOException("下载地址不在允许范围")
        var lastError: Throwable? = null
        var sourceUsed = initialSource
        var sawRangeUnsupported = false
        for (url in candidates) {
            currentCoroutineContext().ensureActive()
            try {
                val rangeHeader = UpdateSegmentPlan.rangeHeader(segment.copy(position = position))
                val response = openResponse(url, rangeHeader)
                val cancellationHandle = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]
                    ?.invokeOnCompletion { runCatching { response.close() } }
                response.use { resp ->
                    try {
                    sourceUsed = UpdateUrlPolicy.sourceForDownloadUrl(resp.request.url.toString())
                    synchronized(segmentsLock) { lastSource = sourceUsed }
                    when {
                        resp.code == 206 -> {
                            val contentRange = UpdateResumeProtocol.parseContentRange(resp.header("Content-Range"))
                            val expected = UpdateSegmentState(
                                index = segment.index,
                                start = segment.start,
                                endInclusive = segment.endInclusive,
                                position = position,
                            )
                            if (!UpdateSegmentPlan.acceptsPartial(expected, contentRange, total)) {
                                throw IOException("镜像 Content-Range 与分段不匹配")
                            }
                            streamInto(writer, segment, resp, position, sourceUsed)
                            position = segment.endInclusive + 1L
                        }
                        resp.code == 200 && segment.start == 0L && segment.endInclusive == total - 1L -> {
                            // Single-segment file and server ignored Range; still safe to consume.
                            streamInto(writer, segment, resp, position, sourceUsed)
                            position = segment.endInclusive + 1L
                        }
                        resp.code == 200 && snapshotSegments().size > 1 -> {
                            sawRangeUnsupported = true
                            throw IOException("镜像未响应 Range（HTTP 200），尝试下一镜像")
                        }
                        resp.code == 416 -> {
                            val contentRange = UpdateResumeProtocol.parseContentRange(resp.header("Content-Range"))
                            if (contentRange?.total == total && position > segment.endInclusive) {
                                position = segment.endInclusive + 1L
                            } else {
                                throw IOException("HTTP 416")
                            }
                        }
                        else -> throw IOException("HTTP ${resp.code}")
                    }
                    } finally {
                        cancellationHandle?.dispose()
                    }
                }
                synchronized(segmentsLock) {
                    latestSegments[segment.index] = segment.copy(position = position)
                }
                return
            } catch (e: RangeUnsupportedException) {
                throw e
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                lastError = t
                position = synchronized(segmentsLock) { latestSegments[segment.index].position }
            }
        }
        if (sawRangeUnsupported) {
            throw RangeUnsupportedException("镜像不支持 Range，已回退单线程下载")
        }
        throw lastError ?: IOException("所有镜像均下载失败")
    }

    private suspend fun streamInto(
        writer: UpdateSegmentWriter,
        segment: UpdateSegmentState,
        response: Response,
        startPosition: Long,
        source: String,
    ) {
        val body = response.body
        val input = body.byteStream()
        val buffer = ByteArray(BUFFER_SIZE)
        var position = startPosition
        try {
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                if (position + read > segment.endInclusive + 1L) {
                    throw IOException("镜像返回了超出分段范围的数据")
                }
                writer.write(segment.start, position - segment.start, buffer, read)
                position += read
                aggregator.add(read)
                bytes.addAndGet(read.toLong())
                val now = android.os.SystemClock.elapsedRealtime()
                synchronized(segmentsLock) {
                    latestSegments[segment.index] = segment.copy(position = position)
                }
                if (now - lastReportAt.get() >= PROGRESS_INTERVAL_MILLIS) {
                    if (lastReportAt.compareAndSet(lastReportAt.get(), now)) {
                        emitProgress(source)
                    }
                }
                if (now - lastPersistAt.get() >= PERSIST_INTERVAL_MILLIS) {
                    if (lastPersistAt.compareAndSet(lastPersistAt.get(), now)) {
                        emitPersist(source)
                    }
                }
            }
            if (position != segment.endInclusive + 1L) {
                throw IOException("分段提前结束：期望 ${segment.endInclusive + 1L}，实际 $position")
            }
        } finally {
            runCatching { input.close() }
        }
    }

    private fun emitProgress(source: String) {
        val current = snapshotSegments()
        val speed = aggregator.snapshot().second
        onProgress(bytes.get(), total, speed, source, current)
    }

    private fun emitPersist(source: String) {
        onPersist(bytes.get(), total, source, snapshotSegments())
    }

    private companion object {
        const val BUFFER_SIZE = 64 * 1024
        const val PROGRESS_INTERVAL_MILLIS = 200L
        const val PERSIST_INTERVAL_MILLIS = 2_000L
    }
}
