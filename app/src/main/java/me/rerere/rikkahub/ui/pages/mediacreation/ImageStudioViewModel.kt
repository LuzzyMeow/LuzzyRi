package me.rerere.rikkahub.ui.pages.mediacreation

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.mediagen.model.ImageRole
import me.rerere.mediagen.model.MediaKind
import me.rerere.mediagen.provider.MediaGenerationManager
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.files.MediaCreationFiles
import me.rerere.rikkahub.data.model.MediaCreationAsset
import me.rerere.rikkahub.data.model.MediaCreationAssetType
import me.rerere.rikkahub.data.model.MediaCreationDraft
import me.rerere.rikkahub.data.model.MediaCreationOutput
import me.rerere.rikkahub.data.model.MediaCreationParams
import me.rerere.rikkahub.data.model.MediaCreationRecord
import me.rerere.rikkahub.data.model.MediaCreationStatus
import me.rerere.rikkahub.data.repository.MediaCreationRepository
import okhttp3.OkHttpClient
import java.io.File
import kotlin.uuid.Uuid

enum class ImageStudioBlockingReason {
    NO_MODEL,
    SUBMITTING,
    GENERATING,
    IMPORTING_REFERENCE,
    MISSING_PROMPT,
    UNSUPPORTED_REFERENCE,
    MISSING_REFERENCE,
}

data class ImageStudioUiState(
    val isLoading: Boolean = true,
    val isSubmitting: Boolean = false,
    val sessionId: Uuid? = null,
    val draft: MediaCreationDraft = MediaCreationDraft(),
    val models: List<ImageStudioModelOption> = emptyList(),
    val selectedModel: ImageStudioModelOption? = null,
    val records: List<MediaCreationRecord> = emptyList(),
    val focusedRecordId: Uuid? = null,
    val focusedOutputIndex: Int = 0,
    val mode: ImageStudioMode = ImageStudioMode.TEXT_TO_IMAGE,
    val isImportingReference: Boolean = false,
) {
    val focusedRecord: MediaCreationRecord?
        get() = ImageStudioRecordUtils.focusedRecord(records, focusedRecordId)

    val activeRecord: MediaCreationRecord?
        get() = ImageStudioRecordUtils.activeRecord(records)

    val focusedOutput: MediaCreationOutput?
        get() = ImageStudioRecordUtils.focusedOutput(focusedRecord, focusedOutputIndex)

    val artworks: List<ImageStudioArtwork>
        get() = ImageStudioRecordUtils.artworksNewestFirst(records)

    val isGenerating: Boolean
        get() = activeRecord != null

    val referenceAsset: MediaCreationAsset?
        get() = draft.assets.firstOrNull { it.type == MediaCreationAssetType.IMAGE }

    val supportsReference: Boolean
        get() = selectedModel?.supportsReference == true

    val supportsServerPromptEnhancement: Boolean
        get() = selectedModel?.supportsServerPromptEnhancement == true

    val detailApplied: Boolean
        get() = ImagePromptEnhancer.isDetailApplied(draft.prompt)

    val lightingApplied: Boolean
        get() = ImagePromptEnhancer.isLightingApplied(draft.prompt)

    val blockingReason: ImageStudioBlockingReason?
        get() = when {
            selectedModel == null -> ImageStudioBlockingReason.NO_MODEL
            isSubmitting -> ImageStudioBlockingReason.SUBMITTING
            isGenerating -> ImageStudioBlockingReason.GENERATING
            isImportingReference -> ImageStudioBlockingReason.IMPORTING_REFERENCE
            draft.prompt.isBlank() -> ImageStudioBlockingReason.MISSING_PROMPT
            mode == ImageStudioMode.IMAGE_EDIT && !supportsReference -> ImageStudioBlockingReason.UNSUPPORTED_REFERENCE
            mode == ImageStudioMode.IMAGE_EDIT && referenceAsset == null -> ImageStudioBlockingReason.MISSING_REFERENCE
            else -> null
        }

    val canGenerate: Boolean
        get() = blockingReason == null
}

class ImageStudioViewModel(
    private val context: Application,
    private val settingsStore: SettingsStore,
    private val repository: MediaCreationRepository,
    private val appScope: AppScope,
    manager: MediaGenerationManager,
    httpClient: OkHttpClient,
) : ViewModel() {
    private val execution = ImageStudioExecution(
        context = context,
        appScope = appScope,
        settingsStore = settingsStore,
        repository = repository,
        manager = manager,
        httpClient = httpClient,
    )

    private val _state = MutableStateFlow(ImageStudioUiState())
    val state: StateFlow<ImageStudioUiState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events: SharedFlow<String> = _events.asSharedFlow()

    private var draftSaveJob: Job? = null

    init {
        viewModelScope.launch {
            runCatching {
                val settings = settingsStore.awaitLoaded()
                val session = resolveStudioSession()
                val originalDraft = session.draft
                val records = ImageStudioRecordUtils.newestFirst(repository.getSelectedRecordsOfSession(session.id))
                val models = ImageStudioModelCatalog.configuredImageModels(settings)
                val (draft, selected) = ImageStudioModelCatalog.reconcileDraft(originalDraft, models)
                val initial = ImageStudioUiState(
                    isLoading = false,
                    sessionId = session.id,
                    draft = draft,
                    models = models,
                    selectedModel = selected,
                    records = records,
                    focusedRecordId = ImageStudioRecordUtils.focusedRecord(records, null)?.id,
                    focusedOutputIndex = 0,
                    mode = if (draft.assets.isNotEmpty() && selected?.supportsReference == true) {
                        ImageStudioMode.IMAGE_EDIT
                    } else {
                        ImageStudioMode.TEXT_TO_IMAGE
                    },
                )
                if (draft != originalDraft) repository.saveDraft(session.id, draft)
                initial to session.id
            }.onSuccess { (initial, sessionId) ->
                _state.value = initial
                execution.resumePending(sessionId)
                viewModelScope.launch {
                    settingsStore.settingsFlow.collect { applySettings(it) }
                }
                viewModelScope.launch {
                    ImageStudioJobHub.changes.collect { reloadRecords() }
                }
            }.onFailure { error ->
                if (error is CancellationException) throw error
                Log.e(TAG, "Unable to initialise image studio", error)
                _state.update { it.copy(isLoading = false) }
                _events.tryEmit(context.getString(R.string.image_studio_init_failed))
            }
        }
    }

    fun updatePrompt(prompt: String) = updateDraft { it.copy(prompt = prompt) }

    fun useSuggestion(prompt: String) = updateDraft { it.copy(prompt = prompt) }

    fun clearPrompt() = updateDraft { it.copy(prompt = "") }

    fun selectMode(mode: ImageStudioMode) {
        if (mode == ImageStudioMode.IMAGE_EDIT && _state.value.selectedModel != null && !_state.value.supportsReference) return
        _state.update { it.copy(mode = mode) }
    }

    fun selectModel(option: ImageStudioModelOption) {
        val current = _state.value
        val draft = ImageStudioModelCatalog.applyModel(current.draft, option)
        val mode = if (current.mode == ImageStudioMode.IMAGE_EDIT && !option.supportsReference) {
            ImageStudioMode.TEXT_TO_IMAGE
        } else {
            current.mode
        }
        _state.value = current.copy(selectedModel = option, draft = draft, mode = mode)
        scheduleDraftSave()
    }

    fun applyDetailEnhancement() = updateDraft { it.copy(prompt = ImagePromptEnhancer.applyDetail(it.prompt)) }

    fun removeDetailEnhancement() = updateDraft { it.copy(prompt = ImagePromptEnhancer.removeDetail(it.prompt)) }

    fun toggleLightingPreset() = updateDraft { it.copy(prompt = ImagePromptEnhancer.toggleLighting(it.prompt)) }

    fun setResolution(resolution: String?) {
        val option = _state.value.selectedModel ?: return
        updateDraft { it.copy(params = ImageStudioParameterPolicy.selectResolution(option, it.params, resolution)) }
    }

    fun setAspectRatio(aspectRatio: String?) {
        val option = _state.value.selectedModel ?: return
        updateDraft { it.copy(params = ImageStudioParameterPolicy.selectAspectRatio(option, it.params, aspectRatio)) }
    }

    fun setCount(count: Int?) {
        val option = _state.value.selectedModel ?: return
        updateDraft {
            it.copy(params = ImageStudioParameterPolicy.sanitizeParams(option, it.params.copy(count = count)))
        }
    }

    fun setServerPromptEnhancement(enabled: Boolean) {
        val option = _state.value.selectedModel ?: return
        if (!option.supportsServerPromptEnhancement) return
        updateDraft {
            it.copy(
                params = ImageStudioParameterPolicy.sanitizeParams(
                    option,
                    it.params.copy(promptEnhancement = enabled),
                )
            )
        }
    }

    fun addReference(uri: Uri) {
        val current = _state.value
        val sessionId = current.sessionId ?: return
        if (current.isImportingReference) return
        if (current.selectedModel != null && !current.supportsReference) {
            viewModelScope.launch { _events.emit(context.getString(R.string.image_studio_reference_unsupported)) }
            return
        }
        _state.update { it.copy(isImportingReference = true) }
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    MediaCreationFiles.importImage(context, uri, repository.draftDir(sessionId))
                }
            }
            result.onSuccess { file ->
                val previous = _state.value.referenceAsset
                val asset = MediaCreationAsset(
                    path = repository.relativePath(file),
                    type = MediaCreationAssetType.IMAGE,
                    role = ImageRole.REFERENCE,
                )
                _state.update { state ->
                    state.copy(
                        draft = state.draft.copy(assets = listOf(asset)),
                        mode = ImageStudioMode.IMAGE_EDIT,
                        isImportingReference = false,
                    )
                }
                cleanupDraftAsset(sessionId, previous, keepPath = asset.path)
                scheduleDraftSave()
            }.onFailure { error ->
                _state.update { it.copy(isImportingReference = false) }
                if (error is CancellationException) throw error
                _events.emit(context.getString(R.string.image_studio_reference_import_failed))
            }
        }
    }

    fun removeReference() {
        val current = _state.value
        val sessionId = current.sessionId ?: return
        val previous = current.referenceAsset
        _state.update { it.copy(draft = it.draft.copy(assets = emptyList())) }
        cleanupDraftAsset(sessionId, previous, keepPath = null)
        scheduleDraftSave()
    }

    fun useAsReference(record: MediaCreationRecord, outputIndex: Int = 0) {
        val output = ImageStudioRecordUtils.focusedOutput(record, outputIndex) ?: return
        val sessionId = _state.value.sessionId ?: return
        val extension = when (output.mimeType.lowercase()) {
            "image/png" -> "png"
            "image/jpeg", "image/jpg" -> "jpg"
            "image/webp" -> "webp"
            else -> null
        }
        if (extension == null) {
            viewModelScope.launch { _events.emit(context.getString(R.string.image_studio_unsupported_reference_format)) }
            return
        }
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val source = repository.resolve(output.path)
                    require(source.isFile)
                    require(ImageStudioExport.isInsideDirectory(context.filesDir, source))
                    val target = File(repository.draftDir(sessionId).apply { mkdirs() }, "${Uuid.random()}.$extension")
                    source.copyTo(target, overwrite = false)
                    target
                }
            }
            result.onSuccess { file ->
                val previous = _state.value.referenceAsset
                val asset = MediaCreationAsset(
                    path = repository.relativePath(file),
                    type = MediaCreationAssetType.IMAGE,
                    role = ImageRole.REFERENCE,
                )
                _state.update { state ->
                    state.copy(
                        draft = state.draft.copy(assets = listOf(asset)),
                        mode = ImageStudioMode.IMAGE_EDIT,
                        isImportingReference = false,
                    )
                }
                cleanupDraftAsset(sessionId, previous, keepPath = asset.path)
                scheduleDraftSave()
                _events.emit(context.getString(R.string.image_studio_use_as_reference_done))
            }.onFailure { error ->
                if (error is CancellationException) throw error
                _events.emit(context.getString(R.string.image_studio_unsupported_reference_format))
            }
        }
    }

    fun generate() {
        val snapshot = _state.value
        if (snapshot.blockingReason != null) return
        val option = snapshot.selectedModel ?: return
        val sessionId = snapshot.sessionId ?: return
        _state.update { it.copy(isSubmitting = true) }
        viewModelScope.launch {
            try {
                repository.saveDraft(sessionId, snapshot.draft)
                val assets = if (snapshot.mode == ImageStudioMode.IMAGE_EDIT) {
                    listOfNotNull(snapshot.referenceAsset)
                } else {
                    emptyList()
                }
                val params = ImageStudioParameterPolicy.sanitizeParams(option, snapshot.draft.params)
                val record = execution.submit(sessionId, option, snapshot.draft.prompt, params, assets)
                reloadRecords()
                _state.update { current ->
                    if (current.records.any { it.status == MediaCreationStatus.SUCCEEDED && it.outputs.isNotEmpty() }) {
                        current
                    } else {
                        current.copy(focusedRecordId = record.id, focusedOutputIndex = 0)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _events.emit(
                    context.getString(R.string.media_creation_page_submit_failed) + " · " + error.toDisplayMessage()
                )
            } finally {
                _state.update { it.copy(isSubmitting = false) }
            }
        }
    }

    fun cancelGeneration() {
        val active = _state.value.records.filter { it.status.isActive }
        if (active.isEmpty()) return
        viewModelScope.launch {
            active.forEach { execution.cancel(it.id) }
            reloadRecords()
            _events.emit(context.getString(R.string.image_studio_generation_cancelled))
        }
    }

    fun retryGeneration(recordId: Uuid) {
        viewModelScope.launch {
            execution.retry(recordId)
            _state.update { it.copy(focusedRecordId = recordId, focusedOutputIndex = 0) }
            reloadRecords()
        }
    }

    fun rerun(record: MediaCreationRecord) {
        val current = _state.value
        val sessionId = current.sessionId ?: return
        if (current.isSubmitting || current.isGenerating) return
        val option = current.models.firstOrNull {
            it.provider.id == record.providerId && it.model.modelId == record.modelId
        }
        if (option == null) {
            viewModelScope.launch { _events.emit(context.getString(R.string.media_creation_page_select_model_first)) }
            return
        }
        _state.update { it.copy(isSubmitting = true) }
        viewModelScope.launch {
            try {
                val params = ImageStudioParameterPolicy.sanitizeParams(option, record.params)
                execution.submit(sessionId, option, record.prompt, params, record.inputs)
                reloadRecords()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _events.emit(error.toDisplayMessage())
            } finally {
                _state.update { it.copy(isSubmitting = false) }
            }
        }
    }

    fun selectArtwork(recordId: Uuid, outputIndex: Int) {
        _state.update {
            it.copy(focusedRecordId = recordId, focusedOutputIndex = outputIndex.coerceAtLeast(0))
        }
    }

    private suspend fun applySettings(settings: Settings) {
        if (_state.value.isLoading) return
        val models = ImageStudioModelCatalog.configuredImageModels(settings)
        var changedDraft: MediaCreationDraft? = null
        _state.update { current ->
            val (draft, selected) = ImageStudioModelCatalog.reconcileDraft(current.draft, models)
            val mode = if (current.mode == ImageStudioMode.IMAGE_EDIT && selected?.supportsReference != true) {
                ImageStudioMode.TEXT_TO_IMAGE
            } else {
                current.mode
            }
            if (draft != current.draft) changedDraft = draft
            current.copy(models = models, selectedModel = selected, draft = draft, mode = mode)
        }
        if (changedDraft != null) scheduleDraftSave()
    }

    private suspend fun reloadRecords() {
        val sessionId = _state.value.sessionId ?: return
        val loaded = runCatching {
            ImageStudioRecordUtils.newestFirst(repository.getSelectedRecordsOfSession(sessionId))
        }.getOrElse { error ->
            Log.w(TAG, "Unable to reload image studio records", error)
            return
        }
        _state.update { current ->
            val previousSuccessIds = current.records
                .filter { it.status == MediaCreationStatus.SUCCEEDED && it.outputs.isNotEmpty() }
                .map { it.id }
                .toSet()
            val newSuccess = loaded.firstOrNull {
                it.status == MediaCreationStatus.SUCCEEDED &&
                    it.outputs.isNotEmpty() &&
                    it.id !in previousSuccessIds
            }
            val focusedId = when {
                newSuccess != null -> newSuccess.id
                current.focusedRecordId != null && loaded.any { it.id == current.focusedRecordId } -> current.focusedRecordId
                else -> loaded.firstOrNull { it.status == MediaCreationStatus.SUCCEEDED && it.outputs.isNotEmpty() }?.id
                    ?: loaded.firstOrNull()?.id
            }
            val focusedRecord = loaded.firstOrNull { it.id == focusedId }
            val outputIndex = if (newSuccess != null) {
                0
            } else {
                current.focusedOutputIndex.coerceIn(0, (focusedRecord?.outputs?.size ?: 1).coerceAtLeast(1) - 1)
            }
            current.copy(
                records = loaded,
                focusedRecordId = focusedId,
                focusedOutputIndex = outputIndex,
            )
        }
    }

    private fun updateDraft(transform: (MediaCreationDraft) -> MediaCreationDraft) {
        val current = _state.value
        val updated = transform(current.draft)
        if (updated == current.draft) return
        _state.value = current.copy(draft = updated)
        scheduleDraftSave()
    }

    private fun scheduleDraftSave() {
        val snapshot = _state.value
        val sessionId = snapshot.sessionId ?: return
        val draft = snapshot.draft
        draftSaveJob?.cancel()
        draftSaveJob = viewModelScope.launch {
            delay(DRAFT_SAVE_DELAY_MS)
            runCatching { repository.saveDraft(sessionId, draft) }
        }
    }

    private fun cleanupDraftAsset(sessionId: Uuid, asset: MediaCreationAsset?, keepPath: String?) {
        if (asset == null || asset.path == keepPath) return
        viewModelScope.launch(Dispatchers.IO) {
            val file = repository.resolve(asset.path)
            if (ImageStudioExport.isInsideDirectory(repository.draftDir(sessionId), file)) {
                file.delete()
            }
        }
    }

    override fun onCleared() {
        val snapshot = _state.value
        val sessionId = snapshot.sessionId
        if (!snapshot.isLoading && sessionId != null) {
            appScope.launch {
                runCatching { repository.saveDraft(sessionId, snapshot.draft) }
            }
        }
        super.onCleared()
    }

    companion object {
        private const val TAG = "ImageStudioViewModel"
        private const val DRAFT_SAVE_DELAY_MS = 350L
    }

    private suspend fun resolveStudioSession(): me.rerere.rikkahub.data.model.MediaCreationSession {
        val latest = repository.getLatestSession()
        if (latest == null) return repository.getOrCreateEmptySession(MediaCreationDraft())
        val records = repository.getSelectedRecordsOfSession(latest.id)
        val hasVideo = records.any { it.kind == MediaKind.VIDEO }
        val hasImage = records.any { it.kind == MediaKind.IMAGE }
        if (hasImage || !hasVideo) return latest
        return repository.getOrCreateEmptySession(MediaCreationDraft())
    }
}

private fun Throwable.toDisplayMessage(): String =
    message?.takeIf(String::isNotBlank) ?: javaClass.simpleName
