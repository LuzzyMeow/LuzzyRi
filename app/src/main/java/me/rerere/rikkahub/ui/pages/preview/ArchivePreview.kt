package me.rerere.rikkahub.ui.pages.preview

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Alert02
import me.rerere.hugeicons.stroke.File02
import me.rerere.hugeicons.stroke.Folder01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.ai.transformers.ArchiveEntryInfo
import me.rerere.rikkahub.data.ai.transformers.ArchiveEntryPreview
import me.rerere.rikkahub.data.ai.transformers.ArchiveInspection
import me.rerere.rikkahub.data.ai.transformers.ArchiveGzipVariant
import me.rerere.rikkahub.data.ai.transformers.DocumentAttachmentReader
import me.rerere.rikkahub.ui.components.richtext.SelectableContent
import me.rerere.rikkahub.utils.fileSizeToString

private sealed interface ArchiveUiState {
    data object Loading : ArchiveUiState
    data class Error(val message: String) : ArchiveUiState
    data class Ready(val inspection: ArchiveInspection) : ArchiveUiState
}

@Composable
internal fun ArchivePreview(preview: PreviewFile) {
    val context = LocalContext.current
    val state by produceState<ArchiveUiState>(
        initialValue = ArchiveUiState.Loading,
        key1 = preview.file,
        key2 = preview.displayName,
        key3 = preview.mime,
    ) {
        value = try {
            val job = currentCoroutineContext()[Job]
            val inspection = withIo {
                DocumentAttachmentReader.inspectArchive(
                    file = preview.file,
                    fileName = preview.displayName,
                    mime = preview.mime,
                    checkActive = { job?.ensureActive() },
                    includeImagePreviews = true,
                )
            }
            ArchiveUiState.Ready(inspection)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            ArchiveUiState.Error(error.message ?: error::class.simpleName ?: "error")
        }
    }
    when (val current = state) {
        ArchiveUiState.Loading -> Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator()
                Text(
                    stringResource(R.string.luzzyri_v250_workspace_archive_loading),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        is ArchiveUiState.Error -> PreviewError(
            message = stringResource(R.string.luzzyri_v250_workspace_archive_error, current.message),
            onOpen = {
                context.openPreviewExternally(preview.file, preview.mime, preview.uri)
            },
        )

        is ArchiveUiState.Ready -> {
            val inspection = current.inspection
            if (inspection.error != null) {
                PreviewError(
                    message = stringResource(R.string.luzzyri_v250_workspace_archive_error, inspection.error),
                    onOpen = {
                        context.openPreviewExternally(preview.file, preview.mime, preview.uri)
                    },
                )
            } else {
                ArchiveInspectionBody(preview, inspection)
            }
        }
    }
}

@Composable
private fun ArchiveInspectionBody(preview: PreviewFile, inspection: ArchiveInspection) {
    val context = LocalContext.current
    val textPreviews = remember(inspection.previews) {
        inspection.previews.filter { it.kind == "text" && !it.text.isNullOrEmpty() }
    }
    val imagePreviews = remember(inspection.previews) {
        inspection.previews.filter { it.kind == "image" && it.imageBytes?.isNotEmpty() == true }
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "header") {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = if (inspection.metadataOnly) HugeIcons.File02 else HugeIcons.Folder01,
                            contentDescription = null,
                            modifier = Modifier.size(28.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = inspection.format.uppercase(),
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    Text(
                        stringResource(R.string.luzzyri_v250_workspace_archive_format, inspection.format),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        stringResource(
                            R.string.luzzyri_v250_workspace_archive_size,
                            inspection.sizeBytes.fileSizeToString(),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val showEntryCount = inspection.entries.isNotEmpty() ||
                        (!inspection.metadataOnly && inspection.gzipVariant != ArchiveGzipVariant.EMPTY)
                    if (showEntryCount) {
                        Text(
                            if (inspection.scanLimitReached) {
                                stringResource(
                                    R.string.luzzyri_v250_workspace_archive_entries_at_least,
                                    inspection.totalEntries,
                                )
                            } else {
                                stringResource(
                                    R.string.luzzyri_v250_workspace_archive_entries,
                                    inspection.totalEntries,
                                )
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (inspection.uncompressedTotal > 0L) {
                        Text(
                            stringResource(
                                R.string.luzzyri_v250_workspace_archive_uncompressed,
                                inspection.uncompressedTotal.fileSizeToString(),
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (inspection.metadataOnly) {
                        Text(
                            stringResource(R.string.luzzyri_v250_workspace_archive_metadata_only),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(
                            onClick = {
                                context.openPreviewExternally(preview.file, preview.mime, preview.uri)
                            },
                        ) {
                            Text(stringResource(R.string.luzzyri_v250_workspace_archive_open_external))
                        }
                    }
                }
            }
        }

        if (inspection.warnings.isNotEmpty()) {
            item(key = "warnings") {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = HugeIcons.Alert02,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                            Text(
                                stringResource(R.string.luzzyri_v250_workspace_archive_warnings),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                        }
                        inspection.warnings.forEach { warning ->
                            Text(
                                text = "• $warning",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                        }
                    }
                }
            }
        }

        if (inspection.entries.isNotEmpty()) {
            item(key = "entries-title") {
                Text(
                    stringResource(R.string.luzzyri_v250_workspace_archive_entry_list, inspection.entries.size),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            itemsIndexed(inspection.entries, key = { index, entry -> "$index:${entry.name}:${entry.sizeBytes}:${entry.kind}" }) { _, entry ->
                ArchiveEntryRow(entry)
            }
            if (inspection.listingOmitted > 0) {
                item(key = "entries-omitted") {
                    Text(
                        stringResource(
                            R.string.luzzyri_v250_workspace_archive_entries_omitted,
                            inspection.listingOmitted,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (textPreviews.isNotEmpty() || imagePreviews.isNotEmpty()) {
            item(key = "previews-title") {
                Text(
                    stringResource(R.string.luzzyri_v250_workspace_archive_previews),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            itemsIndexed(textPreviews, key = { index, preview -> "text:$index:${preview.name}" }) { _, preview ->
                ArchiveTextPreview(preview)
            }
            itemsIndexed(imagePreviews, key = { index, preview -> "image:$index:${preview.name}" }) { _, preview ->
                ArchiveImagePreview(preview)
            }
        }
    }
}

@Composable
private fun ArchiveEntryRow(entry: ArchiveEntryInfo) {
    val unsafeText = stringResource(R.string.luzzyri_v250_workspace_archive_entry_unsafe)
    val nestedText = stringResource(R.string.luzzyri_v250_workspace_archive_entry_nested)
    val oversizedText = stringResource(R.string.luzzyri_v250_workspace_archive_entry_oversized)
    val suspiciousText = stringResource(R.string.luzzyri_v250_workspace_archive_entry_suspicious)
    val markers = buildList {
        if (entry.unsafePath) add(unsafeText)
        if (entry.nestedArchive) add(nestedText)
        if (entry.oversized) add(oversizedText)
        if (entry.suspiciousRatio) add(suspiciousText)
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = if (entry.kind == "directory") HugeIcons.Folder01 else HugeIcons.File02,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val sizeText = entry.sizeBytes?.fileSizeToString()
                    ?: stringResource(R.string.luzzyri_v250_workspace_archive_entry_unknown_size)
                Text(
                    text = "${entry.kind} · $sizeText",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (markers.isNotEmpty()) {
                    Text(
                        text = markers.joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

@Composable
private fun ArchiveTextPreview(preview: ArchiveEntryPreview) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = preview.name,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (preview.truncated) {
                    Text(
                        stringResource(R.string.luzzyri_v250_workspace_archive_truncated),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 300.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                SelectableContent {
                    Text(
                        text = preview.text.orEmpty(),
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 19.sp,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun ArchiveImagePreview(preview: ArchiveEntryPreview) {
    val bitmap = remember(preview.imageBytes) {
        preview.imageBytes?.let { bytes ->
            runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
        }
    }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = preview.name,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (preview.truncated) {
                    Text(
                        stringResource(R.string.luzzyri_v250_workspace_archive_truncated),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
            }
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = preview.name,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 300.dp),
                    contentScale = ContentScale.Fit,
                )
            } else {
                Text(
                    stringResource(R.string.luzzyri_v250_workspace_archive_image_failed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
