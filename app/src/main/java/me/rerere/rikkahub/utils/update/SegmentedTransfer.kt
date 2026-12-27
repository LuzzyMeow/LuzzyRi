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
    private val withResponse: suspend (String, String?, suspend (Response) -> Unit) -> Unit,
    private val clock: () -> Long = { android.os.SystemClock.elapsedRealtime() },
    private val onProgress: (bytes: Long, total: Long, speed: Long, source: String, segments: List<UpdateSegmentState>) -> Unit,
    private val onPersist: (bytes: Long, total: Long, source: String, segments: List<UpdateSegmentState>) -> Unit,
) {
    private val segmentsLock = Any()
    private val latestSegments: MutableList<UpdateSegmentState> = initialSegments.toMutableList()
    private val total = totalBytes
    private var lastReportAt = 0L
    private var lastPersistAt = 0L
    private var lastSource: String = initialSource
    private val aggregator = UpdateProgressAggregator(UpdateSegmentPlan.downloadedBytes(initialSegments), total, clock)

    fun snapshotSegments(): List<UpdateSegmentState> = synchronized(segmentsLock) { latestSegments.toList() }

    fun snapshotBytes(): Long = synchronized(segmentsLock) { UpdateSegmentPlan.downloadedBytes(latestSegments) }

    fun snapshotSource(): String = synchronized(segmentsLock) { lastSource }

    suspend fun run(): SegmentedTransferResult {
        val writer = UpdateSegmentWriter(partFile, total)
        try {
            val initial = snapshotSegments()
            if (!UpdateSegmentPlan.mergeSegments(initial, total)) throw IOException("无效的下载分段")
            onProgress(snapshotBytes(), total, 0L, initialSource, initial)
            coroutineScope {
                initial.map { segment ->
                    async(Dispatchers.IO) {
                        downloadSegment(writer, segment)
                    }
                }.awaitAll()
            }
            writer.flush()
            val done = snapshotSegments()
            if (!UpdateSegmentPlan.isComplete(done, total)) {
                throw IOException("下载分段未完整覆盖安装包")
            }
            return SegmentedTransferResult(
                bytes = UpdateSegmentPlan.downloadedBytes(done),
                total = total,
                source = snapshotSource(),
                segments = done,
            )
        } finally {
            writer.close()
        }
    }

    private suspend fun downloadSegment(writer: UpdateSegmentWriter, initial: UpdateSegmentState) {
        val segment = initial
        var position = segment.position
        if (position > segment.endInclusive) return
        val candidates = UpdateUrlPolicy.rotate(UpdateUrlPolicy.downloadCandidates(update.url), segment.index)
        if (candidates.isEmpty()) throw IOException("下载地址不在允许范围")
        var lastError: Throwable? = null
        var sawRangeUnsupported = false
        for (url in candidates) {
            currentCoroutineContext().ensureActive()
            try {
                val rangeHeader = UpdateSegmentPlan.rangeHeader(segment.copy(position = position))
                withResponse(url, rangeHeader) { resp ->
                    val sourceUsed = UpdateUrlPolicy.sourceForDownloadUrl(resp.request.url.toString())
                    synchronized(segmentsLock) { lastSource = sourceUsed }
                    when {
                        resp.code == 206 -> {
                            val contentRange = UpdateResumeProtocol.parseContentRange(resp.header("Content-Range"))
                            val expected = segment.copy(position = position)
                            if (!UpdateSegmentPlan.acceptsPartial(expected, contentRange, total)) {
                                throw IOException("镜像 Content-Range 与分段不匹配")
                            }
                            streamInto(writer, segment, resp, position, sourceUsed)
                        }
                        resp.code == 200 && position == 0L && segment.endInclusive == total - 1L -> {
                            streamInto(writer, segment, resp, position, sourceUsed)
                        }
                        resp.code == 200 -> {
                            sawRangeUnsupported = true
                            throw IOException("镜像未响应 Range（HTTP 200），尝试下一镜像")
                        }
                        else -> throw IOException("HTTP ${resp.code}")
                    }
                }
                return
            } catch (e: RangeUnsupportedException) {
                throw e
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                currentCoroutineContext().ensureActive()
                lastError = t
                position = synchronized(segmentsLock) { latestSegments[segment.index].position }
                if (position > segment.endInclusive) throw t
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
                // Move the offset, sample the speed and publish a coherent snapshot together.
                // An older worker must never overwrite a newer checkpoint.
                synchronized(segmentsLock) {
                    latestSegments[segment.index] = segment.copy(position = position)
                    aggregator.add(read)
                    val now = clock()
                    val report = now - lastReportAt >= PROGRESS_INTERVAL_MILLIS
                    val persist = now - lastPersistAt >= PERSIST_INTERVAL_MILLIS
                    if (report || persist) {
                        val current = latestSegments.toList()
                        val (bytes, speed) = aggregator.snapshot()
                        lastSource = source
                        if (report) {
                            lastReportAt = now
                            onProgress(bytes, total, speed, source, current)
                        }
                        if (persist) {
                            lastPersistAt = now
                            onPersist(bytes, total, source, current)
                        }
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

    private companion object {
        const val BUFFER_SIZE = 64 * 1024
        const val PROGRESS_INTERVAL_MILLIS = 200L
        const val PERSIST_INTERVAL_MILLIS = 2_000L
    }
}
