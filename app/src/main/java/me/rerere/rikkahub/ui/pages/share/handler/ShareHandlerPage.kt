package me.rerere.rikkahub.ui.pages.share.handler

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.files.ChatFileCopy
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.ui.components.message.tools.fileEditIconFor
import me.rerere.rikkahub.ui.components.message.tools.formatFileSize
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.utils.base64Encode
import me.rerere.rikkahub.utils.navigateToChatPage
import me.rerere.rikkahub.utils.plus
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import org.koin.core.parameter.parametersOf
import java.io.File
import java.util.Locale

private data class StagedShareFile(
    val copy: ChatFileCopy,
    val sizeBytes: Long,
)

@Composable
fun ShareHandlerPage(text: String, files: List<String>, chatId: String) {
    val vm: ShareHandlerVM = koinViewModel(parameters = { parametersOf(text) })
    val settings by vm.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val navController = LocalNavController.current
    val filesManager: FilesManager = koinInject()

    val stagedByUri = remember { mutableStateMapOf<String, StagedShareFile>() }
    val failedByUri = remember { mutableStateMapOf<String, String>() }
    val attempted = remember { mutableSetOf<String>() }
    var importing by remember { mutableStateOf(files.isNotEmpty()) }
    var importAttempt by remember { mutableStateOf(0) }

    // 收到分享后立刻把 content:// 流式拷贝到应用私有目录：
    // 这样临时读权限被收回或进程被回收后，导航状态里留下的也是可读的本地文件 URI。
    LaunchedEffect(files, importAttempt) {
        val pending = files.filter { raw ->
            raw !in stagedByUri && (raw !in attempted || raw in failedByUri)
        }
        if (pending.isEmpty()) {
            importing = false
            return@LaunchedEffect
        }
        importing = true
        pending.forEach { raw ->
            attempted += raw
            failedByUri.remove(raw)
        }
        val uris = pending.map { it.toUri() }
        val copies = withContext(Dispatchers.IO) {
            filesManager.createChatFileCopies(uris)
        }
        val stagedFiles = withContext(Dispatchers.IO) {
            copies.map { copy ->
                val size = copy.uri.path?.let { runCatching { File(it).length() }.getOrNull() } ?: 0L
                StagedShareFile(copy, size)
            }
        }
        stagedFiles.forEach { stagedFile ->
            stagedByUri[stagedFile.copy.sourceUri.toString()] = stagedFile
        }
        val copiedSources = stagedFiles.mapTo(mutableSetOf()) { it.copy.sourceUri.toString() }
        val failures = withContext(Dispatchers.IO) {
            pending.filterNot { it in copiedSources }.map { raw ->
                val uri = raw.toUri()
                raw to (filesManager.getFileNameFromUri(uri) ?: uri.lastPathSegment ?: raw)
            }
        }
        failures.forEach { (raw, name) -> failedByUri[raw] = name }
        importing = false
    }

    val stagedFiles = files.mapNotNull { stagedByUri[it] }
    val failedNames = files.mapNotNull { failedByUri[it] }
    val canSelectAssistant = !importing && (files.isEmpty() || stagedFiles.isNotEmpty())

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(R.string.share_handler_page_title))
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = innerPadding + PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (vm.shareText.isNotBlank()) {
                item {
                    Card {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp)
                        ) {
                            Text(
                                text = vm.shareText,
                                maxLines = 10,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }

            if (importing) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                        )
                        Text(
                            text = stringResource(R.string.share_handler_importing),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }

            if (failedNames.isNotEmpty()) {
                item {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.share_handler_import_failed),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = stringResource(R.string.share_handler_import_failed_reason),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            failedNames.forEach { name ->
                                Text(
                                    text = name,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            TextButton(
                                onClick = {
                                    importAttempt += 1
                                },
                                enabled = !importing,
                            ) {
                                Text(stringResource(R.string.share_handler_retry))
                            }
                        }
                    }
                }
            }

            if (stagedFiles.isNotEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.share_handler_files_count, stagedFiles.size),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                items(stagedFiles, key = { it.copy.uri.toString() }) { file ->
                    Card {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = fileEditIconFor(file.copy.fileName),
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = file.copy.fileName,
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${shareFileTypeLabel(file.copy)} · ${formatFileSize(file.sizeBytes)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            items(settings.assistants) { assistant ->
                Surface(
                    onClick = {
                        val ready = files.mapNotNull { stagedByUri[it] }
                        if (importing || (files.isNotEmpty() && ready.isEmpty())) return@Surface
                        scope.launch {
                            vm.updateAssistant(assistant.id)
                            navigateToChatPage(
                                navigator = navController,
                                chatId = kotlin.uuid.Uuid.parse(chatId),
                                initText = vm.shareText.base64Encode(),
                                initFiles = ready.map { it.copy.uri },
                                initFileNames = ready.map { it.copy.fileName },
                                initFileMimes = ready.map { it.copy.mimeType },
                                acceptsExternalShares = true,
                            )
                        }
                    },
                    enabled = canSelectAssistant,
                    tonalElevation = 4.dp,
                    shape = MaterialTheme.shapes.medium
                ) {
                    ListItem(
                        headlineContent = {
                            Text(
                                text = assistant.name.ifEmpty {
                                    stringResource(R.string.assistant_page_default_assistant)
                                },
                                maxLines = 1
                            )
                        },
                    )
                }
            }
        }
    }
}

private fun shareFileTypeLabel(copy: ChatFileCopy): String {
    val extension = copy.fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
    if (extension.isNotEmpty()) return extension.uppercase(Locale.ROOT)
    return copy.mimeType.substringAfter('/').substringBefore(';').uppercase(Locale.ROOT)
        .takeIf { it.isNotBlank() && it != "OCTET-STREAM" }
        ?: "FILE"
}
