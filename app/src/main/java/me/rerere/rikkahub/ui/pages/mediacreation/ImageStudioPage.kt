package me.rerere.rikkahub.ui.pages.mediacreation

import androidx.compose.runtime.saveable.rememberSaveable
import me.rerere.rikkahub.ui.components.ui.ReadingHeader
import android.Manifest
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.AiMagic
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.GridView
import me.rerere.hugeicons.stroke.Idea01
import me.rerere.hugeicons.stroke.PaintBoard
import me.rerere.hugeicons.stroke.Settings03
import me.rerere.hugeicons.stroke.Sparkles
import me.rerere.hugeicons.stroke.StopCircle
import me.rerere.mediagen.provider.MediaGenerationManager
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.MediaCreationAssetType
import me.rerere.rikkahub.data.model.MediaCreationRecord
import me.rerere.rikkahub.data.repository.MediaCreationRepository
import me.rerere.rikkahub.ui.context.LocalNavController
import okhttp3.OkHttpClient
import org.koin.compose.koinInject
import java.io.File
import kotlin.uuid.Uuid

data class ImageStudioActions(
    val onBack: () -> Unit = {},
    val onOpenSettings: () -> Unit = {},
    val onPromptChange: (String) -> Unit = {},
    val onUseSuggestion: (String) -> Unit = {},
    val onClearPrompt: () -> Unit = {},
    val onModeChange: (ImageStudioMode) -> Unit = {},
    val onSelectModel: (ImageStudioModelOption) -> Unit = {},
    val onEnhanceDetail: () -> Unit = {},
    val onRemoveDetail: () -> Unit = {},
    val onToggleLighting: () -> Unit = {},
    val onServerEnhancementChange: (Boolean) -> Unit = {},
    val onPickReference: () -> Unit = {},
    val onRemoveReference: () -> Unit = {},
    val onResolutionChange: (String?) -> Unit = {},
    val onAspectRatioChange: (String?) -> Unit = {},
    val onCountChange: (Int?) -> Unit = {},
    val onGenerate: () -> Unit = {},
    val onCancel: () -> Unit = {},
    val onSelectArtwork: (Uuid, Int) -> Unit = { _, _ -> },
    val onSave: (MediaCreationRecord, Int) -> Unit = { _, _ -> },
    val onShare: (MediaCreationRecord, Int) -> Unit = { _, _ -> },
    val onCopyPrompt: (MediaCreationRecord) -> Unit = {},
    val onUseAsReference: (MediaCreationRecord, Int) -> Unit = { _, _ -> },
    val onRetry: (Uuid) -> Unit = {},
    val onRerun: (MediaCreationRecord) -> Unit = {},
)

private data class PreviewTarget(
    val recordId: Uuid,
    val outputIndex: Int,
)

@Composable
fun ImageStudioPage() {
    val context = LocalContext.current
    val application = context.applicationContext as Application
    val settingsStore: SettingsStore = koinInject()
    val repository: MediaCreationRepository = koinInject()
    val manager: MediaGenerationManager = koinInject()
    val appScope: AppScope = koinInject()
    val httpClient: OkHttpClient = koinInject()
    val navController = LocalNavController.current
    val factory = remember(settingsStore, repository, manager, appScope, httpClient) {
        viewModelFactory {
            initializer {
                ImageStudioViewModel(
                    context = application,
                    settingsStore = settingsStore,
                    repository = repository,
                    appScope = appScope,
                    manager = manager,
                    httpClient = httpClient,
                )
            }
        }
    }
    val vm: ImageStudioViewModel = viewModel(factory = factory)
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val clipboard = remember(context) { context.getSystemService(ClipboardManager::class.java) }
    var pendingSaveTarget by remember { mutableStateOf<Pair<Uuid, Int>?>(null) }

    LaunchedEffect(vm) {
        vm.events.collect { message -> snackbarHostState.showSnackbar(message) }
    }

    val saveRecordOutput: (Uuid, Int) -> Unit = { id, outputIndex ->
        scope.launch {
            val record = repository.getRecord(id)
            val output = record?.outputs?.getOrNull(outputIndex) ?: record?.outputs?.firstOrNull()
            val file = output?.let { repository.resolve(it.path) }
            if (record == null || output == null || file == null) {
                snackbarHostState.showSnackbar(context.getString(R.string.image_studio_missing_output_title))
            } else {
                ImageStudioExport.saveToGallery(context, file, output.mimeType)
                    .onSuccess {
                        snackbarHostState.showSnackbar(context.getString(R.string.media_creation_page_saved_to_gallery))
                    }
                    .onFailure { error ->
                        val detail = error.message?.takeIf(String::isNotBlank)
                            ?: context.getString(R.string.image_studio_generation_failed_default)
                        snackbarHostState.showSnackbar(
                            context.getString(R.string.image_studio_save_failed, detail)
                        )
                    }
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val target = pendingSaveTarget
        pendingSaveTarget = null
        if (granted && target != null) {
            saveRecordOutput(target.first, target.second)
        } else if (!granted) {
            scope.launch {
                snackbarHostState.showSnackbar(context.getString(R.string.image_studio_save_permission_denied))
            }
        }
    }

    val requestSave: (MediaCreationRecord, Int) -> Unit = { record, outputIndex ->
        val needsPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            pendingSaveTarget = record.id to outputIndex
            permissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            saveRecordOutput(record.id, outputIndex)
        }
    }

    val shareRecord: (MediaCreationRecord, Int) -> Unit = { record, outputIndex ->
        val output = record.outputs.getOrNull(outputIndex) ?: record.outputs.firstOrNull()
        val file = output?.let { repository.resolve(it.path) }
        val shared = output != null && file != null && ImageStudioExport.share(context, file, output.mimeType)
        if (!shared) {
            scope.launch {
                snackbarHostState.showSnackbar(context.getString(R.string.media_creation_page_share_failed))
            }
        }
    }

    val copyPrompt: (MediaCreationRecord) -> Unit = { record ->
        clipboard?.setPrimaryClip(ClipData.newPlainText("prompt", record.prompt))
        scope.launch {
            snackbarHostState.showSnackbar(context.getString(R.string.media_creation_page_prompt_copied))
        }
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.addReference(uri)
    }

    val actions = ImageStudioActions(
        onBack = { navController.popBackStack() },
        onOpenSettings = { navController.navigate(Screen.Setting) },
        onPromptChange = vm::updatePrompt,
        onUseSuggestion = vm::useSuggestion,
        onClearPrompt = vm::clearPrompt,
        onModeChange = vm::selectMode,
        onSelectModel = vm::selectModel,
        onEnhanceDetail = vm::applyDetailEnhancement,
        onRemoveDetail = vm::removeDetailEnhancement,
        onToggleLighting = vm::toggleLightingPreset,
        onServerEnhancementChange = vm::setServerPromptEnhancement,
        onPickReference = {
            imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        },
        onRemoveReference = vm::removeReference,
        onResolutionChange = vm::setResolution,
        onAspectRatioChange = vm::setAspectRatio,
        onCountChange = vm::setCount,
        onGenerate = vm::generate,
        onCancel = vm::cancelGeneration,
        onSelectArtwork = vm::selectArtwork,
        onSave = requestSave,
        onShare = shareRecord,
        onCopyPrompt = copyPrompt,
        onUseAsReference = vm::useAsReference,
        onRetry = vm::retryGeneration,
        onRerun = vm::rerun,
    )

    ImageStudioScreen(
        state = state,
        actions = actions,
        snackbarHostState = snackbarHostState,
        resolveFile = repository::resolve,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImageStudioScreen(
    state: ImageStudioUiState,
    actions: ImageStudioActions,
    snackbarHostState: SnackbarHostState,
    resolveFile: (String) -> File,
    modifier: Modifier = Modifier,
) {
    var showModelPicker by remember { mutableStateOf(false) }
    var showOverview by remember { mutableStateOf(false) }
    var previewTarget by remember { mutableStateOf<PreviewTarget?>(null) }
    val previewArtwork = previewTarget?.let { target ->
        state.artworks.firstOrNull {
            it.record.id == target.recordId && it.outputIndex == target.outputIndex
        }
    }
    if (previewTarget != null && previewArtwork == null) {
        LaunchedEffect(previewTarget) { previewTarget = null }
    }

    Scaffold(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            ImageStudioTopBar(
                state = state,
                actions = actions,
                onOpenOverview = { showOverview = true },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (state.isLoading) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.image_studio_loading),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .imePadding()
                ) {
                    val wide = maxWidth >= 840.dp
                    val availableHeight = maxHeight
                    if (wide) {
                        Row(modifier = Modifier.fillMaxSize()) {
                            ImageStudioCanvasPane(
                                state = state,
                                actions = actions,
                                resolveFile = resolveFile,
                                onOpenPreview = { recordId, outputIndex ->
                                    previewTarget = PreviewTarget(recordId, outputIndex)
                                },
                                onOpenOverview = { showOverview = true },
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .padding(start = 20.dp, top = 8.dp, end = 8.dp, bottom = 20.dp),
                            )
                            VerticalDivider(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .padding(vertical = 12.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                            )
                            ImageStudioComposerPane(
                                state = state,
                                actions = actions,
                                resolveFile = resolveFile,
                                onOpenModelPicker = { showModelPicker = true },
                                modifier = Modifier
                                    .width(420.dp)
                                    .fillMaxHeight()
                                    .padding(top = 8.dp, end = 20.dp, bottom = 20.dp),
                            )
                        }
                    } else {
                        var showParameters by rememberSaveable { mutableStateOf(true) }
                    Column(modifier = Modifier.fillMaxSize()) {
                        val compactHeight = availableHeight < 440.dp
                        if (!compactHeight || !showParameters) ImageStudioCanvasPane(
                                state = state,
                                actions = actions,
                                resolveFile = resolveFile,
                                onOpenPreview = { recordId, outputIndex ->
                                    previewTarget = PreviewTarget(recordId, outputIndex)
                                },
                                onOpenOverview = { showOverview = true },
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                            )
                            TextButton(
                            onClick = { showParameters = !showParameters },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) {
                            Text(
                                stringResource(
                                    if (showParameters) R.string.studio_expand_canvas
                                    else R.string.studio_show_parameters,
                                ),
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                        if (showParameters) {
                            ImageStudioComposerPane(
                                    state = state,
                                    actions = actions,
                                    resolveFile = resolveFile,
                                    onOpenModelPicker = { showModelPicker = true },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                    .then(if (compactHeight) Modifier.weight(1f)
                                        else Modifier.heightIn(max = (availableHeight - 48.dp) * 0.58f))
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                        }
                    }
                    }
                }
            }
        }
    }

    if (showModelPicker) {
        ImageStudioModelSheet(
            models = state.models,
            selected = state.selectedModel,
            onSelect = { option ->
                actions.onSelectModel(option)
                showModelPicker = false
            },
            onDismiss = { showModelPicker = false },
        )
    }

    if (showOverview) {
        ImageStudioOverviewSheet(
            artworks = state.artworks,
            focusedRecordId = state.focusedRecordId,
            focusedOutputIndex = state.focusedOutputIndex,
            resolveFile = resolveFile,
            onSelect = { recordId, outputIndex ->
                actions.onSelectArtwork(recordId, outputIndex)
                showOverview = false
            },
            onDismiss = { showOverview = false },
        )
    }

    if (previewArtwork != null) {
        ImageStudioFullPreviewDialog(
            artwork = previewArtwork,
            state = state,
            actions = actions,
            resolveFile = resolveFile,
            onDismiss = { previewTarget = null },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImageStudioTopBar(
    state: ImageStudioUiState,
    actions: ImageStudioActions,
    onOpenOverview: () -> Unit,
) {
    val subtitle = state.selectedModel?.let {
        stringResource(R.string.image_studio_model_summary, it.providerLabel, it.displayName)
    } ?: stringResource(R.string.image_studio_subtitle)
    ReadingHeader(
        expanded = false,
        title = {
            Column {
                Text(
                    text = stringResource(R.string.image_studio_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        navigationIcon = {
            FilledTonalIconButton(
                onClick = actions.onBack,
                shapes = IconButtonDefaults.shapes(),
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                ),
            ) {
                Icon(
                    imageVector = HugeIcons.ArrowLeft01,
                    contentDescription = stringResource(R.string.back),
                )
            }
        },
        actions = {
            if (state.artworks.isNotEmpty()) {
                IconButton(onClick = onOpenOverview) {
                    Icon(
                        imageVector = HugeIcons.GridView,
                        contentDescription = stringResource(R.string.image_studio_view_all),
                    )
                }
            }
            IconButton(onClick = actions.onOpenSettings) {
                Icon(
                    imageVector = HugeIcons.Settings03,
                    contentDescription = stringResource(R.string.image_studio_settings_content_description),
                )
            }
        },
    )
}

@Composable
private fun ImageStudioComposerPane(
    state: ImageStudioUiState,
    actions: ImageStudioActions,
    resolveFile: (String) -> File,
    onOpenModelPicker: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val compact = maxHeight < 260.dp
            Column(
            modifier = Modifier
                .fillMaxSize()
                .then(if (compact) Modifier.verticalScroll(rememberScrollState()) else Modifier).padding(16.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (compact) Modifier else Modifier.weight(1f).verticalScroll(rememberScrollState())),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    ImageStudioMode.entries.forEachIndexed { index, mode ->
                        val enabled = mode == ImageStudioMode.TEXT_TO_IMAGE ||
                            state.models.isEmpty() ||
                            state.supportsReference
                        SegmentedButton(
                            selected = state.mode == mode,
                            onClick = { actions.onModeChange(mode) },
                            enabled = enabled,
                            shape = SegmentedButtonDefaults.itemShape(index, ImageStudioMode.entries.size),
                            modifier = Modifier.testTag(
                                if (mode == ImageStudioMode.TEXT_TO_IMAGE) {
                                    "image_studio_mode_text"
                                } else {
                                    "image_studio_mode_edit"
                                }
                            ),
                        ) {
                            Text(
                                stringResource(
                                    if (mode == ImageStudioMode.TEXT_TO_IMAGE) {
                                        R.string.image_studio_mode_text
                                    } else {
                                        R.string.image_studio_mode_edit
                                    }
                                )
                            )
                        }
                    }
                }

                ImageStudioModelSelector(
                    state = state,
                    onClick = {
                        if (state.models.isEmpty()) actions.onOpenSettings else onOpenModelPicker()
                    },
                )

                if (state.mode == ImageStudioMode.IMAGE_EDIT) {
                    ImageStudioReferenceEditor(state, actions, resolveFile)
                }

                ImageStudioPromptEditor(state, actions)

                ImageStudioParametersSection(state, actions)
            }

            Spacer(Modifier.height(10.dp))

            ImageStudioGenerateBar(state, actions)
            }
        }
    }
}

@Composable
private fun ImageStudioPromptEditor(
    state: ImageStudioUiState,
    actions: ImageStudioActions,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = state.draft.prompt,
            onValueChange = actions.onPromptChange,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("image_studio_prompt"),
            label = {
                Text(
                    stringResource(
                        if (state.mode == ImageStudioMode.IMAGE_EDIT) {
                            R.string.image_studio_edit_prompt_label
                        } else {
                            R.string.image_studio_prompt_label
                        }
                    )
                )
            },
            placeholder = {
                Text(
                    stringResource(
                        if (state.mode == ImageStudioMode.IMAGE_EDIT) {
                            R.string.image_studio_edit_prompt_placeholder
                        } else {
                            R.string.image_studio_prompt_placeholder
                        }
                    )
                )
            },
            trailingIcon = if (state.draft.prompt.isNotEmpty()) {
                {
                    IconButton(onClick = actions.onClearPrompt) {
                        Icon(
                            imageVector = HugeIcons.Cancel01,
                            contentDescription = stringResource(R.string.image_studio_clear_prompt),
                        )
                    }
                }
            } else {
                null
            },
            minLines = 3,
            maxLines = 6,
            shape = RoundedCornerShape(20.dp),
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FilterChip(
                selected = state.detailApplied,
                onClick = {
                    if (state.detailApplied) actions.onRemoveDetail() else actions.onEnhanceDetail()
                },
                modifier = Modifier.testTag("image_studio_enhance_chip"),
                label = {
                    Text(
                        stringResource(
                            if (state.detailApplied) {
                                R.string.image_studio_enhance_undo
                            } else {
                                R.string.image_studio_enhance_action
                            }
                        )
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = HugeIcons.Sparkles,
                        contentDescription = null,
                        modifier = Modifier.size(FilterChipDefaults.IconSize),
                    )
                },
            )
            FilterChip(
                selected = state.lightingApplied,
                onClick = actions.onToggleLighting,
                modifier = Modifier.testTag("image_studio_lighting_chip"),
                label = { Text(stringResource(R.string.image_studio_lighting)) },
                leadingIcon = {
                    Icon(
                        imageVector = HugeIcons.Idea01,
                        contentDescription = null,
                        modifier = Modifier.size(FilterChipDefaults.IconSize),
                    )
                },
            )
        }
        Text(
            text = stringResource(
                if (state.lightingApplied) {
                    R.string.image_studio_lighting_hint
                } else {
                    R.string.image_studio_prompt_helper
                }
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (state.supportsServerPromptEnhancement) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.image_studio_server_enhance_title),
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Text(
                            text = stringResource(R.string.image_studio_server_enhance_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = state.draft.params.promptEnhancement == true,
                        onCheckedChange = actions.onServerEnhancementChange,
                    )
                }
            }
        }
    }
}

@Composable
private fun ImageStudioReferenceEditor(
    state: ImageStudioUiState,
    actions: ImageStudioActions,
    resolveFile: (String) -> File,
) {
    val reference = state.referenceAsset
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(R.string.image_studio_reference_title),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        when {
            state.isImportingReference -> {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                ) {
                    Row(
                        modifier = Modifier.padding(18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                        Text(
                            text = stringResource(R.string.image_studio_reference_importing),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }

            reference != null -> {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        AsyncImage(
                            model = resolveFile(reference.path),
                            contentDescription = stringResource(R.string.image_studio_reference_title),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(68.dp)
                                .clip(RoundedCornerShape(14.dp)),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.image_studio_reference_title),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = stringResource(R.string.image_studio_reference_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            TextButton(
                                onClick = actions.onPickReference,
                                modifier = Modifier.testTag("image_studio_replace_reference"),
                            ) {
                                Text(stringResource(R.string.image_studio_reference_replace))
                            }
                            IconButton(
                                onClick = actions.onRemoveReference,
                                modifier = Modifier.testTag("image_studio_remove_reference"),
                            ) {
                                Icon(
                                    imageVector = HugeIcons.Cancel01,
                                    contentDescription = stringResource(R.string.image_studio_reference_remove),
                                )
                            }
                        }
                    }
                }
            }

            else -> {
                Surface(
                    onClick = actions.onPickReference,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("image_studio_pick_reference"),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = HugeIcons.Add01,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.image_studio_reference_add),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = stringResource(R.string.image_studio_reference_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Text(
                    text = stringResource(R.string.image_studio_reference_required),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ImageStudioParametersSection(
    state: ImageStudioUiState,
    actions: ImageStudioActions,
) {
    val option = state.selectedModel ?: return
    val resolutions = ImageStudioParameterPolicy.resolutionOptions(option)
    val ratios = ImageStudioParameterPolicy.aspectRatioOptions(option)
    val counts = ImageStudioParameterPolicy.countOptions(option)
    if (resolutions.isEmpty() && ratios.isEmpty() && counts.isEmpty()) return

    val autoLabel = stringResource(R.string.media_creation_page_param_default)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.media_creation_page_params_title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (resolutions.isNotEmpty()) {
            ParameterChipGroup(
                label = stringResource(R.string.media_creation_page_param_resolution),
                choices = resolutions.map { value ->
                    value to (value?.let(ImageStudioParameterPolicy::formatResolution) ?: autoLabel)
                },
                selected = state.draft.params.resolution,
                onSelect = actions.onResolutionChange,
            )
        }
        if (ratios.isNotEmpty()) {
            ParameterChipGroup(
                label = stringResource(R.string.media_creation_page_param_aspect_ratio),
                choices = ratios.map { value -> value to (value ?: autoLabel) },
                selected = state.draft.params.aspectRatio,
                onSelect = actions.onAspectRatioChange,
            )
        }
        if (counts.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.media_creation_page_param_count),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    counts.forEach { count ->
                        FilterChip(
                            selected = (state.draft.params.count ?: 1) == count,
                            onClick = { actions.onCountChange(count) },
                            label = {
                                Text(
                                    stringResource(
                                        R.string.media_creation_page_summary_image_count,
                                        count,
                                    )
                                )
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ParameterChipGroup(
    label: String,
    choices: List<Pair<String?, String>>,
    selected: String?,
    onSelect: (String?) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            choices.forEach { (value, text) ->
                FilterChip(
                    selected = selected == value,
                    onClick = { onSelect(value) },
                    label = { Text(text) },
                )
            }
        }
    }
}

@Composable
private fun ImageStudioModelSelector(
    state: ImageStudioUiState,
    onClick: () -> Unit,
) {
    val selected = state.selectedModel
    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("image_studio_model_selector"),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = HugeIcons.PaintBoard,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.image_studio_model_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = selected?.displayName ?: stringResource(R.string.image_studio_model_placeholder),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (selected != null) {
                    Text(
                        text = selected.providerLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Icon(
                imageVector = HugeIcons.ArrowRight01,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ImageStudioGenerateBar(
    state: ImageStudioUiState,
    actions: ImageStudioActions,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.isGenerating) {
            OutlinedButton(
                onClick = actions.onCancel,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("image_studio_cancel"),
                shape = RoundedCornerShape(18.dp),
            ) {
                Icon(HugeIcons.StopCircle, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.image_studio_cancel_generation))
            }
        } else {
            Button(
                onClick = actions.onGenerate,
                enabled = state.canGenerate,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("image_studio_generate"),
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(),
            ) {
                if (state.isSubmitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = LocalContentColor.current,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.image_studio_submitting))
                } else {
                    Icon(HugeIcons.AiMagic, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.image_studio_generate))
                }
            }
        }

        val helper = when (state.blockingReason) {
            ImageStudioBlockingReason.MISSING_PROMPT -> stringResource(R.string.image_studio_prompt_required)
            ImageStudioBlockingReason.MISSING_REFERENCE -> stringResource(R.string.image_studio_reference_required)
            ImageStudioBlockingReason.UNSUPPORTED_REFERENCE -> stringResource(R.string.image_studio_reference_unsupported)
            ImageStudioBlockingReason.IMPORTING_REFERENCE -> stringResource(R.string.image_studio_reference_importing)
            else -> null
        }
        if (helper != null) {
            Text(
                text = helper,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (!state.isGenerating) {
            Text(
                text = stringResource(R.string.image_studio_privacy_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
            )
        }
    }
}
