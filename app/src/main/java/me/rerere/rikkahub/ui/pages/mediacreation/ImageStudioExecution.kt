package me.rerere.rikkahub.ui.pages.mediacreation

import android.app.Application
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.mediagen.model.MediaGenerationModel
import me.rerere.mediagen.model.MediaGenerationOutput
import me.rerere.mediagen.model.MediaGenerationStatus
import me.rerere.mediagen.model.MediaGenerationTask
import me.rerere.mediagen.model.MediaKind
import me.rerere.mediagen.provider.MediaGenerationManager
import me.rerere.mediagen.provider.MediaGenerationProviderSetting
import me.rerere.mediagen.provider.capabilities
import me.rerere.mediagen.provider.providers.MediaGenerationApiException
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.files.MediaCreationFiles
import me.rerere.rikkahub.data.model.MediaCreationAsset
import me.rerere.rikkahub.data.model.MediaCreationOutput
import me.rerere.rikkahub.data.model.MediaCreationParams
import me.rerere.rikkahub.data.model.MediaCreationRecord
import me.rerere.rikkahub.data.model.MediaCreationStatus
import me.rerere.rikkahub.data.model.buildMediaGenerationRequest
import me.rerere.rikkahub.data.model.deriveMediaCreationTitle
import me.rerere.rikkahub.data.model.supportedBy
import me.rerere.rikkahub.data.repository.MediaCreationRepository
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Headers.Companion.toHeaders
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.uuid.Uuid
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.time.Duration.Companion.seconds

object ImageStudioJobHub {
    private val _changes = MutableSharedFlow<Unit>(extraBufferCapacity = 64)
    val changes: SharedFlow<Unit> = _changes.asSharedFlow()

    fun notifyChanged() {
        _changes.tryEmit(Unit)
    }
}

/**
 * Runs image generations through [MediaGenerationManager], persists progress with
 * [MediaCreationRepository], and keeps the produced files in the existing media-creation storage.
 */
class ImageStudioExecution(
    private val context: Application,
    private val appScope: AppScope,
    private val settingsStore: SettingsStore,
    private val repository: MediaCreationRepository,
    private val manager: MediaGenerationManager,
    private val httpClient: OkHttpClient,
) {
    suspend fun submit(
        sessionId: Uuid,
        option: ImageStudioModelOption,
        prompt: String,
        params: MediaCreationParams,
        assets: List<MediaCreationAsset>,
    ): MediaCreationRecord {
        val capabilities = option.capabilities
        val supportedAssets = assets.supportedBy(capabilities)
        val supportedParams = ImageStudioParameterPolicy.sanitizeParams(option, params)
        val recordId = Uuid.random()
        val copiedInputs = copyInputs(sessionId, recordId, supportedAssets)
        val record = MediaCreationRecord(
            id = recordId,
            sessionId = sessionId,
            nodeId = Uuid.random(),
            providerId = option.provider.id,
            providerName = option.providerLabel,
            modelId = option.model.modelId,
            kind = MediaKind.IMAGE,
            prompt = prompt.trim(),
            params = supportedParams,
            inputs = copiedInputs,
            status = MediaCreationStatus.PREPARING,
        )
        val job = register(record.id)
            ?: error(context.getString(R.string.media_creation_error_task_exists))
        try {
            repository.insertRecord(record)
            repository.updateSession(sessionId) { session ->
                session.copy(
                    title = session.title.ifBlank { deriveMediaCreationTitle(record.prompt) },
                    updateAt = Instant.now(),
                )
            }
        } catch (error: Throwable) {
            jobs.remove(record.id, job)
            job.cancel()
            withContext(Dispatchers.IO) { repository.recordDir(sessionId, record.id).deleteRecursively() }
            throw error
        }
        ImageStudioJobHub.notifyChanged()
        job.start()
        return record
    }

    suspend fun retry(recordId: Uuid) {
        val current = repository.getRecord(recordId) ?: return
        if (current.status.isActive || jobs.containsKey(recordId)) return
        val job = register(recordId) ?: return
        var started = false
        try {
            val updated = repository.updateRecord(recordId) { record ->
                if (record.status.isActive) {
                    record
                } else {
                    record.copy(
                        status = if (record.taskId != null) MediaCreationStatus.RUNNING else MediaCreationStatus.PREPARING,
                        error = null,
                        outputs = emptyList(),
                    )
                }
            }
            if (updated != null && updated.status.isActive) {
                job.start()
                started = true
            }
        } finally {
            if (!started) {
                jobs.remove(recordId, job)
                job.cancel()
            }
        }
        ImageStudioJobHub.notifyChanged()
    }

    suspend fun cancel(recordId: Uuid) {
        jobs.remove(recordId)?.cancel()
        repository.updateRecord(recordId) { record ->
            if (record.status.isActive) {
                record.copy(status = MediaCreationStatus.CANCELLED, error = null)
            } else {
                record
            }
        }
        ImageStudioJobHub.notifyChanged()
    }

    fun resumePending(sessionId: Uuid) {
        appScope.launch {
            runCatching {
                repository.getActiveRecords()
                    .filter { it.sessionId == sessionId && it.kind == MediaKind.IMAGE }
                    .forEach { record ->
                        if (jobs.containsKey(record.id)) return@forEach
                        if (record.taskId != null) {
                            register(record.id)?.start()
                        } else {
                            repository.updateRecord(record.id) {
                                if (it.status.isActive) {
                                    it.copy(
                                        status = MediaCreationStatus.FAILED,
                                        error = context.getString(R.string.media_creation_error_interrupted),
                                    )
                                } else {
                                    it
                                }
                            }
                        }
                    }
            }.onFailure { Log.e(TAG, "resumePending failed", it) }
            ImageStudioJobHub.notifyChanged()
        }
    }

    private fun register(recordId: Uuid): Job? {
        val job = appScope.launch(start = CoroutineStart.LAZY) {
            try {
                run(recordId)
            } finally {
                jobs.remove(recordId, coroutineContext.job)
                ImageStudioJobHub.notifyChanged()
            }
        }
        if (jobs.putIfAbsent(recordId, job) != null) {
            job.cancel()
            return null
        }
        return job
    }

    private suspend fun run(recordId: Uuid) {
        try {
            generate(recordId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            Log.e(TAG, "Image studio generation $recordId failed", error)
            repository.updateRecord(recordId) { record ->
                if (record.status.isActive) {
                    record.copy(status = MediaCreationStatus.FAILED, error = error.toDisplayMessage())
                } else {
                    record
                }
            }
        }
    }

    private suspend fun generate(recordId: Uuid) {
        val record = repository.getRecord(recordId) ?: return
        val setting = settingsStore.awaitLoaded().mediaGenerationProviders
            .firstOrNull { it.id == record.providerId }
            ?: error(context.getString(R.string.media_creation_error_provider_deleted, record.providerName))
        val capabilities = setting.capabilities(record.kind)
            ?: error(context.getString(R.string.media_creation_error_kind_unsupported, setting.name))
        val model = setting.models.firstOrNull { it.kind == record.kind && it.modelId == record.modelId }
            ?: MediaGenerationModel(modelId = record.modelId, kind = record.kind)
        val inputUrls = record.inputs.map { asset ->
            val file = repository.resolve(asset.path)
            check(file.isFile) { context.getString(R.string.media_creation_error_asset_missing) }
            file.absolutePath
        }
        val request = buildMediaGenerationRequest(
            prompt = record.prompt,
            params = record.params,
            assets = record.inputs,
            inputUrls = inputUrls,
            capabilities = capabilities,
        )
        val flow = if (record.taskId != null) {
            manager.watch(setting, model, record.taskId, interval = POLL_INTERVAL)
        } else {
            repository.updateRecord(recordId) { it.copy(status = MediaCreationStatus.RUNNING, error = null) }
            ImageStudioJobHub.notifyChanged()
            manager.generate(setting, model, request, interval = POLL_INTERVAL)
        }
        val task = awaitTerminal(flow, recordId)
        currentCoroutineContext().ensureActive()
        if (task.status != MediaGenerationStatus.SUCCEEDED) {
            repository.updateRecord(recordId) { current ->
                current.copy(
                    status = if (task.status == MediaGenerationStatus.CANCELLED) {
                        MediaCreationStatus.CANCELLED
                    } else {
                        MediaCreationStatus.FAILED
                    },
                    taskId = null,
                    error = task.failureMessage(context),
                )
            }
            ImageStudioJobHub.notifyChanged()
            return
        }
        repository.updateRecord(recordId) {
            it.copy(status = MediaCreationStatus.DOWNLOADING, error = null)
        }
        ImageStudioJobHub.notifyChanged()
        val outputs = downloadOutputs(setting, record, task.outputs)
        repository.updateRecord(recordId) { current ->
            if (outputs.isEmpty()) {
                current.copy(
                    status = MediaCreationStatus.FAILED,
                    taskId = null,
                    error = current.error ?: context.getString(R.string.media_creation_error_no_output),
                )
            } else {
                current.copy(
                    status = MediaCreationStatus.SUCCEEDED,
                    taskId = null,
                    outputs = outputs,
                    error = null,
                )
            }
        }
        ImageStudioJobHub.notifyChanged()
    }

    private suspend fun awaitTerminal(
        flow: Flow<MediaGenerationTask>,
        recordId: Uuid,
    ): MediaGenerationTask {
        var terminal: MediaGenerationTask? = null
        flow.collect { task ->
            if (task.isTerminal) {
                terminal = task
            } else {
                repository.updateRecord(recordId) { record ->
                    record.copy(
                        taskId = task.id,
                        status = task.status.toRecordStatus(),
                        error = null,
                    )
                }
                ImageStudioJobHub.notifyChanged()
            }
        }
        return terminal ?: error(context.getString(R.string.media_creation_error_no_output))
    }

    private suspend fun copyInputs(
        sessionId: Uuid,
        recordId: Uuid,
        assets: List<MediaCreationAsset>,
    ): List<MediaCreationAsset> = withContext(Dispatchers.IO) {
        if (assets.isEmpty()) return@withContext emptyList()
        val dir = repository.recordDir(sessionId, recordId)
        try {
            dir.mkdirs()
            assets.mapIndexed { index, asset ->
                val source = repository.resolve(asset.path)
                check(source.isFile) { context.getString(R.string.media_creation_error_asset_missing) }
                val extension = source.extension.takeIf(String::isNotBlank) ?: "bin"
                val target = File(dir, "in_$index.$extension")
                source.copyTo(target, overwrite = true)
                asset.copy(path = repository.relativePath(target))
            }
        } catch (error: Throwable) {
            dir.deleteRecursively()
            throw error
        }
    }

    private suspend fun downloadOutputs(
        setting: MediaGenerationProviderSetting,
        record: MediaCreationRecord,
        outputs: List<MediaGenerationOutput>,
    ): List<MediaCreationOutput> = withContext(Dispatchers.IO) {
        val dir = repository.recordDir(record.sessionId, record.id).apply { mkdirs() }
        dir.listFiles { file -> file.name.startsWith(OUTPUT_PREFIX) }?.forEach { it.delete() }
        val saved = mutableListOf<MediaCreationOutput>()
        var firstError: Throwable? = null
        outputs.forEachIndexed { index, output ->
            if (output.mimeType.startsWith("video/")) return@forEachIndexed
            try {
                val extension = output.fileExtension()
                val target = File(dir, "$OUTPUT_PREFIX$index.$extension")
                val data = output.data
                val url = output.url
                when {
                    data != null -> {
                        check(data.size.toLong() <= MAX_OUTPUT_BYTES) {
                            context.getString(R.string.media_creation_error_save_failed)
                        }
                        target.writeBytes(data)
                    }

                    url != null -> download(setting, url, target)
                    else -> return@forEachIndexed
                }
                val info = MediaCreationFiles.imageInfo(target)
                val mimeType = output.mimeType.takeIf { it.startsWith("image/") }
                    ?: mimeTypeForExtension(extension)
                saved += MediaCreationOutput(
                    path = repository.relativePath(target),
                    mimeType = mimeType,
                    width = info?.width,
                    height = info?.height,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                Log.w(TAG, "Failed to save output ${record.id}/$index", error)
                if (firstError == null) firstError = error
            }
        }
        if (saved.isEmpty()) firstError?.let { throw it }
        saved
    }

    private suspend fun download(
        setting: MediaGenerationProviderSetting,
        url: String,
        target: File,
    ) {
        val httpUrl = url.toHttpUrlOrNull() ?: error(context.getString(R.string.media_creation_error_save_failed))
        require(httpUrl.scheme == "https" || httpUrl.scheme == "http") {
            context.getString(R.string.media_creation_error_save_failed)
        }
        val request = Request.Builder()
            .url(httpUrl)
            .headers(setting.downloadHeaders(url).toHeaders())
            .build()
        var lastError: Throwable? = null
        repeat(DOWNLOAD_ATTEMPTS) { attempt ->
            currentCoroutineContext().ensureActive()
            try {
                downloadOnce(request, target)
                return
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                lastError = error
                Log.w(TAG, "Download attempt ${attempt + 1}/$DOWNLOAD_ATTEMPTS failed", error)
                if (attempt + 1 < DOWNLOAD_ATTEMPTS) delay(DOWNLOAD_RETRY_DELAY)
            }
        }
        throw lastError ?: IOException(context.getString(R.string.media_creation_error_save_failed))
    }

    private suspend fun downloadOnce(request: Request, target: File) {
        val partial = File(target.parentFile, target.name + MediaCreationFiles.PARTIAL_SUFFIX)
        try {
            val response = httpClient.newCall(request).awaitCancellable()
            response.use { result ->
                check(result.isSuccessful) {
                    context.getString(R.string.media_creation_error_download_failed, result.code)
                }
                val body = result.body
                check(body.contentLength() <= MAX_OUTPUT_BYTES) {
                    context.getString(R.string.media_creation_error_save_failed)
                }
                partial.parentFile?.mkdirs()
                partial.outputStream().use { output ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        var total = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            check(total <= MAX_OUTPUT_BYTES) {
                                context.getString(R.string.media_creation_error_save_failed)
                            }
                            output.write(buffer, 0, count)
                        }
                    }
                }
            }
            check(partial.renameTo(target)) { context.getString(R.string.media_creation_error_save_failed) }
        } finally {
            partial.delete()
        }
    }

    companion object {
        private const val TAG = "ImageStudioExecution"
        private const val OUTPUT_PREFIX = "out_"
        private const val DOWNLOAD_ATTEMPTS = 3
        private const val MAX_OUTPUT_BYTES = 64L * 1024 * 1024
        private val POLL_INTERVAL = 4.seconds
        private val DOWNLOAD_RETRY_DELAY = 1.seconds
        private val jobs = ConcurrentHashMap<Uuid, Job>()
    }
}

private suspend fun Call.awaitCancellable(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            if (continuation.isActive) {
                continuation.resume(response)
            } else {
                response.close()
            }
        }
    })
}

private fun MediaGenerationStatus.toRecordStatus(): MediaCreationStatus = when (this) {
    MediaGenerationStatus.QUEUED -> MediaCreationStatus.QUEUED
    MediaGenerationStatus.RUNNING -> MediaCreationStatus.RUNNING
    MediaGenerationStatus.SUCCEEDED -> MediaCreationStatus.DOWNLOADING
    MediaGenerationStatus.FAILED -> MediaCreationStatus.FAILED
    MediaGenerationStatus.CANCELLED -> MediaCreationStatus.CANCELLED
    MediaGenerationStatus.EXPIRED -> MediaCreationStatus.FAILED
    MediaGenerationStatus.UNKNOWN -> MediaCreationStatus.RUNNING
}

private fun MediaGenerationTask.failureMessage(context: Application): String {
    val reason = error?.let { error ->
        listOfNotNull(
            error.code?.takeIf(String::isNotBlank),
            error.message.takeIf(String::isNotBlank),
        ).joinToString(" · ")
    }
    return reason?.takeIf(String::isNotBlank) ?: when (status) {
        MediaGenerationStatus.CANCELLED -> context.getString(R.string.media_creation_error_cancelled_remotely)
        MediaGenerationStatus.EXPIRED -> context.getString(R.string.media_creation_error_expired)
        else -> context.getString(R.string.media_creation_status_failed)
    }
}

private fun Throwable.toDisplayMessage(): String = when (this) {
    is MediaGenerationApiException -> listOfNotNull(
        "HTTP $statusCode",
        code?.takeIf(String::isNotBlank),
        message.takeIf(String::isNotBlank),
    ).joinToString(" · ")

    else -> message?.takeIf(String::isNotBlank) ?: javaClass.simpleName
}

private fun MediaGenerationOutput.fileExtension(): String = when (mimeType.lowercase()) {
    "image/png" -> "png"
    "image/jpeg", "image/jpg" -> "jpg"
    "image/webp" -> "webp"
    "image/gif" -> "gif"
    "image/svg+xml" -> "svg"
    else -> url
        ?.substringBefore('?')
        ?.substringAfterLast('/')
        ?.substringAfterLast('.', "")
        ?.takeIf { it.length in 2..5 }
        ?: "png"
}

private fun mimeTypeForExtension(extension: String): String = when (extension.lowercase()) {
    "png" -> "image/png"
    "jpg", "jpeg" -> "image/jpeg"
    "webp" -> "image/webp"
    "gif" -> "image/gif"
    "svg" -> "image/svg+xml"
    else -> "image/png"
}
