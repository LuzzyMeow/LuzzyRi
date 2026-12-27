package me.rerere.rikkahub.utils.update

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import java.io.File
import java.io.IOException
import java.lang.reflect.Proxy
import java.security.MessageDigest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.rerere.rikkahub.utils.UpdateDownload
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppUpdateDownloaderTest {
    @get:Rule val temp = TemporaryFolder()
    private val update = UpdateDownload(
        name = "LuzzyRi-2.6.2.apk",
        url = "https://github.com/LuzzyMeow/LuzzyRi/releases/download/v2.6.2/LuzzyRi-2.6.2.apk",
        size = "",
        sizeBytes = 4L * 1024 * 1024,
        sha256 = "a".repeat(64),
    )
    private val paused = UpdateDownloadRecord(
        update = update,
        status = UpdateDownloadRecord.STATUS_PAUSED,
        bytesDownloaded = 0L,
        totalBytes = update.sizeBytes,
        source = "mirror",
        segments = listOf(UpdateSegmentState(0, 0, update.sizeBytes - 1)),
    )

    @Test
    fun coldStartRestoresSingleStreamPausedBeforePartCreation() = checkZeroPause()

    @Test
    fun coldStartRestoresEmptyPartAfterRangeFallback() {
        temp.newFolder("updates")
        temp.newFile("updates/${update.name}.part")
        checkZeroPause()
    }

    private fun checkZeroPause() = runBlocking {
        val restored = downloader().restored()
        assertEquals(UpdateDownloadUiState.Paused(update, 0, update.sizeBytes, "mirror", 1), restored)
        assertEquals(paused, UpdateStateCodec.decodeDownload(raw))
    }

    @Volatile private var raw: String? = UpdateStateCodec.encodeDownload(paused)
    private var dismissed = false
    private val part get() = File(temp.root, "updates/${update.name}.part")

    private fun CoroutineScope.downloader(client: OkHttpClient = OkHttpClient()): AppUpdateDownloader {
        val prefs = Proxy.newProxyInstance(
            javaClass.classLoader,
            arrayOf(SharedPreferences::class.java, SharedPreferences.Editor::class.java),
        ) { proxy, method, args ->
            when (method.name) {
                "getString" -> raw
                "edit" -> proxy
                "putString" -> { raw = args[1] as String; proxy }
                "remove" -> { raw = null; proxy }
                "apply" -> null
                else -> error("Unexpected preferences call ${method.name}")
            }
        } as SharedPreferences
        val context = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = temp.root
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = prefs
        }
        return AppUpdateDownloader(context, client, this, { true }, { dismissed = true })
    }

    private suspend fun AppUpdateDownloader.restored() =
        withTimeout(5000) { state.first { it != UpdateDownloadUiState.Restoring } }

    @Test
    fun emptyPartDoesNotReviveLostProgressCorruptionOrInvalidSegments() = runBlocking {
        temp.newFolder("updates")
        part.createNewFile()
        for (record in listOf(
            paused.copy(bytesDownloaded = 12L),
            paused.copy(corrupt = true),
            paused.copy(status = UpdateDownloadRecord.STATUS_VERIFYING),
            paused.copy(totalBytes = 2L),
            paused.copy(segments = listOf(UpdateSegmentState(0, 1, update.sizeBytes - 1))),
            paused.copy(segments = listOf(UpdateSegmentState(0, 0, update.sizeBytes - 1, 5L))),
        )) {
            raw = UpdateStateCodec.encodeDownload(record)
            assertEquals(UpdateDownloadUiState.Idle, downloader().restored())
            assertNull(raw)
        }
    }

    @Test
    fun cancelRemovesPartialFileAndCannotResumeAfterRestart() = runBlocking {
        temp.newFolder("updates")
        part.writeBytes(ByteArray(18))
        val instance = downloader()
        val state = instance.restored() as UpdateDownloadUiState.Paused
        assertEquals(18L, state.bytesDownloaded)
        instance.cancelFromNotification().join()
        assertTrue(dismissed)
        assertFalse(part.exists())
        assertNull(raw)
        val next = downloader()
        next.resumeFromNotification().join()
        assertEquals(UpdateDownloadUiState.Idle, next.state.value)
    }

    @Test(timeout = 20000L)
    fun rangeFallbackPausesBeforeFirstByteThenColdResumeVerifiesWholeFile() = runBlocking {
        val payload = ByteArray(update.sizeBytes.toInt()) { (it % 251).toByte() }
        val hash = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
        val asset = update.copy(sha256 = hash)
        raw = null
        val stalled = CompletableDeferred<Unit>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            // Every mirror ignores Range. Stall the fallback stream until the pause cancels it.
            if (chain.request().header("Range") == null) {
                stalled.complete(Unit)
                while (!chain.call().isCanceled()) Thread.sleep(5)
                throw IOException("cancelled by pause")
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(payload.toResponseBody()).build()
        }.build()
        val first = downloader(client)
        first.start(asset)
        withTimeout(6000) { stalled.await() }
        withTimeout(3000) { first.pauseFromNotification().join() }
        assertEquals(0L, (first.state.value as UpdateDownloadUiState.Paused).bytesDownloaded)
        assertTrue(part.isFile && part.length() == 0L)
        assertEquals(1, UpdateStateCodec.decodeDownload(raw)?.segments?.size)

        val resumed = downloader(OkHttpClient.Builder().addInterceptor { chain ->
            assertNull(chain.request().header("Range"))
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").header("Content-Length", payload.size.toString())
                .body(payload.toResponseBody()).build()
        }.build())
        resumed.resumeFromNotification().join()
        val result = withTimeout(6000) {
            resumed.state.first { it is UpdateDownloadUiState.Completed || it is UpdateDownloadUiState.Failed }
        } as UpdateDownloadUiState.Completed
        assertTrue(result.sha256Verified && result.sizeVerified)
        assertArrayEquals(payload, File(result.filePath).readBytes())
        assertFalse(part.exists())
    }
}
