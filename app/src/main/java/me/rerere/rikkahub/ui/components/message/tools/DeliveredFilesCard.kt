package me.rerere.rikkahub.ui.components.message.tools

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.ui.UIMessagePart
import me.rerere.common.http.jsonObjectOrNull
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.FileImport
import me.rerere.hugeicons.stroke.Share08
import me.rerere.rikkahub.R
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.utils.JsonInstant
import me.rerere.rikkahub.utils.jsonPrimitiveOrNull
import me.rerere.ui.toast.ToastType
import java.io.File
import java.io.InputStream
import java.net.URL
import java.util.Locale

internal data class DeliveredFileEntry(
    val url: String,
    val fileName: String,
    val mime: String,
    val sizeBytes: Long?,
    val description: String?,
)

/** 聚合一条消息里所有工具交付的文件（present_file、字幕导出等），按首次出现的顺序去重。 */
internal fun buildDeliveredFileEntries(parts: List<UIMessagePart>): List<DeliveredFileEntry> {
    val result = LinkedHashMap<String, DeliveredFileEntry>()
    parts.filterIsInstance<UIMessagePart.Tool>()
        .filter { it.isExecuted }
        .forEach { tool ->
            val metadata = tool.output.filterIsInstance<UIMessagePart.Text>().mapNotNull { part ->
                runCatching { JsonInstant.parseToJsonElement(part.text).jsonObjectOrNull }.getOrNull()
            }
            tool.output.filterIsInstance<UIMessagePart.Document>()
                .forEachIndexed { index, document ->
                    val entry = buildDeliveredEntry(document, metadata, index)
                    val key = entry.url.ifBlank { "${entry.fileName}|${entry.mime}" }
                    val previous = result[key]
                    if (previous == null || (previous.description == null && entry.description != null)) {
                        result[key] = entry
                    }
                }
        }
    return result.values.toList()
}

private fun buildDeliveredEntry(
    document: UIMessagePart.Document,
    metadata: List<JsonObject>,
    index: Int,
): DeliveredFileEntry {
    val meta = metadata.firstOrNull {
        it["fileName"]?.jsonPrimitiveOrNull?.contentOrNull == document.fileName
    } ?: metadata.getOrNull(index)
    val fileName = meta?.get("fileName")?.jsonPrimitiveOrNull?.contentOrNull
        ?.takeIf { it.isNotBlank() }
        ?: document.fileName.ifBlank {
            document.url.substringAfterLast('/').ifBlank { "file" }
        }
    val mime = meta?.get("mime")?.jsonPrimitiveOrNull?.contentOrNull
        ?.takeIf { it.isNotBlank() }
        ?: document.mime.ifBlank { "application/octet-stream" }
    val metaSize = meta?.get("sizeBytes")?.jsonPrimitiveOrNull?.contentOrNull?.toLongOrNull()
        ?: meta?.get("sizeBytes")?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()?.toLong()
    val size = metaSize?.takeIf { it >= 0 } ?: localFileSize(document.url)
    val description = meta?.get("description")?.jsonPrimitiveOrNull?.contentOrNull
        ?.trim()?.takeIf { it.isNotEmpty() }
    return DeliveredFileEntry(
        url = document.url,
        fileName = fileName,
        mime = mime,
        sizeBytes = size,
        description = description,
    )
}

private fun localFileSize(url: String): Long? {
    if (!url.startsWith("file://")) return null
    return runCatching { File(Uri.parse(url).path ?: return null).takeIf { it.isFile }?.length() }.getOrNull()
}

/** 单条消息里所有文件交付的聚合大卡片：标题、折叠/展开、前几项摘要与全部列表。 */
@Composable
internal fun DeliveredFilesCard(
    entries: List<DeliveredFileEntry>,
    onOpen: (DeliveredFileEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (entries.isEmpty()) return
    var expanded by rememberSaveable(entries.size) { mutableStateOf(true) }
    var showAll by rememberSaveable(entries.size) { mutableStateOf(entries.size <= DEFAULT_VISIBLE_FILES) }
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "deliveredFilesChevron",
    )
    val actions = rememberDeliveredFileActions()
    val visibleEntries = if (showAll) entries else entries.take(DEFAULT_VISIBLE_FILES)
    val totalBytes = entries.mapNotNull { it.sizeBytes }.takeIf { it.isNotEmpty() }?.sum() ?: 0L
    val typeSummary = entries.map { fileTypeLabel(it) }.distinct().take(4).joinToString(" / ")

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = HugeIcons.FileImport,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.delivered_files_title, entries.size),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val summary = buildString {
                    append(typeSummary.ifBlank { stringResource(R.string.delivered_file_summary_empty) })
                    if (totalBytes > 0) {
                        append(" · ")
                        append(formatFileSize(totalBytes))
                    }
                }
                Text(
                    text = summary,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(
                onClick = { expanded = !expanded },
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    imageVector = HugeIcons.ArrowDown01,
                    contentDescription = stringResource(
                        if (expanded) R.string.file_edit_collapse else R.string.file_edit_expand
                    ),
                    modifier = Modifier
                        .size(18.dp)
                        .rotate(chevronRotation),
                )
            }
        }

        AnimatedVisibility(visible = expanded) {
            Column(modifier = Modifier.padding(bottom = 4.dp)) {
                visibleEntries.forEachIndexed { index, entry ->
                    if (index > 0) {
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                        )
                    }
                    DeliveredFileRow(
                        entry = entry,
                        onClick = { onOpen(entry) },
                        onSave = { actions.save(entry) },
                        onShare = { actions.share(entry) },
                    )
                }
                if (entries.size > DEFAULT_VISIBLE_FILES) {
                    TextButton(
                        onClick = { showAll = !showAll },
                        modifier = Modifier.padding(start = 4.dp),
                    ) {
                        Text(
                            text = if (showAll) {
                                stringResource(R.string.delivered_files_show_less)
                            } else {
                                stringResource(R.string.delivered_files_show_all, entries.size)
                            },
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
        }
    }
}

/** 聊天流里单独出现的文档附件（如用户上传的文件）也使用同一套大卡片视觉。 */
@Composable
internal fun ChatMessageDocumentCard(
    document: UIMessagePart.Document,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val entry = remember(document) {
        buildDeliveredEntry(document, emptyList(), 0)
    }
    val actions = rememberDeliveredFileActions()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainer),
    ) {
        DeliveredFileRow(
            entry = entry,
            onClick = onClick,
            onSave = { actions.save(entry) },
            onShare = { actions.share(entry) },
        )
    }
}

@Composable
private fun DeliveredFileRow(
    entry: DeliveredFileEntry,
    onClick: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 12.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = fileEditIconFor(entry.fileName),
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.fileName,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = buildString {
                    append(fileTypeLabel(entry))
                    append(" · ")
                    append(entry.sizeBytes?.let(::formatFileSize) ?: stringResource(R.string.delivered_file_size_unknown))
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            entry.description?.let { description ->
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(
            onClick = onSave,
            modifier = Modifier.size(40.dp),
        ) {
            Icon(
                imageVector = HugeIcons.FileImport,
                contentDescription = stringResource(R.string.delivered_file_save),
                modifier = Modifier.size(18.dp),
            )
        }
        IconButton(
            onClick = onShare,
            modifier = Modifier.size(40.dp),
        ) {
            Icon(
                imageVector = HugeIcons.Share08,
                contentDescription = stringResource(R.string.delivered_file_share),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

private class DeliveredFileActions(
    val save: (DeliveredFileEntry) -> Unit,
    val share: (DeliveredFileEntry) -> Unit,
)

@Composable
private fun rememberDeliveredFileActions(): DeliveredFileActions {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val toaster = LocalToaster.current
    var pendingSave by remember { mutableStateOf<DeliveredFileEntry?>(null) }
    val saveLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*"),
    ) { targetUri ->
        val entry = pendingSave.also { pendingSave = null } ?: return@rememberLauncherForActivityResult
        if (targetUri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val output = context.contentResolver.openOutputStream(targetUri)
                        ?: error("Cannot open destination")
                    openEntryStream(context, entry).use { input ->
                        output.use { stream -> input.copyTo(stream) }
                    }
                }
            }.onSuccess {
                toaster.show(context.getString(R.string.delivered_file_saved), type = ToastType.Success)
            }.onFailure { error ->
                toaster.show(
                    context.getString(R.string.delivered_file_save_failed, error.message ?: error.toString()),
                    type = ToastType.Error,
                )
            }
        }
    }
    return DeliveredFileActions(
        save = { entry ->
            pendingSave = entry
            saveLauncher.launch(entry.fileName)
        },
        share = { entry ->
            scope.launch {
                runCatching { shareDeliveredFile(context, entry) }
                    .onFailure { error ->
                        toaster.show(
                            context.getString(R.string.delivered_file_share_failed, error.message ?: error.toString()),
                            type = ToastType.Error,
                        )
                    }
            }
        },
    )
}

private suspend fun shareDeliveredFile(context: Context, entry: DeliveredFileEntry) {
    val shareUri = withContext(Dispatchers.IO) {
        val uri = entry.url.toUri()
        val file = when (uri.scheme) {
            "file", null -> uri.path?.let(::File)
            else -> null
        }
        if (file != null && file.isFile && isInsideAppStorage(context, file)) {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        } else {
            val dir = File(context.cacheDir, "delivered_share").apply { mkdirs() }
            val target = File(dir, safeFileName(entry.fileName))
            openEntryStream(context, entry).use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", target)
        }
    }
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = entry.mime.ifBlank { "application/octet-stream" }
        putExtra(Intent.EXTRA_STREAM, shareUri)
        putExtra(Intent.EXTRA_SUBJECT, entry.fileName)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, null))
}

private fun openEntryStream(context: Context, entry: DeliveredFileEntry): InputStream {
    val uri = entry.url.toUri()
    return when (uri.scheme) {
        "file", null -> File(uri.path ?: error("Invalid file path")).inputStream()
        "http", "https" -> URL(entry.url).openStream()
        else -> context.contentResolver.openInputStream(uri) ?: error("Cannot open file")
    }
}

private fun isInsideAppStorage(context: Context, file: File): Boolean = runCatching {
    val path = file.canonicalFile.toPath()
    path.startsWith(context.filesDir.canonicalFile.toPath()) ||
        path.startsWith(context.cacheDir.canonicalFile.toPath())
}.getOrDefault(false)

private fun safeFileName(name: String): String =
    name.substringAfterLast('/').substringAfterLast('\\')
        .replace(Regex("[^A-Za-z0-9._\\-\\u4e00-\\u9fff]"), "_")
        .ifBlank { "file" }

internal fun fileTypeLabel(entry: DeliveredFileEntry): String {
    val extension = entry.fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
    if (extension in setOf("md", "markdown")) return "Markdown"
    if (extension.isNotEmpty()) return extension.uppercase(Locale.ROOT)
    return entry.mime.substringAfter('/').substringBefore(';').uppercase(Locale.ROOT)
        .takeIf { it.isNotBlank() && it != "OCTET-STREAM" }
        ?: "FILE"
}

internal fun formatFileSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(Locale.ROOT, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format(Locale.ROOT, "%.1f MB", mb)
    return String.format(Locale.ROOT, "%.2f GB", mb / 1024.0)
}

private const val DEFAULT_VISIBLE_FILES = 4
