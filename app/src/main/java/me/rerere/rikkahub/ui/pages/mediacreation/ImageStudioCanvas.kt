package me.rerere.rikkahub.ui.pages.mediacreation

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Alert01
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.Copy01
import me.rerere.hugeicons.stroke.Download01
import me.rerere.hugeicons.stroke.Fullscreen
import me.rerere.hugeicons.stroke.GridView
import me.rerere.hugeicons.stroke.Image02
import me.rerere.hugeicons.stroke.PaintBoard
import me.rerere.hugeicons.stroke.Refresh03
import me.rerere.hugeicons.stroke.Share04
import me.rerere.hugeicons.stroke.Sparkles
import me.rerere.hugeicons.stroke.StopCircle
import me.rerere.hugeicons.stroke.Tick01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.model.MediaCreationOutput
import me.rerere.rikkahub.data.model.MediaCreationRecord
import me.rerere.rikkahub.data.model.MediaCreationStatus
import java.io.File
import kotlin.uuid.Uuid

@Composable
fun ImageStudioCanvasPane(
    state: ImageStudioUiState,
    actions: ImageStudioActions,
    resolveFile: (String) -> File,
    onOpenPreview: (Uuid, Int) -> Unit,
    onOpenOverview: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ImageStudioStage(
            state = state,
            actions = actions,
            resolveFile = resolveFile,
            onOpenPreview = onOpenPreview,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        )
        val focusedRecord = state.focusedRecord
        if (focusedRecord != null && state.focusedOutput != null) {
            ImageStudioResultActions(
                state = state,
                record = focusedRecord,
                actions = actions,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        ImageStudioFilmstrip(
            state = state,
            actions = actions,
            resolveFile = resolveFile,
            onOpenOverview = onOpenOverview,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ImageStudioStage(
    state: ImageStudioUiState,
    actions: ImageStudioActions,
    resolveFile: (String) -> File,
    onOpenPreview: (Uuid, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val focused = state.focusedRecord
    val output = state.focusedOutput
    val outputFile = output?.let { resolveFile(it.path) }?.takeIf { it.isFile }
    val active = state.activeRecord
    val shape = RoundedCornerShape(28.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(
                        MaterialTheme.colorScheme.surfaceContainer,
                        MaterialTheme.colorScheme.surfaceContainerLow,
                        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.22f),
                    )
                )
            )
            .testTag("image_studio_stage"),
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(190.dp)
                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f), CircleShape)
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .size(130.dp)
                .background(MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.20f), CircleShape)
        )
        when {
            focused == null -> ImageStudioEmptyStage(
                state = state,
                actions = actions,
                modifier = Modifier.fillMaxSize(),
            )

            output != null && outputFile != null -> ImageStudioFocusedStage(
                state = state,
                record = focused,
                output = output,
                file = outputFile,
                onOpenPreview = onOpenPreview,
                modifier = Modifier.fillMaxSize(),
            )

            focused.status.isActive -> ImageStudioActiveStage(
                record = focused,
                onCancel = actions.onCancel,
                modifier = Modifier.fillMaxSize(),
            )

            focused.status == MediaCreationStatus.FAILED -> ImageStudioFailedStage(
                record = focused,
                onRetry = actions.onRetry,
                modifier = Modifier.fillMaxSize(),
            )

            focused.status == MediaCreationStatus.CANCELLED -> ImageStudioCancelledStage(
                record = focused,
                onRetry = actions.onRetry,
                modifier = Modifier.fillMaxSize(),
            )

            else -> ImageStudioMissingOutputStage(
                onRetry = { actions.onRetry(focused.id) },
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (active != null && outputFile != null) {
            ImageStudioActiveOverlay(
                record = active,
                onCancel = actions.onCancel,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(12.dp),
            )
        }
    }
}

@Composable
private fun ImageStudioEmptyStage(
    state: ImageStudioUiState,
    actions: ImageStudioActions,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(76.dp)
                .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (state.models.isEmpty()) HugeIcons.PaintBoard else HugeIcons.Sparkles,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(34.dp),
            )
        }
        Spacer(Modifier.height(14.dp))
        Text(
            text = stringResource(
                if (state.models.isEmpty()) R.string.image_studio_setup_title else R.string.image_studio_empty_title
            ),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(
                if (state.models.isEmpty()) R.string.image_studio_setup_desc else R.string.image_studio_empty_desc
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (state.models.isEmpty()) {
            Spacer(Modifier.height(14.dp))
            Button(onClick = actions.onOpenSettings) {
                Text(stringResource(R.string.image_studio_open_settings))
            }
        } else {
            Spacer(Modifier.height(18.dp))
            Text(
                text = stringResource(R.string.image_studio_suggestions_title),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            val suggestions = listOf(
                R.string.image_studio_suggestion_1,
                R.string.image_studio_suggestion_2,
                R.string.image_studio_suggestion_3,
            ).map { stringResource(it) }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                suggestions.forEach { suggestion ->
                    Surface(
                        onClick = { actions.onUseSuggestion(suggestion) },
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.92f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
                    ) {
                        Row(
                            modifier = Modifier
                                .widthIn(max = 280.dp)
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = HugeIcons.Sparkles,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = suggestion,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ImageStudioFocusedStage(
    state: ImageStudioUiState,
    record: MediaCreationRecord,
    output: MediaCreationOutput,
    file: File,
    onOpenPreview: (Uuid, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .padding(10.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        AsyncImage(
            model = file,
            contentDescription = stringResource(R.string.image_studio_preview),
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .clickable { onOpenPreview(record.id, state.focusedOutputIndex) },
        )
        FilledTonalIconButton(
            onClick = { onOpenPreview(record.id, state.focusedOutputIndex) },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(10.dp)
                .testTag("image_studio_open_preview"),
            shapes = IconButtonDefaults.shapes(),
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = Color.Black.copy(alpha = 0.48f),
                contentColor = Color.White,
            ),
        ) {
            Icon(
                imageVector = HugeIcons.Fullscreen,
                contentDescription = stringResource(R.string.image_studio_open_preview),
            )
        }
        if (record.outputs.size > 1) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp),
                shape = RoundedCornerShape(50),
                color = Color.Black.copy(alpha = 0.55f),
                contentColor = Color.White,
            ) {
                Text(
                    text = "${outputIndexLabel(record, state.focusedOutputIndex)}",
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
        val dimensions = output.width?.takeIf { it > 0 }?.let { width ->
            output.height?.takeIf { it > 0 }?.let { height ->
                stringResource(R.string.image_studio_dimensions, width, height)
            }
        }
        if (dimensions != null) {
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(10.dp),
                shape = RoundedCornerShape(50),
                color = Color.Black.copy(alpha = 0.55f),
                contentColor = Color.White,
            ) {
                Text(
                    text = dimensions,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
    }
}

private fun outputIndexLabel(record: MediaCreationRecord, index: Int): String {
    val clamped = index.coerceIn(0, (record.outputs.size - 1).coerceAtLeast(0))
    return "${clamped + 1} / ${record.outputs.size.coerceAtLeast(1)}"
}

@Composable
private fun ImageStudioResultActions(
    state: ImageStudioUiState,
    record: MediaCreationRecord,
    actions: ImageStudioActions,
    modifier: Modifier = Modifier,
) {
    val compactPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (state.supportsReference) {
            FilledTonalButton(
                onClick = { actions.onUseAsReference(record, state.focusedOutputIndex) },
                enabled = !state.isGenerating,
                modifier = Modifier
                    .height(40.dp)
                    .testTag("image_studio_use_reference"),
                contentPadding = compactPadding,
                shape = RoundedCornerShape(50),
            ) {
                Icon(HugeIcons.Image02, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.image_studio_use_as_reference), maxLines = 1)
            }
        }
        OutlinedButton(
            onClick = { actions.onRerun(record) },
            enabled = !state.isGenerating && !state.isSubmitting,
            modifier = Modifier.height(40.dp),
            contentPadding = compactPadding,
            shape = RoundedCornerShape(50),
        ) {
            Icon(HugeIcons.Refresh03, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.media_creation_page_rerun), maxLines = 1)
        }
        TextButton(
            onClick = { actions.onSave(record, state.focusedOutputIndex) },
            modifier = Modifier
                .height(40.dp)
                .testTag("image_studio_save"),
            contentPadding = compactPadding,
        ) {
            Icon(HugeIcons.Download01, contentDescription = null, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.media_creation_page_save_to_gallery), maxLines = 1)
        }
        TextButton(
            onClick = { actions.onShare(record, state.focusedOutputIndex) },
            modifier = Modifier
                .height(40.dp)
                .testTag("image_studio_share"),
            contentPadding = compactPadding,
        ) {
            Icon(HugeIcons.Share04, contentDescription = null, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.image_studio_share), maxLines = 1)
        }
        TextButton(
            onClick = { actions.onCopyPrompt(record) },
            modifier = Modifier.height(40.dp),
            contentPadding = compactPadding,
        ) {
            Icon(HugeIcons.Copy01, contentDescription = null, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.media_creation_page_copy_prompt), maxLines = 1)
        }
    }
}

@Composable
private fun ImageStudioActiveStage(
    record: MediaCreationRecord,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "image_studio_generating")
    val pulse by transition.animateFloat(
        initialValue = 0.72f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(900),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "image_studio_pulse",
    )
    Column(
        modifier = modifier.padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(84.dp)
                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = pulse), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = HugeIcons.Sparkles,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(34.dp),
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = imageStudioStatusLabel(record.status),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = record.prompt,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(12.dp))
        LinearProgressIndicator(
            modifier = Modifier
                .width(160.dp)
                .clip(RoundedCornerShape(50)),
        )
        Spacer(Modifier.height(16.dp))
        OutlinedButton(
            onClick = onCancel,
            modifier = Modifier.testTag("image_studio_cancel_stage"),
            shape = RoundedCornerShape(50),
        ) {
            Icon(HugeIcons.StopCircle, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.image_studio_cancel_generation))
        }
    }
}

@Composable
private fun ImageStudioActiveOverlay(
    record: MediaCreationRecord,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        tonalElevation = 2.dp,
        shadowElevation = 4.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = imageStudioStatusLabel(record.status),
                    style = MaterialTheme.typography.labelLarge,
                )
                Text(
                    text = record.prompt,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(
                onClick = onCancel,
                modifier = Modifier.testTag("image_studio_cancel_overlay"),
            ) {
                Text(stringResource(R.string.image_studio_cancel_generation))
            }
        }
    }
}

@Composable
private fun ImageStudioFailedStage(
    record: MediaCreationRecord,
    onRetry: (Uuid) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .background(MaterialTheme.colorScheme.errorContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = HugeIcons.Alert01,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(28.dp),
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.image_studio_failed_title),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(8.dp))
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Text(
                text = record.error?.takeIf(String::isNotBlank)
                    ?: stringResource(R.string.image_studio_generation_failed_default),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                maxLines = 5,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(14.dp))
        Button(
            onClick = { onRetry(record.id) },
            modifier = Modifier.testTag("image_studio_retry"),
            shape = RoundedCornerShape(50),
        ) {
            Icon(HugeIcons.Refresh03, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.media_creation_page_retry))
        }
    }
}

@Composable
private fun ImageStudioCancelledStage(
    record: MediaCreationRecord,
    onRetry: (Uuid) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = HugeIcons.StopCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(28.dp),
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.image_studio_cancelled_title),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.image_studio_cancelled_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(14.dp))
        FilledTonalButton(
            onClick = { onRetry(record.id) },
            shape = RoundedCornerShape(50),
        ) {
            Icon(HugeIcons.Refresh03, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                stringResource(
                    if (record.taskId != null) {
                        R.string.image_studio_resume
                    } else {
                        R.string.media_creation_page_retry
                    }
                )
            )
        }
    }
}

@Composable
private fun ImageStudioMissingOutputStage(
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = HugeIcons.Alert01,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(42.dp),
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.image_studio_missing_output_title),
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(12.dp))
        FilledTonalButton(onClick = onRetry, shape = RoundedCornerShape(50)) {
            Text(stringResource(R.string.media_creation_page_retry))
        }
    }
}

@Composable
private fun ImageStudioFilmstrip(
    state: ImageStudioUiState,
    actions: ImageStudioActions,
    resolveFile: (String) -> File,
    onOpenOverview: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val artworks = state.artworks
    val activeWithoutOutput = state.records.firstOrNull { it.status.isActive && it.outputs.isEmpty() }
    if (artworks.isEmpty() && activeWithoutOutput == null) return

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.image_studio_recent_title),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = onOpenOverview,
                enabled = artworks.isNotEmpty(),
            ) {
                Text(stringResource(R.string.image_studio_view_all))
            }
        }
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(end = 12.dp),
        ) {
            items(artworks, key = { it.key }) { artwork ->
                val focused = state.focusedRecordId == artwork.record.id &&
                    state.focusedOutputIndex == artwork.outputIndex
                Surface(
                    onClick = { actions.onSelectArtwork(artwork.record.id, artwork.outputIndex) },
                    modifier = Modifier
                        .size(82.dp)
                        .testTag("image_studio_thumb_${artwork.key}"),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    border = BorderStroke(
                        width = if (focused) 2.dp else 1.dp,
                        color = if (focused) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
                        },
                    ),
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        AsyncImage(
                            model = resolveFile(artwork.output.path),
                            contentDescription = artwork.record.prompt,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        if (artwork.record.outputs.size > 1) {
                            Surface(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(4.dp),
                                shape = CircleShape,
                                color = Color.Black.copy(alpha = 0.58f),
                                contentColor = Color.White,
                            ) {
                                Text(
                                    text = "${artwork.outputIndex + 1}",
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                }
            }
            if (activeWithoutOutput != null) {
                item(key = "image_studio_active_${activeWithoutOutput.id}") {
                    Surface(
                        onClick = { actions.onSelectArtwork(activeWithoutOutput.id, 0) },
                        modifier = Modifier.size(82.dp),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ImageStudioModelSheet(
    models: List<ImageStudioModelOption>,
    selected: ImageStudioModelOption?,
    onSelect: (ImageStudioModelOption) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Text(
                text = stringResource(R.string.image_studio_select_model_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.image_studio_select_model_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            if (models.isEmpty()) {
                Text(
                    text = stringResource(R.string.image_studio_no_models_in_sheet),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            } else {
                val grouped = models.groupBy { it.provider.id }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 520.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    grouped.values.forEach { options ->
                        val provider = options.first().provider
                        item(key = "image_studio_provider_${provider.id}") {
                            Text(
                                text = options.first().providerLabel,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
                            )
                        }
                        items(options, key = { "${it.provider.id}:${it.model.id}" }) { option ->
                            val isSelected = selected?.provider?.id == option.provider.id &&
                                selected.model.id == option.model.id
                            Surface(
                                onClick = { onSelect(option) },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHighest
                                },
                                border = BorderStroke(
                                    1.dp,
                                    if (isSelected) {
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                    },
                                ),
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = option.displayName,
                                                style = MaterialTheme.typography.titleSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (option.displayName != option.model.modelId) {
                                                Text(
                                                    text = option.model.modelId,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                        if (isSelected) {
                                            Icon(
                                                imageVector = HugeIcons.Tick01,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    }
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        if (option.supportsReference) {
                                            ModelCapabilityBadge(stringResource(R.string.image_studio_badge_reference))
                                        }
                                        if (option.supportsAspectRatio) {
                                            ModelCapabilityBadge(stringResource(R.string.image_studio_badge_aspect_ratio))
                                        }
                                        if (option.supportsResolution) {
                                            ModelCapabilityBadge(stringResource(R.string.image_studio_badge_resolution))
                                        }
                                        if (option.supportsCount) {
                                            ModelCapabilityBadge(stringResource(R.string.image_studio_badge_batch))
                                        }
                                        if (option.supportsServerPromptEnhancement) {
                                            ModelCapabilityBadge(
                                                stringResource(R.string.image_studio_badge_server_enhance)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelCapabilityBadge(text: String) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ImageStudioOverviewSheet(
    artworks: List<ImageStudioArtwork>,
    focusedRecordId: Uuid?,
    focusedOutputIndex: Int,
    resolveFile: (String) -> File,
    onSelect: (Uuid, Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.image_studio_overview_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.image_studio_overview_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                ) {
                    Text(
                        text = stringResource(R.string.image_studio_overview_count, artworks.size),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            if (artworks.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 36.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = HugeIcons.GridView,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(38.dp),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = stringResource(R.string.image_studio_overview_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 138.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 540.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 12.dp),
                ) {
                    items(artworks, key = { it.key }) { artwork ->
                        val focused = focusedRecordId == artwork.record.id &&
                            focusedOutputIndex == artwork.outputIndex
                        Surface(
                            onClick = { onSelect(artwork.record.id, artwork.outputIndex) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("image_studio_overview_${artwork.record.id}_${artwork.outputIndex}"),
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            border = BorderStroke(
                                width = if (focused) 2.dp else 1.dp,
                                color = if (focused) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                                },
                            ),
                        ) {
                            Column {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(1f),
                                ) {
                                    AsyncImage(
                                        model = resolveFile(artwork.output.path),
                                        contentDescription = artwork.record.prompt,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                    if (artwork.record.outputs.size > 1) {
                                        Surface(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(6.dp),
                                            shape = CircleShape,
                                            color = Color.Black.copy(alpha = 0.58f),
                                            contentColor = Color.White,
                                        ) {
                                            Text(
                                                text = "${artwork.outputIndex + 1}",
                                                style = MaterialTheme.typography.labelSmall,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                    if (focused) {
                                        Surface(
                                            modifier = Modifier
                                                .align(Alignment.BottomStart)
                                                .padding(6.dp),
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.primary,
                                            contentColor = MaterialTheme.colorScheme.onPrimary,
                                        ) {
                                            Icon(
                                                imageVector = HugeIcons.Tick01,
                                                contentDescription = null,
                                                modifier = Modifier
                                                    .padding(4.dp)
                                                    .size(14.dp),
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = artwork.record.prompt,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(9.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ImageStudioFullPreviewDialog(
    artwork: ImageStudioArtwork,
    state: ImageStudioUiState,
    actions: ImageStudioActions,
    resolveFile: (String) -> File,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
        ) {
            AsyncImage(
                model = resolveFile(artwork.output.path),
                contentDescription = artwork.record.prompt,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = 68.dp, bottom = 150.dp),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledTonalIconButton(
                    onClick = onDismiss,
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = Color.White.copy(alpha = 0.16f),
                        contentColor = Color.White,
                    ),
                ) {
                    Icon(
                        imageVector = HugeIcons.Cancel01,
                        contentDescription = stringResource(R.string.image_studio_close_preview),
                    )
                }
                Spacer(Modifier.weight(1f))
                Surface(
                    shape = RoundedCornerShape(50),
                    color = Color.White.copy(alpha = 0.14f),
                    contentColor = Color.White,
                ) {
                    Text(
                        text = artwork.record.modelId,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (artwork.record.prompt.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Color.White.copy(alpha = 0.12f),
                        contentColor = Color.White,
                    ) {
                        Text(
                            text = artwork.record.prompt,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (state.supportsReference) {
                        FilledTonalButton(
                            onClick = {
                                actions.onUseAsReference(artwork.record, artwork.outputIndex)
                                onDismiss()
                            },
                            shape = RoundedCornerShape(50),
                        ) {
                            Icon(HugeIcons.Image02, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.image_studio_use_as_reference))
                        }
                    }
                    FilledTonalButton(
                        onClick = { actions.onSave(artwork.record, artwork.outputIndex) },
                        shape = RoundedCornerShape(50),
                    ) {
                        Icon(HugeIcons.Download01, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.media_creation_page_save_to_gallery))
                    }
                    FilledTonalIconButton(
                        onClick = { actions.onShare(artwork.record, artwork.outputIndex) },
                        shapes = IconButtonDefaults.shapes(),
                    ) {
                        Icon(
                            imageVector = HugeIcons.Share04,
                            contentDescription = stringResource(R.string.image_studio_share),
                        )
                    }
                    FilledTonalIconButton(
                        onClick = { actions.onCopyPrompt(artwork.record) },
                        shapes = IconButtonDefaults.shapes(),
                    ) {
                        Icon(
                            imageVector = HugeIcons.Copy01,
                            contentDescription = stringResource(R.string.media_creation_page_copy_prompt),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun imageStudioStatusLabel(status: MediaCreationStatus): String = stringResource(
    when (status) {
        MediaCreationStatus.PREPARING -> R.string.media_creation_status_preparing
        MediaCreationStatus.QUEUED -> R.string.media_creation_status_queued
        MediaCreationStatus.RUNNING -> R.string.media_creation_status_running
        MediaCreationStatus.DOWNLOADING -> R.string.media_creation_status_downloading
        MediaCreationStatus.SUCCEEDED -> R.string.media_creation_status_succeeded
        MediaCreationStatus.FAILED -> R.string.media_creation_status_failed
        MediaCreationStatus.CANCELLED -> R.string.media_creation_status_cancelled
    }
)
