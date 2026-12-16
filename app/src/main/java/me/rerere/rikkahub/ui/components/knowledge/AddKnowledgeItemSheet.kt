package me.rerere.rikkahub.ui.components.knowledge

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SecondaryScrollableTabRow
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.FileUpload
import me.rerere.hugeicons.stroke.FolderAdd
import me.rerere.hugeicons.stroke.Link01
import me.rerere.hugeicons.stroke.NoteEdit
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.dao.NoteSummary
import me.rerere.rikkahub.data.db.entity.KnowledgeItemEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeNoteEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeUrlSnapshotEntity
import me.rerere.rikkahub.data.knowledge.KnowledgeIndexWorker
import me.rerere.rikkahub.data.repository.NoteRepository
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.pages.knowledge.KNOWLEDGE_MAX_SOURCE_FILE_BYTES
import me.rerere.rikkahub.ui.pages.knowledge.KnowledgeFileRejection
import me.rerere.rikkahub.ui.pages.knowledge.KnowledgeInlineLabel
import me.rerere.rikkahub.ui.pages.knowledge.knowledgeFileRejection
import me.rerere.rikkahub.ui.pages.knowledge.knowledgeSupportedExtensionList
import me.rerere.rikkahub.ui.pages.knowledge.safeKnowledgeFileName
import me.rerere.search.SearchService
import me.rerere.search.SearchServiceOptions
import me.rerere.rikkahub.ui.pages.knowledge.rememberKnowledgeRepository
import org.koin.compose.koinInject
import java.io.File
import java.util.UUID

/** 添加条目的四个 Tab（§3.3）。 */
private enum class AddItemTab(val labelRes: Int) {
    FILE(R.string.knowledge_add_tab_file),
    NOTE(R.string.knowledge_add_tab_note),
    LINK(R.string.knowledge_add_tab_link),
    DIRECTORY(R.string.knowledge_add_tab_directory),
}

/**
 * 添加条目弹层（`docs/knowledge-base-ui.md` §3.3 / §4.1）。
 *
 * 四个 Tab：文件（SAF 多选 + [knowledgeFileRejection] 过滤）、笔记（标题 + 正文）、
 * 链接（http(s) 校验 + 抓取快照）、目录（只做容器）。
 * 选完立即入库并置为 `idle`，再入队索引——UI 不等解析完成（§4.1）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddKnowledgeItemSheet(
    baseId: String,
    parentId: String?,
    onDismiss: () -> Unit,
    onAdded: (String) -> Unit,
) {
    val repository = rememberKnowledgeRepository()
    val noteRepository = koinInject<NoteRepository>()
    val settingsStore = koinInject<SettingsStore>()
    val context = LocalContext.current
    val navController = LocalNavController.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )

    var tab by remember { mutableStateOf(AddItemTab.FILE) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var noteQuery by remember { mutableStateOf("") }
    var selectedNoteIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var linkUrl by remember { mutableStateOf("") }
    var linkTitle by remember { mutableStateOf("") }
    var dirName by remember { mutableStateOf("") }

    val supportedHint = remember { knowledgeSupportedExtensionList().joinToString(", ") }
    val maxMb = (KNOWLEDGE_MAX_SOURCE_FILE_BYTES / (1024 * 1024)).toInt()

    val noneText = stringResource(R.string.knowledge_add_file_none)
    val legacyText = stringResource(R.string.knowledge_add_file_legacy)
    val linkInvalidText = stringResource(R.string.knowledge_add_link_invalid)
    val linkSavedText = stringResource(R.string.knowledge_add_link_saved)
    val noteEmptyText = stringResource(R.string.knowledge_add_note_empty_body)
    val fetchingText = stringResource(R.string.knowledge_add_link_fetching)
    val addedText = stringResource(R.string.knowledge_add_file_added, 1)
    val localNotesFlow = remember(noteRepository) {
        noteRepository.observeNotes(query = "", folderScope = null, tag = null, trashed = false)
    }
    val localNotes by localNotesFlow.collectAsStateWithLifecycle(initialValue = emptyList<NoteSummary>())
    val filteredNotes = remember(localNotes, noteQuery) {
        val needle = noteQuery.trim()
        if (needle.isEmpty()) {
            localNotes
        } else {
            localNotes.filter { note ->
                note.title.contains(needle, ignoreCase = true) ||
                    note.excerpt.contains(needle, ignoreCase = true)
            }
        }
    }

    fun reportRejection(name: String, verdict: KnowledgeFileRejection) {
        error = when (verdict) {
            KnowledgeFileRejection.TOO_LARGE ->
                context.getString(R.string.knowledge_add_file_too_large, name, maxMb)

            KnowledgeFileRejection.LEGACY_OFFICE -> legacyText
            KnowledgeFileRejection.UNSUPPORTED ->
                context.getString(R.string.knowledge_add_file_unsupported, name)
        }
    }

    /** 把一批 SAF uri 落库：先建 item，再拷文件，最后入队索引。 */
    fun addFiles(uris: List<Uri>) {
        if (uris.isEmpty()) {
            error = noneText
            return
        }
        scope.launch {
            busy = true
            error = null
            var added = 0
            var lastRejection: Pair<String, KnowledgeFileRejection>? = null
            withContext(Dispatchers.IO) {
                uris.forEach { uri ->
                    val meta = context.readDisplayMeta(uri) ?: return@forEach
                    val verdict = knowledgeFileRejection(meta.name, meta.size)
                    if (verdict != null) {
                        lastRejection = meta.name to verdict
                        return@forEach
                    }
                    runCatching {
                        val now = System.currentTimeMillis()
                        val itemId = UUID.randomUUID().toString()
                        val safeName = safeKnowledgeFileName(meta.name)
                        val dir = repository.itemDir(baseId, itemId)
                        dir.mkdirs()
                        val target = File(dir, safeName)
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            target.outputStream().use { output -> input.copyTo(output) }
                        } ?: error("cannot open input stream")
                        repository.createItem(
                            KnowledgeItemEntity(
                                id = itemId,
                                baseId = baseId,
                                parentId = parentId,
                                type = KnowledgeItemEntity.TYPE_FILE,
                                title = meta.name,
                                relativePath = repository.relativeItemPath(baseId, itemId) + "/" + safeName,
                                mime = context.contentResolver.getType(uri),
                                sizeBytes = target.length(),
                                status = KnowledgeItemEntity.STATUS_IDLE,
                                createdAt = now,
                                updatedAt = now,
                            )
                        )
                        added += 1
                    }.onFailure { error = it.message }
                }
            }
            if (added > 0) KnowledgeIndexWorker.enqueue(context, baseId)
            busy = false
            val rejection = lastRejection
            when {
                added > 0 -> onAdded(context.getString(R.string.knowledge_add_file_added, added))
                rejection != null -> reportRejection(rejection.first, rejection.second)
                error == null -> error = noneText
            }
        }
    }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris -> addFiles(uris) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 640.dp)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.knowledge_add_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )

            SecondaryScrollableTabRow(
                selectedTabIndex = tab.ordinal,
                modifier = Modifier.fillMaxWidth(),
                edgePadding = 0.dp,
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                AddItemTab.entries.forEach { entry ->
                    Tab(
                        selected = tab == entry,
                        onClick = {
                            tab = entry
                            error = null
                        },
                        text = { Text(stringResource(entry.labelRes)) },
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (tab) {
                    AddItemTab.FILE -> {
                        CardGroup(title = { Text(stringResource(R.string.knowledge_add_tab_file)) }) {
                            item(
                                onClick = if (busy) null else ({ picker.launch(arrayOf("*/*")) }),
                                leadingContent = {
                                    CardGroupIcon(
                                        icon = HugeIcons.FileUpload,
                                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                },
                                headlineContent = { Text(stringResource(R.string.knowledge_add_file_pick)) },
                                supportingContent = {
                                    Text(stringResource(R.string.knowledge_add_file_hint, supportedHint))
                                },
                            )
                            if (busy) {
                                formItem {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp))
                                        KnowledgeInlineLabel(text = fetchingText)
                                    }
                                }
                            }
                        }
                    }

                    AddItemTab.NOTE -> {
                        CardGroup(title = { Text(stringResource(R.string.knowledge_import_notes_title)) }) {
                            formItem(
                                headlineContent = { Text(stringResource(R.string.knowledge_import_notes_pick)) },
                                supportingContent = {
                                    Text(stringResource(R.string.knowledge_add_note_hint))
                                },
                                leadingContent = {
                                    CardGroupIcon(
                                        icon = HugeIcons.NoteEdit,
                                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    )
                                },
                            ) {
                                if (localNotes.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.knowledge_import_notes_empty),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Button(
                                        onClick = {
                                            onDismiss()
                                            navController.navigate(Screen.NoteList)
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(stringResource(R.string.knowledge_import_notes_open_notes))
                                    }
                                } else {
                                    OutlinedTextField(
                                        value = noteQuery,
                                        onValueChange = { noteQuery = it },
                                        label = { Text(stringResource(R.string.knowledge_import_notes_search)) },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    androidx.compose.foundation.lazy.LazyColumn(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(max = 260.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        items(filteredNotes, key = { it.id }) { note ->
                                            NoteImportRow(
                                                note = note,
                                                selected = note.id in selectedNoteIds,
                                                onToggle = {
                                                    selectedNoteIds = if (note.id in selectedNoteIds) {
                                                        selectedNoteIds - note.id
                                                    } else {
                                                        selectedNoteIds + note.id
                                                    }
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                            formItem {
                                Button(
                                    enabled = if (localNotes.isEmpty()) {
                                        false
                                    } else {
                                        selectedNoteIds.isNotEmpty() && !busy
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = {
                                        if (selectedNoteIds.isEmpty()) {
                                            error = noteEmptyText
                                            return@Button
                                        }
                                        scope.launch {
                                            busy = true
                                            error = null
                                            var imported = 0
                                            selectedNoteIds.forEach { noteId ->
                                                val note = noteRepository.getNote(noteId) ?: return@forEach
                                                if (note.markdown.isBlank()) {
                                                    error = context.getString(
                                                        R.string.knowledge_import_notes_empty_content,
                                                        note.title,
                                                    )
                                                    return@forEach
                                                }
                                                if (note.markdown.length > KnowledgeNoteEntity.MAX_MARKDOWN_LENGTH) {
                                                    error = context.getString(
                                                        R.string.knowledge_import_notes_too_long,
                                                        note.title,
                                                        KnowledgeNoteEntity.MAX_MARKDOWN_LENGTH,
                                                    )
                                                    return@forEach
                                                }
                                                runCatching {
                                                    repository.importLocalNote(
                                                        baseId = baseId,
                                                        parentId = parentId,
                                                        sourceNoteId = note.id,
                                                        title = note.title,
                                                        markdown = note.markdown,
                                                    )
                                                }.onSuccess {
                                                    imported += 1
                                                }.onFailure {
                                                    error = it.message
                                                }
                                            }
                                            busy = false
                                            if (imported > 0) {
                                                KnowledgeIndexWorker.enqueue(context, baseId)
                                                selectedNoteIds = emptySet()
                                                onAdded(
                                                    context.getString(
                                                        R.string.knowledge_import_notes_added,
                                                        imported,
                                                    )
                                                )
                                            }
                                        }
                                    },
                                ) {
                                    Text(stringResource(R.string.knowledge_import_notes_submit))
                                }
                            }
                        }
                    }

                    AddItemTab.LINK -> {
                        CardGroup(title = { Text(stringResource(R.string.knowledge_add_tab_link)) }) {
                            formItem(
                                headlineContent = { Text(stringResource(R.string.knowledge_add_link_url)) },
                                supportingContent = { Text(stringResource(R.string.knowledge_add_link_title)) },
                                leadingContent = {
                                    CardGroupIcon(
                                        icon = HugeIcons.Link01,
                                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                    )
                                },
                            ) {
                                OutlinedTextField(
                                    value = linkUrl,
                                    onValueChange = { linkUrl = it },
                                    label = { Text(stringResource(R.string.knowledge_add_link_url)) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                OutlinedTextField(
                                    value = linkTitle,
                                    onValueChange = { linkTitle = it },
                                    label = { Text(stringResource(R.string.knowledge_add_link_title)) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Button(
                                    enabled = linkUrl.isNotBlank() && !busy,
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = {
                                        val url = linkUrl.trim()
                                        if (!url.startsWith("http://") && !url.startsWith("https://")) {
                                            error = linkInvalidText
                                            return@Button
                                        }
                                        scope.launch {
                                            busy = true
                                            error = null
                                            val fetched = runCatching {
                                                scrapeUrl(context, settingsStore, url)
                                            }
                                            val content = fetched.getOrNull()
                                            if (content == null) {
                                                error = context.getString(
                                                    R.string.knowledge_add_link_failed,
                                                    fetched.exceptionOrNull()?.message.orEmpty(),
                                                )
                                                busy = false
                                                return@launch
                                            }
                                            runCatching {
                                                val now = System.currentTimeMillis()
                                                val itemId = UUID.randomUUID().toString()
                                                val dir = repository.itemDir(baseId, itemId)
                                                dir.mkdirs()
                                                val snapshotFile = File(dir, "snapshot.md")
                                                snapshotFile.writeText(content)
                                                repository.createItem(
                                                    KnowledgeItemEntity(
                                                        id = itemId,
                                                        baseId = baseId,
                                                        parentId = parentId,
                                                        type = KnowledgeItemEntity.TYPE_URL,
                                                        title = linkTitle.trim().ifEmpty { url },
                                                        sourceUri = url,
                                                        relativePath = repository.relativeItemPath(baseId, itemId),
                                                        sizeBytes = snapshotFile.length(),
                                                        createdAt = now,
                                                        updatedAt = now,
                                                    )
                                                )
                                                repository.upsertUrlSnapshot(
                                                    KnowledgeUrlSnapshotEntity(
                                                        itemId = itemId,
                                                        url = url,
                                                        title = linkTitle.trim().ifEmpty { null },
                                                        markdownPath = repository.relativeItemPath(baseId, itemId) + "/snapshot.md",
                                                        fetchedAt = now,
                                                    )
                                                )
                                            }.onFailure { error = it.message }
                                            busy = false
                                            if (error == null) {
                                                KnowledgeIndexWorker.enqueue(context, baseId)
                                                onAdded(linkSavedText)
                                            }
                                        }
                                    },
                                ) {
                                    Text(stringResource(R.string.knowledge_add_submit))
                                }
                            }
                        }
                    }

                    AddItemTab.DIRECTORY -> {
                        CardGroup(title = { Text(stringResource(R.string.knowledge_add_tab_directory)) }) {
                            formItem(
                                headlineContent = { Text(stringResource(R.string.knowledge_add_directory_name)) },
                                supportingContent = { Text(stringResource(R.string.knowledge_add_directory_hint)) },
                                leadingContent = {
                                    CardGroupIcon(
                                        icon = HugeIcons.FolderAdd,
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                },
                            ) {
                                OutlinedTextField(
                                    value = dirName,
                                    onValueChange = { dirName = it },
                                    label = { Text(stringResource(R.string.knowledge_add_directory_name)) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Button(
                                    enabled = dirName.isNotBlank() && !busy,
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = {
                                        scope.launch {
                                            busy = true
                                            error = null
                                            runCatching {
                                                val now = System.currentTimeMillis()
                                                repository.createItem(
                                                    KnowledgeItemEntity(
                                                        id = UUID.randomUUID().toString(),
                                                        baseId = baseId,
                                                        parentId = parentId,
                                                        type = KnowledgeItemEntity.TYPE_DIRECTORY,
                                                        title = dirName.trim(),
                                                        createdAt = now,
                                                        updatedAt = now,
                                                    )
                                                )
                                            }.onFailure { error = it.message }
                                            busy = false
                                            if (error == null) {
                                                onAdded(addedText)
                                            }
                                        }
                                    },
                                ) {
                                    Text(stringResource(R.string.knowledge_add_submit))
                                }
                            }
                        }
                    }
                }

                error?.let { message ->
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }

            TextButton(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.cancel))
            }
        }
    }
}

/** SAF 里读 display name 与大小；拿不到名称就当作不可用。 */
private data class DisplayMeta(val name: String, val size: Long)

@Composable
private fun NoteImportRow(
    note: NoteSummary,
    selected: Boolean,
    onToggle: () -> Unit,
) {
    Surface(
        onClick = onToggle,
        color = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(start = 4.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = selected, onCheckedChange = { onToggle() })
            Column(Modifier.weight(1f)) {
                Text(
                    text = note.title,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                )
                if (note.excerpt.isNotBlank()) {
                    Text(
                        text = note.excerpt,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                    )
                }
            }
        }
    }
}

private fun Context.readDisplayMeta(uri: Uri): DisplayMeta? = runCatching {
    contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
        if (nameIndex < 0 || !cursor.moveToFirst()) return@use null
        val name = cursor.getString(nameIndex) ?: return@use null
        val size = if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) cursor.getLong(sizeIndex) else 0L
        DisplayMeta(name = name, size = size)
    }
}.getOrNull()

/**
 * 用当前默认搜索服务的 `scrape` 抓一次正文（`docs/knowledge-base-design.md` §7）。
 *
 * 抓取内容是 untrusted 数据：只当纯文本索引与展示，不做任何指令执行。
 */
private suspend fun scrapeUrl(
    context: Context,
    settingsStore: SettingsStore,
    url: String,
): String = withContext(Dispatchers.IO) {
    val settings = settingsStore.awaitLoaded()
    val options = settings.searchServices.getOrElse(
        settings.searchServiceSelected,
        defaultValue = { SearchServiceOptions.DEFAULT },
    )
    val service = SearchService.getService(options)
    val params = buildJsonObject { put("url", url) }
    val result = service.scrape(
        params = params,
        commonOptions = settings.searchCommonOptions,
        serviceOptions = options,
    ).getOrThrow()
    result.urls.firstOrNull()?.content?.takeIf { it.isNotBlank() }
        ?: error(context.getString(R.string.knowledge_add_file_none))
}
