package me.rerere.rikkahub.utils.update

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.rerere.common.http.await
import me.rerere.rikkahub.utils.UpdateDownload
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

sealed interface UpdateDownloadUiState {
    data object Restoring : UpdateDownloadUiState
    data object Idle : UpdateDownloadUiState

    data class Downloading(
        val update: UpdateDownload,
        val bytesDownloaded: Long,
        val totalBytes: Long,
        val speedBytesPerSecond: Long,
        val source: String,
        val resumedFromBytes: Long = 0L,
        val segmentCount: Int = 1,
    ) : UpdateDownloadUiState

    data class Paused(
        val update: UpdateDownload,
        val bytesDownloaded: Long,
        val totalBytes: Long,
        val source: String,
        val segmentCount: Int = 1,
    ) : UpdateDownloadUiState

    data class Verifying(
        val update: UpdateDownload,
        val bytesDownloaded: Long,
        val totalBytes: Long,
        val source: String,
    ) : UpdateDownloadUiState

    data class Completed(
        val update: UpdateDownload,
        val filePath: String,
        val sizeBytes: Long,
        val sizeVerified: Boolean,
        val sha256Verified: Boolean,
        val source: String,
    ) : UpdateDownloadUiState

    data class Failed(
        val update: UpdateDownload,
        val message: String,
        val corrupt: Boolean,
        val bytesDownloaded: Long,
        val totalBytes: Long,
        val source: String,
    ) : UpdateDownloadUiState
}

sealed interface UpdateInstallResult {
    data object Launched : UpdateInstallResult
    data object PermissionRequired : UpdateInstallResult
    data object NotReady : UpdateInstallResult
    data object MissingFile : UpdateInstallResult
    data class Failed(val message: String) : UpdateInstallResult
}

private enum class StopMode {
    NONE,
    PAUSE,
    CANCEL,
}

private data class SegmentedOutcome(
    val bytes: Long,
    val total: Long,
    val source: String,
    val segments: List<UpdateSegmentState>,
)

/**
 * 应用内 APK 下载与安装。
 *
 * - 只接受 [UpdateUrlPolicy] 白名单内的地址；每跳重定向都校验。
 * - 使用 `.part` + HTTP Range 断点续传，进度/元数据存专用 SharedPreferences。
 * - 流式写文件，完成后校验大小和 SHA-256；校验失败删除坏包且不调起安装器。
 */
class AppUpdateDownloader(
    context: Context,
    client: OkHttpClient,
    private val scope: CoroutineScope,
) {
    private val appContext = context.applicationContext
    private val updatesDir = File(appContext.filesDir, UPDATES_DIR)
    private val preferences =
        appContext.getSharedPreferences(UPDATE_PREFS_NAME, Context.MODE_PRIVATE)
    private val downloadClient = client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    private val _state = MutableStateFlow<UpdateDownloadUiState>(UpdateDownloadUiState.Restoring)
    val state: StateFlow<UpdateDownloadUiState> = _state.asStateFlow()

    private val lifecycleMutex = Mutex()
    private val stopRequest = AtomicReference(StopMode.NONE)
    private var job: Job? = null
    private var activeUpdate: UpdateDownload? = null
    @Volatile
    private var activeSegments: List<UpdateSegmentState> = emptyList()

    init {
        scope.launch(Dispatchers.IO) {
            lifecycleMutex.withLock {
                restorePersistedState()
            }
        }
    }

    /** 开始下载；若存在同一安装包的 `.part` 则自动续传。 */
    fun start(update: UpdateDownload) {
        scope.launch {
            lifecycleMutex.withLock {
                startInternal(update, restart = false, resumeFailed = false)
            }
        }
    }

    /** 校验失败后重新下载，删除旧 `.part` 从零开始。 */
    fun restart(update: UpdateDownload) {
        scope.launch {
            lifecycleMutex.withLock {
                startInternal(update, restart = true, resumeFailed = true)
            }
        }
    }

    /** 失败重试：坏包从零开始，网络失败优先续传。 */
    fun retry(update: UpdateDownload) {
        scope.launch {
            lifecycleMutex.withLock {
                val corrupt = (_state.value as? UpdateDownloadUiState.Failed)?.corrupt == true
                startInternal(update, restart = corrupt, resumeFailed = true)
            }
        }
    }

    fun pause() {
        pauseAsync()
    }

    fun pauseFromNotification() {
        pauseAsync()
    }

    fun resumeFromNotification() {
        when (val current = _state.value) {
            is UpdateDownloadUiState.Paused -> start(current.update)
            is UpdateDownloadUiState.Failed -> retry(current.update)
            else -> activeUpdate?.let(::start)
        }
    }

    private fun pauseAsync() {
        scope.launch {
            lifecycleMutex.withLock {
                val activeJob = job ?: return@withLock
                if (!activeJob.isActive) return@withLock
                stopRequest.set(StopMode.PAUSE)
                activeJob.cancelAndJoin()
                stopRequest.set(StopMode.NONE)
            }
        }
    }

    fun cancel() {
        cancelAsync()
    }

    fun cancelFromNotification() {
        cancelAsync()
    }

    private fun cancelAsync() {
        scope.launch {
            lifecycleMutex.withLock {
                val activeJob = job
                if (activeJob?.isActive == true) {
                    stopRequest.set(StopMode.CANCEL)
                    activeJob.cancelAndJoin()
                    stopRequest.set(StopMode.NONE)
                } else {
                    clearDownloadFiles(currentRecord()?.update ?: activeUpdate)
                    clearRecord()
                    _state.value = UpdateDownloadUiState.Idle
                }
            }
        }
    }

    fun canInstall(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            context.packageManager.canRequestPackageInstalls()

    fun install(context: Context): UpdateInstallResult {
        val completed = _state.value as? UpdateDownloadUiState.Completed
            ?: return UpdateInstallResult.NotReady
        val file = File(completed.filePath)
        if (!file.isFile) return UpdateInstallResult.MissingFile
        if (!canInstall(context)) return UpdateInstallResult.PermissionRequired
        return launchInstaller(context, file)
    }

    fun openInstallPermissionSettings(context: Context) {
        val packageUri = Uri.parse("package:${context.packageName}")
        val primary = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, packageUri).apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val launched = runCatching { context.startActivity(primary) }.isSuccess
        if (!launched) {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri).apply {
                        if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            }
        }
    }

    private suspend fun startInternal(
        update: UpdateDownload,
        restart: Boolean,
        resumeFailed: Boolean,
    ) {
        if (!UpdateUrlPolicy.isAllowedRawDownloadUrl(update.url) ||
            ReleaseMetadata.safeAssetFileName(update.name) == null
        ) {
            _state.value = UpdateDownloadUiState.Failed(
                update = update,
                message = "下载地址或文件名不在允许范围",
                corrupt = true,
                bytesDownloaded = 0L,
                totalBytes = update.sizeBytes,
                source = update.source,
            )
            return
        }
        if (update.digestUnsupported != null && update.sha256.isNullOrBlank()) {
            _state.value = UpdateDownloadUiState.Failed(
                update = update,
                message = "发布提供的摘要格式不受支持，无法校验安装包",
                corrupt = true,
                bytesDownloaded = 0L,
                totalBytes = update.sizeBytes,
                source = update.source,
            )
            return
        }

        if (job?.isActive == true) {
            if (activeUpdate?.sameAsset(update) == true) return
            stopRequest.set(StopMode.CANCEL)
            job?.cancelAndJoin()
            stopRequest.set(StopMode.NONE)
        }

        val stateNow = _state.value
        if (!restart) {
            when (stateNow) {
                is UpdateDownloadUiState.Completed -> {
                    if (stateNow.update.sameAsset(update) && File(stateNow.filePath).isFile) return
                }
                is UpdateDownloadUiState.Failed -> {
                    if (stateNow.update.sameAsset(update) && !resumeFailed) return
                }
                is UpdateDownloadUiState.Downloading -> {
                    if (stateNow.update.sameAsset(update)) return
                }
                else -> Unit
            }
        }

        val existingRecord = currentRecord()
        val sameRecord = existingRecord?.update?.sameAsset(update) == true
        if (existingRecord != null && !sameRecord) {
            clearDownloadFiles(existingRecord.update)
            clearRecord()
        }
        if (restart) {
            clearDownloadFiles(update)
            clearRecord()
        } else if (existingRecord != null && sameRecord) {
            when (existingRecord.status) {
                UpdateDownloadRecord.STATUS_COMPLETED -> {
                    val file = finalFile(update)
                    if (file.isFile) {
                        val verification = UpdateVerification.verify(
                            file = file,
                            expectedSize = update.sizeBytes,
                            expectedSha256 = update.sha256,
                        )
                        if (verification.ok) {
                            _state.value = UpdateDownloadUiState.Completed(
                                update = update,
                                filePath = file.absolutePath,
                                sizeBytes = file.length(),
                                sizeVerified = verification.sizeVerified,
                                sha256Verified = verification.sha256Verified,
                                source = existingRecord.source.ifBlank { update.source },
                            )
                            return
                        }
                    }
                    file.delete()
                    clearRecord()
                }
                UpdateDownloadRecord.STATUS_FAILED -> {
                    if (!resumeFailed) {
                        _state.value = UpdateDownloadUiState.Failed(
                            update = update,
                            message = existingRecord.message ?: "上次下载失败",
                            corrupt = existingRecord.corrupt,
                            bytesDownloaded = existingRecord.bytesDownloaded,
                            totalBytes = existingRecord.totalBytes.takeIf { it > 0L }
                                ?: update.sizeBytes,
                            source = existingRecord.source.ifBlank { update.source },
                        )
                        return
                    }
                }
                else -> Unit
            }
        }

        beginDownload(update)
    }

    private fun beginDownload(update: UpdateDownload) {
        updatesDir.mkdirs()
        val part = partFile(update)
        val existingRecord = currentRecord()?.takeIf { it.update.sameAsset(update) }
        val totalBytes = update.sizeBytes
        val existingSegments = existingRecord?.segments.orEmpty()
        val partLength = if (part.isFile) part.length().coerceAtLeast(0L) else 0L
        val validSegments = existingSegments.takeIf { savedSegmentsValid(it, totalBytes) }.orEmpty()
        val single = validSegments.singleOrNull()?.takeIf {
            it.start == 0L && it.endInclusive == totalBytes - 1L
        }
        val segments: List<UpdateSegmentState> = when {
            totalBytes <= 0L -> emptyList()
            single != null && part.isFile ->
                listOf(single.copy(position = maxOf(single.position, partLength.coerceIn(0L, totalBytes))))
            validSegments.size > 1 && part.isFile && partLength > 0L && validSegments.any { it.downloaded > 0L } ->
                validSegments
            part.isFile && existingSegments.isEmpty() && partLength > 0L ->
                listOf(UpdateSegmentState(0, 0L, totalBytes - 1L, position = partLength.coerceIn(0L, totalBytes)))
            else -> {
                if (part.isFile) part.delete()
                UpdateSegmentPlan.plan(totalBytes) ?: listOf(
                    UpdateSegmentState(0, 0L, totalBytes - 1L),
                )
            }
        }
        activeSegments = segments
        val startBytes = if (activeSegments.isNotEmpty()) {
            UpdateSegmentPlan.downloadedBytes(activeSegments)
        } else {
            part.length().takeIf { it > 0L } ?: 0L
        }
        val segmentCount = activeSegments.size.coerceAtLeast(1)
        activeUpdate = update
        stopRequest.set(StopMode.NONE)
        me.rerere.rikkahub.service.UpdateDownloadForegroundService.sync(appContext)
        persistRecord(
            UpdateDownloadRecord(
                update = update,
                status = UpdateDownloadRecord.STATUS_DOWNLOADING,
                bytesDownloaded = startBytes,
                totalBytes = update.sizeBytes,
                source = update.source,
                segments = activeSegments.ifEmpty { null },
            )
        )
        _state.value = UpdateDownloadUiState.Downloading(
            update = update,
            bytesDownloaded = startBytes,
            totalBytes = update.sizeBytes,
            speedBytesPerSecond = 0L,
            source = update.source,
            resumedFromBytes = startBytes,
            segmentCount = segmentCount,
        )
        val newJob = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            if (activeSegments.size > 1 && update.sizeBytes > 0L) {
                runSegmentedDownload(update, part, startBytes)
            } else {
                runDownload(
                    update = update,
                    partFile = part,
                    initialBytes = startBytes,
                    initialSource = update.source,
                )
            }
        }
        job = newJob
        try {
            newJob.start()
        } catch (t: Throwable) {
            job = null
            activeUpdate = null
            stopRequest.set(StopMode.NONE)
            val message = t.message?.takeIf { it.isNotBlank() } ?: "下载启动失败"
            _state.value = UpdateDownloadUiState.Failed(
                update = update,
                message = message,
                corrupt = false,
                bytesDownloaded = startBytes,
                totalBytes = update.sizeBytes,
                source = update.source,
            )
        }
    }

    private fun singleSegment(bytes: Long, total: Long): List<UpdateSegmentState> =
        if (total > 0L) {
            listOf(UpdateSegmentState(0, 0L, total - 1L, position = bytes.coerceIn(0L, total)))
        } else {
            emptyList()
        }

    private fun savedSegmentsValid(saved: List<UpdateSegmentState>, totalBytes: Long): Boolean =
        saved.isNotEmpty() &&
            totalBytes > 0L &&
            saved.all {
                it.start in 0..it.endInclusive &&
                    it.endInclusive < totalBytes &&
                    it.position in it.start..(it.endInclusive + 1L)
            } &&
            UpdateSegmentPlan.mergeSegments(
                saved.map { it.copy(position = it.endInclusive + 1L) },
                totalBytes,
            )

    private suspend fun runDownload(
        update: UpdateDownload,
        partFile: File,
        initialBytes: Long,
        initialSource: String,
    ) {
        val safeName = ReleaseMetadata.safeAssetFileName(update.name) ?: return
        val finalFile = File(updatesDir, safeName)
        var bytes = partFile.length().takeIf { it > 0L } ?: initialBytes
        var total = update.sizeBytes.takeIf { it > 0L } ?: 0L
        var source = initialSource
        val estimator = DownloadSpeedEstimator().apply {
            reset(SystemClock.elapsedRealtime(), bytes)
        }
        var lastReportAt = 0L
        var lastPersistAt = 0L
        var completed = false
        var lastError: Throwable? = null

        try {
            val candidates = UpdateUrlPolicy.downloadCandidates(update.url)
            if (candidates.isEmpty()) throw IOException("下载地址不在允许范围")

            for (url in candidates) {
                try {
                    val response = openResponse(
                        url = url,
                        rangeHeader = UpdateResumeProtocol.rangeHeader(bytes),
                    )
                    var responseComplete = false
                    response.use { resp ->
                        source = UpdateUrlPolicy.sourceForDownloadUrl(resp.request.url.toString())

                        if (resp.code == 416) {
                            val range = UpdateResumeProtocol.parseContentRange(
                                resp.header("Content-Range")
                            )
                            val decision = UpdateResumeProtocol.decide(
                                statusCode = 416,
                                existingBytes = bytes,
                                contentRange = range,
                                expectedTotalBytes = total.takeIf { it > 0L },
                            )
                            if (decision is UpdateResumeProtocol.ResumeDecision.Complete) {
                                total = decision.totalBytes
                                responseComplete = true
                            } else {
                                truncate(partFile)
                                bytes = 0L
                                estimator.reset(SystemClock.elapsedRealtime(), bytes)
                                throw IOException("服务器拒绝断点续传，已重新开始")
                            }
                        } else {
                            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                            val contentRange = UpdateResumeProtocol.parseContentRange(
                                resp.header("Content-Range")
                            )
                            val decision = UpdateResumeProtocol.decide(
                                statusCode = resp.code,
                                existingBytes = bytes,
                                contentRange = contentRange,
                                expectedTotalBytes = total.takeIf { it > 0L },
                            )
                            val append = when (decision) {
                                is UpdateResumeProtocol.ResumeDecision.Append -> true
                                is UpdateResumeProtocol.ResumeDecision.Restart -> {
                                    truncate(partFile)
                                    bytes = 0L
                                    estimator.reset(SystemClock.elapsedRealtime(), bytes)
                                    false
                                }
                                is UpdateResumeProtocol.ResumeDecision.Complete -> {
                                    total = decision.totalBytes
                                    responseComplete = true
                                    false
                                }
                            }

                            if (!responseComplete) {
                                val responseTotal = contentRange?.total?.takeIf { it > 0L }
                                    ?: run {
                                        val contentLength = resp.body.contentLength()
                                        if (resp.code == 206 && contentLength >= 0L) {
                                            bytes + contentLength
                                        } else {
                                            contentLength.takeIf { it >= 0L } ?: 0L
                                        }
                                    }
                                if (total <= 0L && responseTotal > 0L) total = responseTotal

                                val now = SystemClock.elapsedRealtime()
                                lastReportAt = now
                                lastPersistAt = now
                                _state.value = UpdateDownloadUiState.Downloading(
                                    update = update,
                                    bytesDownloaded = bytes,
                                    totalBytes = total,
                                    speedBytesPerSecond = estimator.bytesPerSecond(now),
                                    source = source,
                                    resumedFromBytes = initialBytes,
                                )
                                persistRecord(
                                    UpdateDownloadRecord(
                                        update = update,
                                        status = UpdateDownloadRecord.STATUS_DOWNLOADING,
                                        bytesDownloaded = bytes,
                                        totalBytes = total,
                                        source = source,
                                        segments = singleSegment(bytes, total),
                                    )
                                )

                                resp.body.byteStream().use { input ->
                                    FileOutputStream(partFile, append).use { output ->
                                        val buffer = ByteArray(BUFFER_SIZE)
                                        while (true) {
                                            currentCoroutineContext().ensureActive()
                                            val read = input.read(buffer)
                                            if (read < 0) break
                                            output.write(buffer, 0, read)
                                            bytes += read
                                            val tick = SystemClock.elapsedRealtime()
                                            estimator.onSample(tick, bytes)
                                            if (tick - lastReportAt >= PROGRESS_INTERVAL_MILLIS) {
                                                lastReportAt = tick
                                                _state.value = UpdateDownloadUiState.Downloading(
                                                    update = update,
                                                    bytesDownloaded = bytes,
                                                    totalBytes = total,
                                                    speedBytesPerSecond =
                                                        estimator.bytesPerSecond(tick),
                                                    source = source,
                                                    resumedFromBytes = initialBytes,
                                                )
                                            }
                                            if (tick - lastPersistAt >= PERSIST_INTERVAL_MILLIS) {
                                                lastPersistAt = tick
                                                persistRecord(
                                                    UpdateDownloadRecord(
                                                        update = update,
                                                        status = UpdateDownloadRecord.STATUS_DOWNLOADING,
                                                        bytesDownloaded = bytes,
                                                        totalBytes = total,
                                                        source = source,
                                                        segments = singleSegment(bytes, total),
                                                    )
                                                )
                                            }
                                        }
                                        output.flush()
                                    }
                                }
                            }
                        }
                    }
                    completed = true
                    break
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    lastError = t
                    if (partFile.isFile) bytes = partFile.length()
                }
            }

            if (!completed) throw lastError ?: IOException("下载失败")

            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) throw IOException("无法保存安装包")
            val finalTotal = total.takeIf { it > 0L } ?: finalFile.length()
            _state.value = UpdateDownloadUiState.Verifying(
                update = update,
                bytesDownloaded = finalFile.length(),
                totalBytes = finalTotal,
                source = source,
            )
            val verification = UpdateVerification.verify(
                file = finalFile,
                expectedSize = update.sizeBytes,
                expectedSha256 = update.sha256,
            )
            if (!verification.ok) {
                finalFile.delete()
                partFile.delete()
                clearRecord()
                val message = verification.failure ?: "安装包校验失败"
                persistRecord(
                    UpdateDownloadRecord(
                        update = update,
                        status = UpdateDownloadRecord.STATUS_FAILED,
                        bytesDownloaded = finalTotal,
                        totalBytes = finalTotal,
                        source = source,
                        corrupt = true,
                        message = message,
                    )
                )
                _state.value = UpdateDownloadUiState.Failed(
                    update = update,
                    message = message,
                    corrupt = true,
                    bytesDownloaded = finalTotal,
                    totalBytes = finalTotal,
                    source = source,
                )
                return
            }
            persistRecord(
                UpdateDownloadRecord(
                    update = update,
                    status = UpdateDownloadRecord.STATUS_COMPLETED,
                    bytesDownloaded = finalTotal,
                    totalBytes = finalTotal,
                    source = source,
                    filePath = finalFile.absolutePath,
                    sizeVerified = verification.sizeVerified,
                    sha256Verified = verification.sha256Verified,
                )
            )
            _state.value = UpdateDownloadUiState.Completed(
                update = update,
                filePath = finalFile.absolutePath,
                sizeBytes = finalTotal,
                sizeVerified = verification.sizeVerified,
                sha256Verified = verification.sha256Verified,
                source = source,
            )
        } catch (e: CancellationException) {
            if (partFile.isFile) bytes = partFile.length()
            val pausedSegments = if (activeSegments.size > 1) {
                activeSegments.map { segment ->
                    if (segment.index == 0) segment.copy(position = endOfPart(segment, bytes)) else segment
                }
            } else {
                singleSegment(bytes, total)
            }
            if (stopRequest.get() == StopMode.CANCEL) {
                clearDownloadFiles(update)
                clearRecord()
                activeSegments = emptyList()
                _state.value = UpdateDownloadUiState.Idle
            } else {
                persistRecord(
                    UpdateDownloadRecord(
                        update = update,
                        status = UpdateDownloadRecord.STATUS_PAUSED,
                        bytesDownloaded = bytes,
                        totalBytes = total,
                        source = source,
                        segments = pausedSegments,
                    )
                )
                _state.value = UpdateDownloadUiState.Paused(
                    update = update,
                    bytesDownloaded = bytes,
                    totalBytes = total,
                    source = source,
                    segmentCount = pausedSegments.size.coerceAtLeast(1),
                )
            }
            throw e
        } catch (t: Throwable) {
            if (partFile.isFile) bytes = partFile.length()
            val message = t.message?.takeIf { it.isNotBlank() } ?: "下载失败"
            persistRecord(
                UpdateDownloadRecord(
                    update = update,
                    status = UpdateDownloadRecord.STATUS_FAILED,
                    bytesDownloaded = bytes,
                    totalBytes = total,
                    source = source,
                    corrupt = false,
                    message = message,
                    segments = if (activeSegments.size > 1) activeSegments else singleSegment(bytes, total),
                )
            )
            _state.value = UpdateDownloadUiState.Failed(
                update = update,
                message = message,
                corrupt = false,
                bytesDownloaded = bytes,
                totalBytes = total,
                source = source,
            )
        } finally {
            job = null
            activeUpdate = null
        }
    }

    private fun endOfPart(segment: UpdateSegmentState, downloaded: Long): Long {
        if (activeSegments.size != 1) return segment.position
        return (segment.start + downloaded).coerceIn(segment.start, segment.endInclusive + 1L)
    }

    private suspend fun openResponse(url: String, rangeHeader: String?): Response {
        var current = url
        repeat(MAX_REDIRECTS + 1) {
            if (!UpdateUrlPolicy.isAllowedDownloadRedirectUrl(current)) {
                throw IOException("下载地址不在允许范围")
            }
            val request = Request.Builder()
                .url(current)
                .get()
                .header("Accept-Encoding", "identity")
                .addHeader("User-Agent", "LuzzyRi update downloader")
                .apply {
                    if (rangeHeader != null) header("Range", rangeHeader)
                }
                .build()
            val response = downloadClient.newCall(request).await()
            if (response.code in 300..399 && response.code != 304) {
                val location = response.header("Location")
                response.close()
                if (location.isNullOrBlank()) throw IOException("重定向缺少 Location")
                current = UpdateUrlPolicy.resolveRedirect(current, location)
                    ?: throw IOException("重定向地址无效")
            } else {
                return response
            }
        }
        throw IOException("重定向次数过多")
    }

    private suspend fun runSegmentedDownload(
        update: UpdateDownload,
        partFile: File,
        initialBytes: Long,
    ) {
        val safeName = ReleaseMetadata.safeAssetFileName(update.name) ?: return
        val finalFile = File(updatesDir, safeName)
        val total = update.sizeBytes
        var source = update.source
        var transferRef: SegmentedTransfer? = null
        try {
            val transfer = SegmentedTransfer(
                update = update,
                partFile = partFile,
                initialSegments = activeSegments,
                totalBytes = total,
                initialSource = update.source,
                openResponse = { url, rangeHeader -> openResponse(url, rangeHeader) },
                onProgress = { bytes, totalBytes, speed, sourceUsed, segments ->
                    activeSegments = segments
                    source = sourceUsed
                    _state.value = UpdateDownloadUiState.Downloading(
                        update = update,
                        bytesDownloaded = bytes,
                        totalBytes = totalBytes,
                        speedBytesPerSecond = speed,
                        source = sourceUsed,
                        resumedFromBytes = initialBytes,
                        segmentCount = segments.size.coerceAtLeast(1),
                    )
                },
                onPersist = { bytes, totalBytes, sourceUsed, segments ->
                    activeSegments = segments
                    source = sourceUsed
                    persistRecord(
                        UpdateDownloadRecord(
                            update = update,
                            status = UpdateDownloadRecord.STATUS_DOWNLOADING,
                            bytesDownloaded = bytes,
                            totalBytes = totalBytes,
                            source = sourceUsed,
                            segments = segments,
                        )
                    )
                },
            )
            transferRef = transfer
            val result = try {
                transfer.run()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: RangeUnsupportedException) {
                // Mirror ignored Range on a multi-segment file. Reset and resume through the
                // original single-stream path which handles 200 fallback safely.
                activeSegments = singleSegment(0L, total)
                runCatching { partFile.delete() }
                runDownload(update, partFile, 0L, source)
                return
            }
            activeSegments = result.segments
            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) throw IOException("无法保存安装包")
            val finalTotal = result.total.takeIf { it > 0L } ?: finalFile.length()
            _state.value = UpdateDownloadUiState.Verifying(
                update = update,
                bytesDownloaded = finalFile.length(),
                totalBytes = finalTotal,
                source = result.source,
            )
            val verification = UpdateVerification.verify(
                file = finalFile,
                expectedSize = update.sizeBytes,
                expectedSha256 = update.sha256,
            )
            if (!verification.ok) {
                finalFile.delete()
                partFile.delete()
                clearRecord()
                val message = verification.failure ?: "安装包校验失败"
                persistRecord(
                    UpdateDownloadRecord(
                        update = update,
                        status = UpdateDownloadRecord.STATUS_FAILED,
                        bytesDownloaded = finalTotal,
                        totalBytes = finalTotal,
                        source = result.source,
                        corrupt = true,
                        message = message,
                    )
                )
                _state.value = UpdateDownloadUiState.Failed(
                    update = update,
                    message = message,
                    corrupt = true,
                    bytesDownloaded = finalTotal,
                    totalBytes = finalTotal,
                    source = result.source,
                )
                return
            }
            persistRecord(
                UpdateDownloadRecord(
                    update = update,
                    status = UpdateDownloadRecord.STATUS_COMPLETED,
                    bytesDownloaded = finalTotal,
                    totalBytes = finalTotal,
                    source = result.source,
                    filePath = finalFile.absolutePath,
                    sizeVerified = verification.sizeVerified,
                    sha256Verified = verification.sha256Verified,
                )
            )
            _state.value = UpdateDownloadUiState.Completed(
                update = update,
                filePath = finalFile.absolutePath,
                sizeBytes = finalTotal,
                sizeVerified = verification.sizeVerified,
                sha256Verified = verification.sha256Verified,
                source = result.source,
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            val pausedSegments = transferRef?.snapshotSegments()
                ?.takeIf { it.isNotEmpty() }
                ?: activeSegments
            val pausedSource = transferRef?.snapshotSource()?.takeIf { it.isNotBlank() } ?: source
            val bytes = if (pausedSegments.isNotEmpty()) {
                UpdateSegmentPlan.downloadedBytes(pausedSegments)
            } else {
                partFile.length().takeIf { it > 0L } ?: 0L
            }
            if (stopRequest.get() == StopMode.CANCEL) {
                clearDownloadFiles(update)
                clearRecord()
                activeSegments = emptyList()
                _state.value = UpdateDownloadUiState.Idle
            } else {
                activeSegments = pausedSegments
                persistRecord(
                    UpdateDownloadRecord(
                        update = update,
                        status = UpdateDownloadRecord.STATUS_PAUSED,
                        bytesDownloaded = bytes,
                        totalBytes = total,
                        source = pausedSource,
                        segments = pausedSegments,
                    )
                )
                _state.value = UpdateDownloadUiState.Paused(
                    update = update,
                    bytesDownloaded = bytes,
                    totalBytes = total,
                    source = pausedSource,
                    segmentCount = pausedSegments.size.coerceAtLeast(1),
                )
            }
            throw e
        } catch (t: Throwable) {
            val failedSegments = transferRef?.snapshotSegments()
                ?.takeIf { it.isNotEmpty() }
                ?: activeSegments
            val failedSource = transferRef?.snapshotSource()?.takeIf { it.isNotBlank() } ?: source
            val bytes = if (failedSegments.isNotEmpty()) {
                UpdateSegmentPlan.downloadedBytes(failedSegments)
            } else {
                partFile.length().takeIf { it > 0L } ?: 0L
            }
            val message = t.message?.takeIf { it.isNotBlank() } ?: "下载失败"
            persistRecord(
                UpdateDownloadRecord(
                    update = update,
                    status = UpdateDownloadRecord.STATUS_FAILED,
                    bytesDownloaded = bytes,
                    totalBytes = total,
                    source = failedSource,
                    corrupt = false,
                    message = message,
                    segments = failedSegments,
                )
            )
            _state.value = UpdateDownloadUiState.Failed(
                update = update,
                message = message,
                corrupt = false,
                bytesDownloaded = bytes,
                totalBytes = total,
                source = failedSource,
            )
        } finally {
            job = null
            activeUpdate = null
        }
    }

    private fun launchInstaller(context: Context, file: File): UpdateInstallResult {
        return try {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file,
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, APK_MIME)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                clipData = ClipData.newRawUri("apk", uri)
            }
            try {
                context.startActivity(intent)
                UpdateInstallResult.Launched
            } catch (_: ActivityNotFoundException) {
                val fallback = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
                    setDataAndType(uri, APK_MIME)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    clipData = ClipData.newRawUri("apk", uri)
                }
                context.startActivity(fallback)
                UpdateInstallResult.Launched
            }
        } catch (t: Throwable) {
            UpdateInstallResult.Failed(t.message ?: "无法调起安装器")
        }
    }

    private suspend fun restorePersistedState() = withContext(Dispatchers.IO) {
        val record = currentRecord()
        if (record == null) {
            _state.value = UpdateDownloadUiState.Idle
            return@withContext
        }
        val update = record.update
        val safeName = ReleaseMetadata.safeAssetFileName(update.name)
        if (safeName == null || !UpdateUrlPolicy.isAllowedRawDownloadUrl(update.url)) {
            clearRecord()
            _state.value = UpdateDownloadUiState.Idle
            return@withContext
        }
        val finalFile = File(updatesDir, safeName)
        val partFile = File(updatesDir, "$safeName.part")
        when (record.status) {
            UpdateDownloadRecord.STATUS_COMPLETED -> {
                if (finalFile.isFile) {
                    val verification = UpdateVerification.verify(
                        file = finalFile,
                        expectedSize = update.sizeBytes,
                        expectedSha256 = update.sha256,
                    )
                    if (verification.ok) {
                        _state.value = UpdateDownloadUiState.Completed(
                            update = update,
                            filePath = finalFile.absolutePath,
                            sizeBytes = finalFile.length(),
                            sizeVerified = verification.sizeVerified,
                            sha256Verified = verification.sha256Verified,
                            source = record.source.ifBlank { update.source },
                        )
                        return@withContext
                    }
                }
                finalFile.delete()
                clearRecord()
                _state.value = UpdateDownloadUiState.Idle
            }
            UpdateDownloadRecord.STATUS_FAILED -> {
                if (record.corrupt) {
                    finalFile.delete()
                    partFile.delete()
                    _state.value = UpdateDownloadUiState.Failed(
                        update = update,
                        message = record.message ?: "安装包校验失败",
                        corrupt = true,
                        bytesDownloaded = record.bytesDownloaded,
                        totalBytes = record.totalBytes,
                        source = record.source.ifBlank { update.source },
                    )
                } else if (partFile.isFile && partFile.length() > 0L) {
                    _state.value = UpdateDownloadUiState.Paused(
                        update = update,
                        bytesDownloaded = restoredBytes(record, partFile, update),
                        totalBytes = record.totalBytes.takeIf { it > 0L } ?: update.sizeBytes,
                        source = record.source.ifBlank { update.source },
                        segmentCount = record.segments.orEmpty().size.coerceAtLeast(1),
                    )
                } else {
                    _state.value = UpdateDownloadUiState.Failed(
                        update = update,
                        message = record.message ?: "下载失败",
                        corrupt = false,
                        bytesDownloaded = record.bytesDownloaded,
                        totalBytes = record.totalBytes,
                        source = record.source.ifBlank { update.source },
                    )
                }
            }
            UpdateDownloadRecord.STATUS_DOWNLOADING,
            UpdateDownloadRecord.STATUS_PAUSED,
            UpdateDownloadRecord.STATUS_VERIFYING,
            -> {
                if (partFile.isFile && partFile.length() > 0L) {
                    _state.value = UpdateDownloadUiState.Paused(
                        update = update,
                        bytesDownloaded = restoredBytes(record, partFile, update),
                        totalBytes = record.totalBytes.takeIf { it > 0L } ?: update.sizeBytes,
                        source = record.source.ifBlank { update.source },
                        segmentCount = record.segments.orEmpty().size.coerceAtLeast(1),
                    )
                } else if (finalFile.isFile) {
                    val verification = UpdateVerification.verify(
                        file = finalFile,
                        expectedSize = update.sizeBytes,
                        expectedSha256 = update.sha256,
                    )
                    if (verification.ok) {
                        _state.value = UpdateDownloadUiState.Completed(
                            update = update,
                            filePath = finalFile.absolutePath,
                            sizeBytes = finalFile.length(),
                            sizeVerified = verification.sizeVerified,
                            sha256Verified = verification.sha256Verified,
                            source = record.source.ifBlank { update.source },
                        )
                    } else {
                        finalFile.delete()
                        clearRecord()
                        _state.value = UpdateDownloadUiState.Idle
                    }
                } else {
                    clearRecord()
                    _state.value = UpdateDownloadUiState.Idle
                }
            }
        }
    }

    private fun currentRecord(): UpdateDownloadRecord? =
        UpdateStateCodec.decodeDownload(
            preferences.getString(UpdateStateStore.KEY_DOWNLOAD, null)
        )

    private fun persistRecord(record: UpdateDownloadRecord) {
        preferences.edit()
            .putString(
                UpdateStateStore.KEY_DOWNLOAD,
                UpdateStateCodec.encodeDownload(
                    record.copy(updatedAtEpochMillis = System.currentTimeMillis())
                ),
            )
            .apply()
    }

    private fun clearRecord() {
        preferences.edit().remove(UpdateStateStore.KEY_DOWNLOAD).apply()
    }

    private fun finalFile(update: UpdateDownload): File =
        File(updatesDir, ReleaseMetadata.safeAssetFileName(update.name) ?: update.name)

    private fun partFile(update: UpdateDownload): File =
        File(updatesDir, "${ReleaseMetadata.safeAssetFileName(update.name) ?: update.name}.part")

    private fun clearDownloadFiles(update: UpdateDownload?) {
        if (update == null) return
        val safeName = ReleaseMetadata.safeAssetFileName(update.name) ?: return
        File(updatesDir, safeName).delete()
        File(updatesDir, "$safeName.part").delete()
    }

    private fun truncate(file: File) {
        file.parentFile?.mkdirs()
        FileOutputStream(file, false).use { }
    }

    private fun restoredBytes(
        record: UpdateDownloadRecord,
        partFile: File,
        update: UpdateDownload,
    ): Long {
        val total = record.totalBytes.takeIf { it > 0L } ?: update.sizeBytes
        val segments = record.segments.orEmpty()
        if (segments.isNotEmpty() && total > 0L && partFile.length() == total) {
            val valid = segments.all {
                it.start in 0..it.endInclusive &&
                    it.endInclusive < total &&
                    it.position in it.start..(it.endInclusive + 1L)
            } && UpdateSegmentPlan.mergeSegments(
                segments.map { it.copy(position = it.endInclusive + 1L) },
                total,
            )
            if (valid) return UpdateSegmentPlan.downloadedBytes(segments)
        }
        return partFile.length().takeIf { it > 0L } ?: record.bytesDownloaded
    }

    private companion object {
        const val UPDATE_PREFS_NAME = "luzzy_update_state"
        const val UPDATES_DIR = "updates"
        const val APK_MIME = "application/vnd.android.package-archive"
        const val CONNECT_TIMEOUT_SECONDS = 15L
        const val READ_TIMEOUT_SECONDS = 30L
        const val MAX_REDIRECTS = 5
        const val BUFFER_SIZE = 64 * 1024
        const val PROGRESS_INTERVAL_MILLIS = 200L
        const val PERSIST_INTERVAL_MILLIS = 2_000L
    }
}
