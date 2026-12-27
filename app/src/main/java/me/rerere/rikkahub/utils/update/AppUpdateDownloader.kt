package me.rerere.rikkahub.utils.update

import me.rerere.rikkahub.service.UpdateDownloadForegroundService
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
import kotlinx.coroutines.async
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

internal val UpdateDownloadUiState.downloadOrNull: UpdateDownload?
    get() = when (this) {
        is UpdateDownloadUiState.Downloading -> update
        is UpdateDownloadUiState.Paused -> update
        is UpdateDownloadUiState.Verifying -> update
        is UpdateDownloadUiState.Completed -> update
        is UpdateDownloadUiState.Failed -> update
        UpdateDownloadUiState.Idle, UpdateDownloadUiState.Restoring -> null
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

/**
 * 应用内 APK 下载与安装。
 *
 * - 只接受 [UpdateUrlPolicy] 白名单内的地址；每跳重定向都校验。
 * - 使用 `.part` + HTTP Range 断点续传，进度/元数据存专用 SharedPreferences。
 * - 流式写文件，完成后校验大小和 SHA-256；校验失败删除坏包且不调起安装器。
 */
class AppUpdateDownloader internal constructor(
    context: Context,
    client: OkHttpClient,
    private val scope: CoroutineScope,
    private val startForeground: (Context) -> Boolean,
    private val dismissNotification: (Context) -> Unit,
) {
    constructor(context: Context, client: OkHttpClient, scope: CoroutineScope) : this(
        context, client, scope,
        { UpdateDownloadForegroundService.sync(it) },
        { UpdateDownloadForegroundService.dismiss(it) },
    )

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

    private val restored = scope.async(Dispatchers.IO) { restorePersistedState() }

    // Notification actions may cold-start the process. Wait for the persisted record before
    // deciding what to resume or delete, including when the service is the first entry point.
    private fun command(block: suspend () -> Unit): Job = scope.launch(Dispatchers.IO) {
        restored.await()
        lifecycleMutex.withLock { block() }
    }

    fun start(update: UpdateDownload) {
        command { startInternal(update, restart = false, resumeFailed = false) }
    }

    fun restart(update: UpdateDownload) {
        command { startInternal(update, restart = true, resumeFailed = true) }
    }

    fun retry(update: UpdateDownload) {
        command {
            val corrupt = (_state.value as? UpdateDownloadUiState.Failed)?.corrupt == true
            startInternal(update, restart = corrupt, resumeFailed = true)
        }
    }

    fun pause() { pauseFromNotification() }

    fun pauseFromNotification(): Job = command {
        if (_state.value is UpdateDownloadUiState.Downloading) stopActive(StopMode.PAUSE)
    }

    fun resumeFromNotification(): Job = command {
        when (val current = _state.value) {
            is UpdateDownloadUiState.Paused -> startInternal(current.update, false, true)
            is UpdateDownloadUiState.Failed -> startInternal(current.update, current.corrupt, true)
            else -> Unit
        }
    }

    fun cancel() { cancelFromNotification() }

    fun cancelFromNotification(): Job = command {
        stopActive(StopMode.CANCEL)
        clearDownloadFiles(currentRecord()?.update ?: activeUpdate)
        clearRecord()
        activeSegments = emptyList()
        activeUpdate = null
        _state.value = UpdateDownloadUiState.Idle
        // Paused/failed notifications are detached from the stopped service.
        dismissNotification(appContext)
    }

    private suspend fun stopActive(mode: StopMode) {
        val running = job ?: return
        stopRequest.set(mode)
        try {
            running.cancelAndJoin()
            job = null
            // A lazy worker cancelled before it first runs cannot execute its catch block.
            val current = _state.value as? UpdateDownloadUiState.Downloading
            if (current != null && mode == StopMode.PAUSE) {
                currentRecord()?.let { persistRecord(it.copy(status = UpdateDownloadRecord.STATUS_PAUSED)) }
                _state.value = UpdateDownloadUiState.Paused(
                    update = current.update,
                    bytesDownloaded = current.bytesDownloaded,
                    totalBytes = current.totalBytes,
                    source = current.source,
                    segmentCount = current.segmentCount,
                )
            }
        } finally {
            stopRequest.set(StopMode.NONE)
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
        val metadataError = UpdateVerification.metadataError(update.sizeBytes, update.sha256)
        if (metadataError != null) {
            _state.value = UpdateDownloadUiState.Failed(
                update = update,
                message = metadataError,
                corrupt = true,
                bytesDownloaded = 0L,
                totalBytes = update.sizeBytes,
                source = update.source,
            )
            return
        }

        if (job?.isActive == true) {
            if (activeUpdate?.sameAsset(update) == true &&
                (_state.value is UpdateDownloadUiState.Downloading || _state.value is UpdateDownloadUiState.Verifying)
            ) return
            stopActive(StopMode.CANCEL)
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
            single != null && (part.isFile || (!part.exists() && single.position == 0L)) && partLength <= totalBytes ->
                listOf(single.copy(position = partLength))
            validSegments.size > 1 && part.isFile && partLength == totalBytes && validSegments.any { it.downloaded > 0L } ->
                validSegments
            existingRecord != null && part.isFile && existingSegments.isEmpty() && partLength in 1L..totalBytes ->
                listOf(UpdateSegmentState(0, 0L, totalBytes - 1L, position = partLength.coerceIn(0L, totalBytes)))
            else -> {
                if (part.isFile) part.delete()
                UpdateSegmentPlan.plan(totalBytes, if (totalBytes >= 128L * 1024 * 1024) 8 else 4) ?: listOf(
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
        if (!startForeground(appContext)) {
            val message = "无法启动后台下载服务，请返回应用重试"
            currentRecord()?.let { persistRecord(it.copy(status = UpdateDownloadRecord.STATUS_FAILED, message = message)) }
            _state.value = UpdateDownloadUiState.Failed(
                update = update, message = message, corrupt = false, bytesDownloaded = startBytes,
                totalBytes = totalBytes, source = update.source,
            )
            return
        }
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
        UpdateSegmentPlan.mergeSegments(saved, totalBytes)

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
                    var responseComplete = false
                    withResponse(url, UpdateResumeProtocol.rangeHeader(bytes)) { resp ->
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
                            if (resp.code == 206 && (contentRange?.start != bytes ||
                                    (total > 0L && (contentRange.total != total || contentRange.end != total - 1L)))
                            ) throw IOException("镜像 Content-Range 与续传位置不匹配")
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
                                            if (total > 0L && bytes + read > total) throw IOException("下载超出安装包大小")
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
                    currentCoroutineContext().ensureActive()
                    if (total > 0L && partFile.length() != total) throw IOException("安装包传输提前中断")
                    completed = true
                    break
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    currentCoroutineContext().ensureActive()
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
            val pausedSegments = singleSegment(bytes, total)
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
                    segments = singleSegment(bytes, total),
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
        }
    }

    private suspend fun withResponse(
        url: String,
        rangeHeader: String?,
        consume: suspend (Response) -> Unit,
    ) {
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
            var redirect: String? = null
            downloadClient.newCall(request).consumeUpdateResponse { response ->
                if (response.code in 300..399 && response.code != 304) {
                    val location = response.header("Location")?.takeIf { it.isNotBlank() }
                        ?: throw IOException("重定向缺少 Location")
                    redirect = UpdateUrlPolicy.resolveRedirect(current, location)
                        ?: throw IOException("重定向地址无效")
                } else {
                    consume(response)
                }
            }
            current = redirect ?: return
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
                withResponse = ::withResponse,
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
                transferRef = null
                activeSegments = singleSegment(0L, total)
                truncate(partFile)
                currentRecord()?.let { persistRecord(it.copy(bytesDownloaded = 0L, segments = activeSegments)) }
                runDownload(update, partFile, 0L, source)
                return
            }
            currentCoroutineContext().ensureActive()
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
                } else if (canRestartEmptyTransfer(record, partFile)) {
                    // No body byte yet. A notification may be the first command after process death.
                    _state.value = UpdateDownloadUiState.Paused(
                        update = update,
                        bytesDownloaded = 0L,
                        totalBytes = record.totalBytes.takeIf { it > 0L } ?: update.sizeBytes,
                        source = record.source.ifBlank { update.source },
                        segmentCount = record.segments.orEmpty().size.coerceAtLeast(1),
                    )
                } else {
                    clearRecord()
                    _state.value = UpdateDownloadUiState.Idle
                }
            }
        }
    }

    private fun canRestartEmptyTransfer(record: UpdateDownloadRecord, part: File): Boolean {
        if (record.status == UpdateDownloadRecord.STATUS_VERIFYING || record.corrupt ||
            record.bytesDownloaded != 0L || (part.exists() && (!part.isFile || part.length() != 0L))
        ) return false
        val expected = record.update.sizeBytes
        if (record.totalBytes < 0L || expected < 0L ||
            (expected > 0L && record.totalBytes > 0L && expected != record.totalBytes)
        ) return false
        val segments = record.segments.orEmpty()
        return segments.isEmpty() || (savedSegmentsValid(segments, maxOf(record.totalBytes, expected)) &&
            segments.all { it.position == it.start })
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
        if (segments.size > 1) {
            return if (partFile.length() == total && savedSegmentsValid(segments, total)) {
                UpdateSegmentPlan.downloadedBytes(segments)
            } else 0L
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
