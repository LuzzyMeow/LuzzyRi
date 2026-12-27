package me.rerere.rikkahub.utils.update

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.rerere.rikkahub.utils.UpdateDownload
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.ServerSocket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class SegmentedTransferTest {
    @get:Rule val temp = TemporaryFolder()
    private val update = UpdateDownload(
        name = "LuzzyRi-2.6.2.apk",
        url = "https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.6.2/LuzzyRi-2.6.2.apk",
        size = "",
    )

    private fun response(url: String, bytes: ByteArray, status: Int, range: String) = Response.Builder()
        .request(Request.Builder().url(url).build())
        .protocol(Protocol.HTTP_1_1)
        .code(status)
        .message("test")
        .header("Content-Range", range)
        .body(bytes.toResponseBody())
        .build()

    @Test
    fun eightWorkersResumeMissingBytesAndRotateAfterTruncatedResponse() = runBlocking {
        val total = 8 * 1024 * 1024 + 37
        val expected = ByteArray(total) { (it * 37 + it / 113).toByte() }
        val file = temp.newFile()
        val plan = UpdateSegmentPlan.plan(total.toLong(), 8)!!.map {
            it.copy(position = if (it.index == 0) it.endInclusive + 1L else it.start + 203)
        }
        file.writeBytes(expected.copyOf().apply {
            plan.forEach { fill(0, it.position.toInt(), it.endInclusive.toInt() + 1) }
        })
        val requests = ConcurrentHashMap.newKeySet<String>()
        val time = AtomicLong()
        val snapshots = mutableListOf<Long>()
        val result = SegmentedTransfer(
            update, file, plan, total.toLong(), "test",
            withResponse = { url, range, consume ->
                val header = requireNotNull(range)
                assertTrue("duplicate request $header", requests.add(header))
                val (start, end) = header.removePrefix("bytes=").split('-').map { it.toInt() }
                val limit = if (start.toLong() == plan[2].position) start + 701 else end + 1
                response(url, expected.copyOfRange(start, limit), 206, "bytes $start-$end/$total")
                    .use { consume(it) }
            },
            clock = { time.addAndGet(250L) },
            onProgress = { bytes, _, speed, _, segments ->
                assertEquals(UpdateSegmentPlan.downloadedBytes(segments), bytes)
                assertTrue(speed >= 0)
                snapshots.add(bytes)
            },
            onPersist = { bytes, _, _, segments ->
                assertEquals(UpdateSegmentPlan.downloadedBytes(segments), bytes)
                snapshots.add(bytes)
            },
        ).run()
        assertTrue(snapshots.size > 10)
        assertTrue(snapshots.zipWithNext().all { (before, after) -> before <= after })
        assertEquals(8, requests.size)
        assertTrue(requests.contains("bytes=${plan[2].position + 701}-${plan[2].endInclusive}"))
        assertTrue(UpdateSegmentPlan.isComplete(result.segments, total.toLong()))
        assertEquals(total.toLong(), result.bytes)
        assertArrayEquals(expected, file.readBytes())
    }

    @Test
    fun mirrorIgnoringRangeCannotOverwriteResumedFile() = runBlocking {
        val segments = listOf(UpdateSegmentState(0, 0, 9, 5))
        val file = temp.newFile().apply { writeBytes(ByteArray(10) { 42 }) }
        val transfer = SegmentedTransfer(
            update, file, segments, 10, "test",
            withResponse = { url, _, consume -> response(url, ByteArray(10), 200, "").use { consume(it) } },
            clock = { 1L },
            onProgress = { _, _, _, _, _ -> },
            onPersist = { _, _, _, _ -> },
        )
        assertTrue(runCatching { transfer.run() }.exceptionOrNull() is RangeUnsupportedException)
        assertArrayEquals(ByteArray(10) { 42 }, file.readBytes())
        assertFalse(UpdateSegmentPlan.isComplete(segments, 10))
        assertFalse(UpdateSegmentPlan.mergeSegments(listOf(segments.single().copy(index = 1)), 10))
    }

    @Test(timeout = 10000L)
    fun pauseInterruptsStalledBodyWithoutWaitingForSocketTimeout() = runBlocking {
        ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { server ->
            val headersReceived = CompletableDeferred<Unit>()
            val peer = launch(Dispatchers.IO) {
                server.accept().use { socket ->
                    socket.soTimeout = 5000
                    val reader = socket.getInputStream().bufferedReader()
                    while (!reader.readLine().isNullOrEmpty()) Unit
                    socket.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Length: 10\r\n\r\n".toByteArray())
                        flush()
                    }
                    assertEquals(-1, reader.read())
                }
            }
            val call = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()
                .newCall(Request.Builder().url("http://127.0.0.1:${server.localPort}/update").build())
            val download = launch(Dispatchers.IO) {
                call.consumeUpdateResponse {
                    headersReceived.complete(Unit)
                    it.body.bytes()
                }
            }
            withTimeout(4000) { headersReceived.await() }
            withTimeout(2000) { download.cancelAndJoin() }
            assertTrue(call.isCanceled())
            peer.join()
        }
    }
}
