package me.rerere.rikkahub.ui.pages.knowledge

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.hugeicons.stroke.Edit01
import me.rerere.hugeicons.stroke.Eye
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.db.entity.KnowledgeItemEntity
import me.rerere.rikkahub.data.db.entity.KnowledgeNoteEntity
import me.rerere.rikkahub.ui.components.richtext.MarkdownBlock
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.theme.JetbrainsMono
import me.rerere.ui.components.RikkaConfirmDialog
import java.util.UUID

/**
 * 笔记编辑器（`docs/knowledge-base-ui.md` §3.6 / §4.5）。
 *
 * 标题（必填，空则保存禁用）+ Markdown 正文 + 工具栏 + 预览切换。
 * 新建时 `itemId == null`：保存时先建 `knowledge_item`（type = note）再写正文。
 *
 * 正文用 `TextFieldState` 持有，工具栏直接操作它的 `selection`（有选区包裹、无选区插入并选中占位）；
 * 文本运算本身在 [wrapMarkdownSelection] / [toggleMarkdownLinePrefix] / [insertMarkdownBlock] 里，已单测。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KnowledgeNoteEditorPage(
    baseId: String,
    itemId: String? = null,
    parentId: String? = null,
) {
    val repository = rememberKnowledgeRepository()
    val context = LocalContext.current
    val navController = LocalNavController.current
    val scope = rememberCoroutineScope()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val snackbarHostState = remember { SnackbarHostState() }
    val focusRequester = remember { FocusRequester() }

    val bodyState = remember(itemId) { TextFieldState() }
    var title by rememberSaveable(itemId) { mutableStateOf("") }
    var loaded by rememberSaveable(itemId) { mutableStateOf(itemId == null) }
    var saving by remember { mutableStateOf(false) }
    var previewMode by rememberSaveable { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    // 撤销/重做的历史：TextFieldState 没有可编程 undo，只能自己记正文快照
    val history = remember(itemId) { MarkdownEditHistory() }
    var canUndo by remember(itemId) { mutableStateOf(false) }
    var canRedo by remember(itemId) { mutableStateOf(false) }
    // 撤销/重做写回正文时的期望值队列：正文观察者命中就跳过一次记录
    val undoExpectations = remember(itemId) { ArrayDeque<String>() }

    // 载入已有笔记正文
    LaunchedEffect(itemId) {
        if (itemId == null || loaded) return@LaunchedEffect
        val item = repository.getItem(itemId)
        title = item?.title.orEmpty()
        bodyState.setTextAndPlaceCursorAtEnd(repository.getNote(itemId).orEmpty())
        loaded = true
    }

    // 正文每变一版就记进历史；撤销/重做写回正文时用 undoExpectation 跳过重复记录
    LaunchedEffect(loaded, bodyState) {
        if (!loaded) return@LaunchedEffect
        var baseline = bodyState.text.toString()
        history.clear()
        canUndo = false
        canRedo = false
        snapshotFlow { bodyState.text.toString() }.collect { text ->
            if (text == baseline) return@collect
            if (undoExpectations.firstOrNull() == text) {
                undoExpectations.removeFirst()
                baseline = text
                return@collect
            }
            undoExpectations.clear()
            history.record(baseline)
            baseline = text
            canUndo = history.canUndo
            canRedo = history.canRedo
        }
    }

    val body = bodyState.text.toString()
    val canSave = title.isNotBlank() && body.isNotBlank() && !saving && loaded
    val headingLevel = markdownHeadingLevelAt(body, bodyState.selection.start)
    val savedText = stringResource(R.string.knowledge_note_saved)
    val tooLongText = stringResource(R.string.knowledge_note_too_long, KnowledgeNoteEntity.MAX_MARKDOWN_LENGTH)

    fun save() {
        if (!canSave) return
        if (body.length > KnowledgeNoteEntity.MAX_MARKDOWN_LENGTH) {
            scope.launch { snackbarHostState.showSnackbar(tooLongText) }
            return
        }
        saving = true
        scope.launch {
            runCatching {
                val now = System.currentTimeMillis()
                val id = itemId ?: UUID.randomUUID().toString().also { newId ->
                    repository.createItem(
                        KnowledgeItemEntity(
                            id = newId,
                            baseId = baseId,
                            parentId = parentId,
                            type = KnowledgeItemEntity.TYPE_NOTE,
                            title = title.trim(),
                            createdAt = now,
                            updatedAt = now,
                        )
                    )
                }
                if (itemId != null) {
                    repository.getItem(itemId)?.let { existing ->
                        if (existing.title != title.trim()) {
                            repository.updateItem(existing.copy(title = title.trim()))
                        }
                    }
                }
                repository.upsertNote(id, body)
            }.onSuccess {
                snackbarHostState.showSnackbar(savedText)
            }.onFailure {
                snackbarHostState.showSnackbar(context.getString(R.string.knowledge_note_save_failed, it.message.orEmpty()))
            }
            saving = false
        }
    }

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = {
                    Text(
                        if (itemId == null) {
                            stringResource(R.string.knowledge_note_new_title)
                        } else {
                            stringResource(R.string.knowledge_note_edit_title)
                        }
                    )
                },
                navigationIcon = {
                    // 有未保存内容时先确认再离开（BackButton 固定走 popBackStack，这里自带确认逻辑）
                    FilledTonalIconButton(
                        onClick = {
                            if (body.isNotBlank() || title.isNotBlank()) {
                                confirmDiscard = true
                            } else {
                                navController.popBackStack()
                            }
                        },
                        shapes = IconButtonDefaults.shapes(),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        ),
                    ) {
                        Icon(
                            imageVector = HugeIcons.ArrowLeft01,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { previewMode = !previewMode }) {
                        Icon(
                            imageVector = if (previewMode) HugeIcons.Edit01 else HugeIcons.Eye,
                            contentDescription = stringResource(R.string.knowledge_note_md_preview_toggle),
                        )
                    }
                    TextButton(enabled = canSave, onClick = { save() }) {
                        Text(stringResource(R.string.knowledge_save))
                    }
                },
                scrollBehavior = scrollBehavior,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding(),
        ) {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text(stringResource(R.string.knowledge_title_label)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )

            if (previewMode) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                ) {
                    if (body.isBlank()) {
                        Text(
                            text = stringResource(R.string.knowledge_note_preview_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        MarkdownBlock(content = body, modifier = Modifier.fillMaxWidth())
                    }
                }
            } else {
                MarkdownEditArea(
                    state = bodyState,
                    focusRequester = focusRequester,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 16.dp),
                )
                MarkdownToolbar(
                    canUndo = canUndo,
                    canRedo = canRedo,
                    headingLevel = headingLevel,
                    onAction = { action ->
                        applyMarkdownAction(bodyState, action)
                        focusRequester.requestFocus()
                    },
                    onHeadingLevel = { level ->
                        applyMarkdownHeadingLevel(bodyState, level)
                        focusRequester.requestFocus()
                    },
                    onUndo = {
                        history.undo(bodyState.text.toString())?.let { previous ->
                            undoExpectations.addLast(previous)
                            bodyState.setTextAndPlaceCursorAtEnd(previous)
                            canUndo = history.canUndo
                            canRedo = history.canRedo
                            focusRequester.requestFocus()
                        }
                    },
                    onRedo = {
                        history.redo(bodyState.text.toString())?.let { next ->
                            undoExpectations.addLast(next)
                            bodyState.setTextAndPlaceCursorAtEnd(next)
                            canUndo = history.canUndo
                            canRedo = history.canRedo
                            focusRequester.requestFocus()
                        }
                    },
                )
            }
        }
    }

    // 有未保存内容时返回先确认（§4.5）
    BackHandler(enabled = body.isNotBlank() || title.isNotBlank()) { confirmDiscard = true }

    RikkaConfirmDialog(
        show = confirmDiscard,
        title = stringResource(R.string.knowledge_note_discard_title),
        confirmText = stringResource(R.string.knowledge_note_discard_confirm),
        dismissText = stringResource(R.string.cancel),
        onConfirm = {
            confirmDiscard = false
            navController.popBackStack()
        },
        onDismiss = { confirmDiscard = false },
    ) {
        Text(stringResource(R.string.knowledge_note_discard_title))
    }
}

/**
 * 正文输入区：`BasicTextField(TextFieldState)` + 等宽字体（§3.6）。
 * 大段 Markdown 用等宽更易对齐列表与代码块。
 */
@Composable
private fun MarkdownEditArea(
    state: TextFieldState,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surface, MaterialTheme.shapes.large)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large)
            .padding(12.dp),
    ) {
        if (state.text.isEmpty()) {
            Text(
                text = stringResource(R.string.knowledge_note_body_placeholder),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        BasicTextField(
            state = state,
            modifier = Modifier
                .fillMaxSize()
                .focusRequester(focusRequester),
            textStyle = MaterialTheme.typography.bodyMedium.copy(
                color = MaterialTheme.colorScheme.onSurface,
                fontFamily = JetbrainsMono,
            ),
            lineLimits = TextFieldLineLimits.MultiLine(),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        )
    }
}
