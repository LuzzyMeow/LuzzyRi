package me.rerere.rikkahub.ui.pages.knowledge

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.CodeSimple
import me.rerere.hugeicons.stroke.CodeXml
import me.rerere.hugeicons.stroke.Grid2x2
import me.rerere.hugeicons.stroke.Heading01
import me.rerere.hugeicons.stroke.Heading02
import me.rerere.hugeicons.stroke.Heading03
import me.rerere.hugeicons.stroke.LeftToRightBlockQuote
import me.rerere.hugeicons.stroke.LeftToRightListBullet
import me.rerere.hugeicons.stroke.LeftToRightListNumber
import me.rerere.hugeicons.stroke.Link01
import me.rerere.hugeicons.stroke.Omega
import me.rerere.hugeicons.stroke.Redo
import me.rerere.hugeicons.stroke.Table01
import me.rerere.hugeicons.stroke.TaskDone01
import me.rerere.hugeicons.stroke.TextBold
import me.rerere.hugeicons.stroke.TextFont
import me.rerere.hugeicons.stroke.TextItalic
import me.rerere.hugeicons.stroke.TextStrikethrough
import me.rerere.hugeicons.stroke.TextUnderline
import me.rerere.hugeicons.stroke.Undo
import me.rerere.rikkahub.R
import me.rerere.rikkahub.ui.pages.note.AntheiaNoteColors

// ---- Markdown 工具栏（§3.6 / §4.5）----
//
// 参考图给的是「双行 + 组间竖分隔线」的形态：第一行是字符样式与标题/列表/引用/代码块，
// 第二行是勾选框、公式、表格、网格、链接与撤销/重做。这里把它拆成两组 `MarkdownToolId`
// 列表，渲染与运算都走同一套纯函数（见本文件下半部分），纯函数有单测覆盖。

/** 一次工具栏点击针对正文做的运算种类。 */
internal enum class MarkdownToolKind { WRAP, UNDERLINE, LINE_PREFIX, BLOCK, HEADING, CHECKBOX }

/** 工具栏里的一个实际动作：算子在 [MarkdownToolbarAction]，外观由 [MarkdownToolId] 决定。 */
internal data class MarkdownToolbarAction(
    val id: MarkdownToolId,
    val labelRes: Int,
    val kind: MarkdownToolKind,
    val text: String = "",
    val suffix: String = "",
    val placeholder: String = "",
    val headingLevel: Int = 0,
)

/** 工具栏按钮的身份：外观、是否选中、以及点击后走哪种运算都看它。 */
internal enum class MarkdownToolId {
    BOLD, ITALIC, UNDERLINE, STRIKETHROUGH, INLINE_CODE,
    TEXT_STYLE, HEADING_1, HEADING_2, HEADING_3,
    BULLET_LIST, NUMBERED_LIST, QUOTE, CODE_BLOCK,
    CHECKBOX, MATH, TABLE, GRID, LINK,
    UNDO, REDO,
}

/**
 * 参考图第一行：字符样式 / 标题样式 / 列表 / 引用 / 代码块。
 * 分组边界即竖分隔线的位置。
 */
private val MARKDOWN_TOOLBAR_ROW_ONE: List<List<MarkdownToolId>> = listOf(
    listOf(
        MarkdownToolId.BOLD,
        MarkdownToolId.ITALIC,
        MarkdownToolId.UNDERLINE,
        MarkdownToolId.STRIKETHROUGH,
        MarkdownToolId.INLINE_CODE,
    ),
    listOf(
        MarkdownToolId.TEXT_STYLE,
        MarkdownToolId.HEADING_1,
        MarkdownToolId.HEADING_2,
        MarkdownToolId.HEADING_3,
    ),
    listOf(
        MarkdownToolId.BULLET_LIST,
        MarkdownToolId.NUMBERED_LIST,
        MarkdownToolId.QUOTE,
    ),
    listOf(MarkdownToolId.CODE_BLOCK),
)

/** 参考图第二行：勾选框 / 公式 / 表格 / 网格 / 链接 / 撤销 / 重做。 */
private val MARKDOWN_TOOLBAR_ROW_TWO: List<List<MarkdownToolId>> = listOf(
    listOf(
        MarkdownToolId.CHECKBOX,
        MarkdownToolId.MATH,
        MarkdownToolId.TABLE,
        MarkdownToolId.GRID,
        MarkdownToolId.LINK,
    ),
    listOf(
        MarkdownToolId.UNDO,
        MarkdownToolId.REDO,
    ),
)

/**
 * 下划线用的行内 HTML。
 *
 * 预览由 bettertext 解析：`MarkdownParserKt.inlineStyle()` 读元素的 `style` 属性交给
 * `MarkdownCssKt.parseSpanStyle()`，其中 `text-decoration` / `text-decoration-line` 经
 * `parseTextDecoration()` 命中 `underline` 后构造 `TextDecoration.Underline`。
 * 注意 `SKIPPED_TAGS` 里没有 `span`，所以 span 不会被丢弃；整段会被包成 `MarkdownInline.Styled`。
 * 写成常量而不是散在字面量里，是因为插入与「再点一次取消」必须逐字符一致。
 */
private const val MARKDOWN_UNDERLINE_OPEN = "<span style=\"text-decoration:underline\">"
private const val MARKDOWN_UNDERLINE_CLOSE = "</span>"

private val MARKDOWN_TOOLBAR_ACTIONS: List<MarkdownToolbarAction> = listOf(
    MarkdownToolbarAction(
        id = MarkdownToolId.BOLD,
        labelRes = R.string.knowledge_note_md_bold,
        kind = MarkdownToolKind.WRAP,
        text = "**",
        suffix = "**",
        placeholder = "bold",
    ),
    MarkdownToolbarAction(
        id = MarkdownToolId.ITALIC,
        labelRes = R.string.knowledge_note_md_italic,
        kind = MarkdownToolKind.WRAP,
        text = "*",
        suffix = "*",
        placeholder = "italic",
    ),
    // 下划线：Markdown 本身没有下划线语法，但预览用的 bettertext v0.1.6 会把行内
    // `<span style="…">` 的 CSS 解成 SpanStyle（MarkdownParserKt.inlineStyle →
    // MarkdownCssKt.parseSpanStyle → parseTextDecoration，`underline` 命中 TextDecoration.Underline），
    // 所以这里写行内 HTML，而不是 `__text__` 或 `<u>`。走独立的 UNDERLINE 种类是为了幂等：
    // 再次点击要能把已经包好的 span 拆掉。
    MarkdownToolbarAction(
        id = MarkdownToolId.UNDERLINE,
        labelRes = R.string.knowledge_note_md_underline,
        kind = MarkdownToolKind.UNDERLINE,
        text = MARKDOWN_UNDERLINE_OPEN,
        suffix = MARKDOWN_UNDERLINE_CLOSE,
        placeholder = "underline",
    ),
    MarkdownToolbarAction(
        id = MarkdownToolId.STRIKETHROUGH,
        labelRes = R.string.knowledge_note_md_strikethrough,
        kind = MarkdownToolKind.WRAP,
        text = "~~",
        suffix = "~~",
        placeholder = "text",
    ),
    MarkdownToolbarAction(
        id = MarkdownToolId.INLINE_CODE,
        labelRes = R.string.knowledge_note_md_code,
        kind = MarkdownToolKind.WRAP,
        text = "`",
        suffix = "`",
        placeholder = "code",
    ),
    MarkdownToolbarAction(
        id = MarkdownToolId.LINK,
        labelRes = R.string.knowledge_note_md_link,
        kind = MarkdownToolKind.WRAP,
        text = "[",
        suffix = "](https://)",
        placeholder = "link",
    ),
    MarkdownToolbarAction(
        id = MarkdownToolId.MATH,
        labelRes = R.string.knowledge_note_md_math,
        kind = MarkdownToolKind.WRAP,
        text = "$",
        suffix = "$",
        placeholder = "x",
    ),
    MarkdownToolbarAction(
        id = MarkdownToolId.HEADING_1,
        labelRes = R.string.knowledge_note_md_h1,
        kind = MarkdownToolKind.HEADING,
        headingLevel = 1,
    ),
    MarkdownToolbarAction(
        id = MarkdownToolId.HEADING_2,
        labelRes = R.string.knowledge_note_md_h2,
        kind = MarkdownToolKind.HEADING,
        headingLevel = 2,
    ),
    MarkdownToolbarAction(
        id = MarkdownToolId.HEADING_3,
        labelRes = R.string.knowledge_note_md_h3,
        kind = MarkdownToolKind.HEADING,
        headingLevel = 3,
    ),
    MarkdownToolbarAction(
        id = MarkdownToolId.BULLET_LIST,
        labelRes = R.string.knowledge_note_md_bullet_list,
        kind = MarkdownToolKind.LINE_PREFIX,
        text = "- ",
    ),
    MarkdownToolbarAction(
        id = MarkdownToolId.NUMBERED_LIST,
        labelRes = R.string.knowledge_note_md_numbered_list,
        kind = MarkdownToolKind.LINE_PREFIX,
        text = "1. ",
    ),
    MarkdownToolbarAction(
        id = MarkdownToolId.QUOTE,
        labelRes = R.string.knowledge_note_md_quote,
        kind = MarkdownToolKind.LINE_PREFIX,
        text = "> ",
    ),
    MarkdownToolbarAction(
        id = MarkdownToolId.CODE_BLOCK,
        labelRes = R.string.knowledge_note_md_code_block,
        kind = MarkdownToolKind.BLOCK,
        text = "```\n\n```",
    ),
    MarkdownToolbarAction(
        id = MarkdownToolId.CHECKBOX,
        labelRes = R.string.knowledge_note_md_checkbox,
        kind = MarkdownToolKind.CHECKBOX,
    ),
)

private fun markdownActionOf(id: MarkdownToolId): MarkdownToolbarAction? =
    MARKDOWN_TOOLBAR_ACTIONS.firstOrNull { it.id == id }

private fun markdownToolLabelRes(id: MarkdownToolId): Int = when (id) {
    MarkdownToolId.TEXT_STYLE -> R.string.knowledge_note_md_text_style
    MarkdownToolId.TABLE -> R.string.knowledge_note_md_table
    MarkdownToolId.GRID -> R.string.knowledge_note_md_grid
    MarkdownToolId.UNDO -> R.string.knowledge_note_md_undo
    MarkdownToolId.REDO -> R.string.knowledge_note_md_redo
    else -> requireNotNull(markdownActionOf(id)) { "no toolbar action for $id" }.labelRes
}

private fun markdownToolIcon(id: MarkdownToolId): ImageVector = when (id) {
    MarkdownToolId.BOLD -> HugeIcons.TextBold
    MarkdownToolId.ITALIC -> HugeIcons.TextItalic
    MarkdownToolId.UNDERLINE -> HugeIcons.TextUnderline
    MarkdownToolId.STRIKETHROUGH -> HugeIcons.TextStrikethrough
    MarkdownToolId.INLINE_CODE -> HugeIcons.CodeSimple
    MarkdownToolId.TEXT_STYLE -> HugeIcons.TextFont
    MarkdownToolId.HEADING_1 -> HugeIcons.Heading01
    MarkdownToolId.HEADING_2 -> HugeIcons.Heading02
    MarkdownToolId.HEADING_3 -> HugeIcons.Heading03
    MarkdownToolId.BULLET_LIST -> HugeIcons.LeftToRightListBullet
    MarkdownToolId.NUMBERED_LIST -> HugeIcons.LeftToRightListNumber
    MarkdownToolId.QUOTE -> HugeIcons.LeftToRightBlockQuote
    MarkdownToolId.CODE_BLOCK -> HugeIcons.CodeXml
    MarkdownToolId.CHECKBOX -> HugeIcons.TaskDone01
    MarkdownToolId.MATH -> HugeIcons.Omega
    MarkdownToolId.TABLE -> HugeIcons.Table01
    MarkdownToolId.GRID -> HugeIcons.Grid2x2
    MarkdownToolId.LINK -> HugeIcons.Link01
    MarkdownToolId.UNDO -> HugeIcons.Undo
    MarkdownToolId.REDO -> HugeIcons.Redo
}

// 28dp 按钮 × 13 个 + 3 条分隔线 ≈ 391dp，能放进常见 360–411dp 宽的手机；
// 更窄的屏幕由外层 `horizontalScroll` 兜底，不会把按钮压成 0 宽。
private val ToolbarButtonWidth = 40.dp
private val ToolbarButtonHeight = 40.dp
private val ToolbarIconSize = 20.dp
private val ToolbarSeparatorGap = 4.dp
private val ToolbarIconShape = RoundedCornerShape(8.dp)

/**
 * 双行 Markdown 工具栏。
 *
 * 工具栏只负责「点了哪个按钮」，真正的文本运算在 [applyMarkdownAction] /
 * [applyMarkdownHeadingLevel] 里完成；撤销/重做因为要动编辑历史，由调用方持有
 * [MarkdownEditHistory] 并通过 [onUndo] / [onRedo] 回调。
 */
@Composable
internal fun MarkdownToolbar(
    canUndo: Boolean,
    canRedo: Boolean,
    headingLevel: Int,
    noteColors: AntheiaNoteColors? = null,
    onAction: (MarkdownToolbarAction) -> Unit,
    onHeadingLevel: (Int) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val columnLabel = stringResource(R.string.knowledge_note_md_table_column)
    val tableAction = MarkdownToolbarAction(
        id = MarkdownToolId.TABLE,
        labelRes = R.string.knowledge_note_md_table,
        kind = MarkdownToolKind.BLOCK,
        text = markdownTableSkeleton(columns = 2, rows = 2, columnLabel = columnLabel),
    )
    val gridAction = MarkdownToolbarAction(
        id = MarkdownToolId.GRID,
        labelRes = R.string.knowledge_note_md_grid,
        kind = MarkdownToolKind.BLOCK,
        text = markdownTableSkeleton(columns = 3, rows = 3, columnLabel = columnLabel),
    )

    val handleClick: (MarkdownToolId) -> Unit = { id ->
        when (id) {
            MarkdownToolId.HEADING_1 -> onHeadingLevel(1)
            MarkdownToolId.HEADING_2 -> onHeadingLevel(2)
            MarkdownToolId.HEADING_3 -> onHeadingLevel(3)
            MarkdownToolId.TABLE -> onAction(tableAction)
            MarkdownToolId.GRID -> onAction(gridAction)
            MarkdownToolId.UNDO -> onUndo()
            MarkdownToolId.REDO -> onRedo()
            MarkdownToolId.TEXT_STYLE -> Unit // 由 TextStyle 下拉菜单自身处理
            else -> markdownActionOf(id)?.let(onAction)
        }
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = noteColors?.surface ?: MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            MarkdownToolbarRow(
                groups = MARKDOWN_TOOLBAR_ROW_ONE,
                headingLevel = headingLevel,
                canUndo = canUndo,
                canRedo = canRedo,
                noteColors = noteColors,
                onHeadingLevel = onHeadingLevel,
                onClick = handleClick,
            )
            MarkdownToolbarRow(
                groups = MARKDOWN_TOOLBAR_ROW_TWO,
                headingLevel = headingLevel,
                canUndo = canUndo,
                canRedo = canRedo,
                noteColors = noteColors,
                onHeadingLevel = onHeadingLevel,
                onClick = handleClick,
            )
        }
    }
}

@Composable
private fun MarkdownToolbarRow(
    groups: List<List<MarkdownToolId>>,
    headingLevel: Int,
    canUndo: Boolean,
    canRedo: Boolean,
    noteColors: AntheiaNoteColors?,
    onHeadingLevel: (Int) -> Unit,
    onClick: (MarkdownToolId) -> Unit,
) {
    Row(
        modifier = Modifier.height(ToolbarButtonHeight),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        groups.forEachIndexed { groupIndex, group ->
            if (groupIndex > 0) {
                MarkdownToolbarSeparator(noteColors)
            }
            group.forEach { id ->
                if (id == MarkdownToolId.TEXT_STYLE) {
                    TextStyleMenuButton(
                        headingLevel = headingLevel,
                        noteColors = noteColors,
                        onPick = onHeadingLevel,
                    )
                } else {
                    val enabled = when (id) {
                        MarkdownToolId.UNDO -> canUndo
                        MarkdownToolId.REDO -> canRedo
                        else -> true
                    }
                    val selected = when (id) {
                        MarkdownToolId.HEADING_1 -> headingLevel == 1
                        MarkdownToolId.HEADING_2 -> headingLevel == 2
                        MarkdownToolId.HEADING_3 -> headingLevel == 3
                        else -> false
                    }
                    // 下划线按钮用行内 HTML 实现（见 MARKDOWN_TOOLBAR_ACTIONS），和 B/I 一样是普通可用按钮。
                    val description = stringResource(markdownToolLabelRes(id))
                    MarkdownToolbarButton(
                        icon = markdownToolIcon(id),
                        description = description,
                        enabled = enabled,
                        selected = selected,
                        noteColors = noteColors,
                        onClick = { onClick(id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun MarkdownToolbarSeparator(noteColors: AntheiaNoteColors?) {
    Box(
        modifier = Modifier
            .padding(horizontal = ToolbarSeparatorGap)
            .width(1.dp)
            .height(20.dp)
            .background(noteColors?.border ?: MaterialTheme.colorScheme.outlineVariant),
    )
}

@Composable
private fun MarkdownToolbarButton(
    icon: ImageVector,
    description: String,
    enabled: Boolean,
    selected: Boolean,
    noteColors: AntheiaNoteColors?,
    onClick: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val containerColor = if (selected) {
        noteColors?.surfaceAlt ?: colorScheme.secondaryContainer
    } else {
        Color.Transparent
    }
    val contentColor = if (selected) {
        noteColors?.text ?: colorScheme.onSecondaryContainer
    } else {
        noteColors?.textMuted ?: colorScheme.onSurfaceVariant
    }

    Box(
        modifier = Modifier
            .size(width = ToolbarButtonWidth, height = ToolbarButtonHeight)
            .clip(ToolbarIconShape)
            .background(containerColor)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics {
                contentDescription = description
                if (!enabled) disabled()
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(ToolbarIconSize),
            tint = contentColor,
        )
    }
}

/** 「文字样式」按钮：点开一个 正文 / 标题1 / 标题2 / 标题3 的下拉。 */
@Composable
private fun TextStyleMenuButton(
    headingLevel: Int,
    noteColors: AntheiaNoteColors?,
    onPick: (Int) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        MarkdownToolbarButton(
            icon = HugeIcons.TextFont,
            description = stringResource(R.string.knowledge_note_md_text_style),
            enabled = true,
            selected = expanded || headingLevel > 0,
            noteColors = noteColors,
            onClick = { expanded = true },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            listOf(
                R.string.knowledge_note_md_text_style_body to 0,
                R.string.knowledge_note_md_h1 to 1,
                R.string.knowledge_note_md_h2 to 2,
                R.string.knowledge_note_md_h3 to 3,
            ).forEach { (labelRes, level) ->
                DropdownMenuItem(
                    text = { Text(stringResource(labelRes)) },
                    onClick = {
                        expanded = false
                        onPick(level)
                    },
                )
            }
        }
    }
}

/** 把一次工具栏点击应用回 [state]：读当前选区 → 纯函数运算 → 写回正文与选区。 */
internal fun applyMarkdownAction(state: TextFieldState, action: MarkdownToolbarAction) {
    val edit = when (action.kind) {
        MarkdownToolKind.WRAP -> wrapMarkdownSelection(
            text = state.text.toString(),
            selectionStart = state.selection.start,
            selectionEnd = state.selection.end,
            prefix = action.text,
            suffix = action.suffix,
            placeholder = action.placeholder,
        )

        MarkdownToolKind.UNDERLINE -> toggleMarkdownUnderline(
            text = state.text.toString(),
            selectionStart = state.selection.start,
            selectionEnd = state.selection.end,
            placeholder = action.placeholder,
        )

        MarkdownToolKind.LINE_PREFIX -> toggleMarkdownLinePrefix(
            text = state.text.toString(),
            selectionStart = state.selection.start,
            selectionEnd = state.selection.end,
            prefix = action.text,
        )

        MarkdownToolKind.BLOCK -> insertMarkdownBlock(
            text = state.text.toString(),
            cursor = state.selection.end,
            block = action.text,
        )

        MarkdownToolKind.HEADING -> setMarkdownHeadingLevel(
            text = state.text.toString(),
            selectionStart = state.selection.start,
            selectionEnd = state.selection.end,
            level = action.headingLevel,
        )

        MarkdownToolKind.CHECKBOX -> toggleMarkdownCheckbox(
            text = state.text.toString(),
            selectionStart = state.selection.start,
            selectionEnd = state.selection.end,
        )
    }
    applyMarkdownEdit(state, edit)
}

/** 把标题级别（0 = 正文）应用到当前选区所在行。 */
internal fun applyMarkdownHeadingLevel(state: TextFieldState, level: Int) {
    applyMarkdownEdit(
        state,
        setMarkdownHeadingLevel(
            text = state.text.toString(),
            selectionStart = state.selection.start,
            selectionEnd = state.selection.end,
            level = level,
        ),
    )
}

private fun applyMarkdownEdit(state: TextFieldState, edit: MarkdownEdit) {
    state.setTextAndPlaceCursorAtEnd(edit.text)
    // TextFieldState.selection 是只读的，必须走 edit {}；用 this.selection 避免和外层局部变量重名
    state.edit {
        this.selection = TextRange(edit.selectionStart, edit.selectionEnd)
    }
}

// ---- 纯函数（§3.6 / §4.5，全部有单测）----

/**
 * 下划线开关：选中文本外面没有下划线 span 时包一层，已经包着时拆掉。
 *
 * 为什么不用 [wrapMarkdownSelection] 直接加：那个函数只做「加」，连点两次会得到
 * `<span…><span…>text</span></span>`，和 B/I 的 toggle 语义不一致。
 *
 * 判定「已经包着」的规则（都是为了在编辑器里连点两次能干净还原）：
 * - 选区本身正好是 `<span…>…</span>`（光标落在整段上）；
 * - 选区紧邻的左右两侧正好是下划线开标签与闭标签（用户只选了中间的文字）。
 * 开标签允许 `text-decoration:underline` 与 `text-decoration-line:underline`、
 * 以及属性值里的空格差异，因为用户可能手改过。
 */
fun toggleMarkdownUnderline(
    text: String,
    selectionStart: Int,
    selectionEnd: Int,
    placeholder: String,
): MarkdownEdit {
    val start = selectionStart.coerceIn(0, text.length)
    val end = selectionEnd.coerceIn(0, text.length)
    val from = minOf(start, end)
    val to = maxOf(start, end)

    // 1) 选区已经把整对 span 选进来了：去掉标签，选区收缩到正文
    val selected = text.substring(from, to)
    val innerMatch = UNDERLINE_WRAPPED.find(selected)
    if (innerMatch != null && innerMatch.range.first == 0 && innerMatch.range.last == selected.lastIndex) {
        val inner = innerMatch.groupValues[2]
        val newText = text.substring(0, from) + inner + text.substring(to)
        return MarkdownEdit(
            text = newText,
            selectionStart = from,
            selectionEnd = from + inner.length,
        )
    }

    // 2) 选区两侧正好是开/闭标签（只选了中间文字）：去掉这两段标签
    val openBefore = underlineOpenTagEndingAt(text, from)
    val closeMatch = UNDERLINE_CLOSE_TAG.find(text.substring(to))
    if (openBefore != null && closeMatch != null) {
        // closeMatch 用 `^` 锚定在 to 上，所以闭标签就是 [to, to + 长度)
        val newText = text.removeRange(to, to + closeMatch.value.length)
            .removeRange(openBefore, from)
        val removedBefore = from - openBefore
        return MarkdownEdit(
            text = newText,
            selectionStart = from - removedBefore,
            selectionEnd = to - removedBefore,
        )
    }

    // 3) 没有下划线：和 wrapMarkdownSelection 一样包一层，选区落在正文上
    val body = selected.ifEmpty { placeholder }
    val newText = text.substring(0, from) + MARKDOWN_UNDERLINE_OPEN + body +
        MARKDOWN_UNDERLINE_CLOSE + text.substring(to)
    val bodyStart = from + MARKDOWN_UNDERLINE_OPEN.length
    return MarkdownEdit(
        text = newText,
        selectionStart = bodyStart,
        selectionEnd = bodyStart + body.length,
    )
}

/**
 * 一段下划线开标签。属性里只认下划线声明，`:underline` 后面允许跟别的装饰值
 * （例如 `underline line-through`）；大小写不敏感，因为 HTML 标签名与 CSS 关键字都允许大写。
 */
private const val UNDERLINE_OPEN_PATTERN =
    "<span\\s+style\\s*=\\s*\"[^\"]*text-decoration(?:-line)?\\s*:\\s*underline[^\"]*\"\\s*>"

/** 完整的一对下划线 span（`.*?` 不跨层贪婪，配合 DOT_MATCHES_ALL 允许正文里有换行）。 */
private val UNDERLINE_WRAPPED = Regex(
    "($UNDERLINE_OPEN_PATTERN)(.*?)</span\\s*>",
    setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
)

private val UNDERLINE_OPEN_TAG = Regex(
    "$UNDERLINE_OPEN_PATTERN\$",
    RegexOption.IGNORE_CASE,
)

private val UNDERLINE_CLOSE_TAG = Regex("^</span\\s*>", RegexOption.IGNORE_CASE)

/**
 * 如果 [text] 在 [end] 处正好结束一个下划线开标签，返回该标签的起始下标；否则返回 null。
 * 只看紧邻的一段，避免把远处的 span 误判成本次选区的外壳。
 */
private fun underlineOpenTagEndingAt(text: String, end: Int): Int? {
    if (end <= 0) return null
    // 开标签里不会有 `<`，所以最后一个 `<` 就是候选标签的起点
    val tagStart = text.lastIndexOf('<', end - 1)
    if (tagStart < 0) return null
    if (!UNDERLINE_OPEN_TAG.matches(text.substring(tagStart, end))) return null
    return tagStart
}

private val MARKDOWN_HEADING_PREFIX = Regex("^(#{1,6}) ")

/** 光标所在行现有的标题级别（`# ` = 1 … `###### ` = 6），没有标题标记返回 0。 */
fun markdownHeadingLevelAt(text: String, cursor: Int): Int {
    val at = cursor.coerceIn(0, text.length)
    val lineStart = text.lastIndexOf('\n', at - 1) + 1
    val line = text.substring(lineStart, text.indexOf('\n', at).let { if (it < 0) text.length else it })
    val match = MARKDOWN_HEADING_PREFIX.find(line) ?: return 0
    return match.groupValues[1].length
}

/**
 * 把选区覆盖的行改成 [level] 级标题（0 = 正文，去掉标题标记）。
 *
 * 和 [toggleMarkdownLinePrefix] 的区别：标题是「替换」而不是「叠加」，
 * 所以 `## 标题` 上点 H1 得到 `# 标题`，而不是 `# ## 标题`。
 */
fun setMarkdownHeadingLevel(
    text: String,
    selectionStart: Int,
    selectionEnd: Int,
    level: Int,
): MarkdownEdit {
    val start = selectionStart.coerceIn(0, text.length)
    val end = selectionEnd.coerceIn(0, text.length)
    val from = minOf(start, end)
    val to = maxOf(start, end)
    val lineStart = text.lastIndexOf('\n', from - 1) + 1
    val lineEnd = text.indexOf('\n', to).let { if (it < 0) text.length else it }
    val block = text.substring(lineStart, lineEnd)
    val lines = block.split('\n')
    val prefix = if (level <= 0) "" else "#".repeat(level.coerceAtMost(6)) + " "

    var firstLineDelta = 0
    val rewritten = lines.mapIndexed { index, line ->
        val existing = MARKDOWN_HEADING_PREFIX.find(line)
        val content = if (existing != null) line.substring(existing.value.length) else line
        val updated = if (content.isBlank()) line else prefix + content
        if (index == 0) firstLineDelta = updated.length - line.length
        updated
    }

    val rewrittenBlock = rewritten.joinToString("\n")
    val newText = text.substring(0, lineStart) + rewrittenBlock + text.substring(lineEnd)
    val blockEnd = lineStart + rewrittenBlock.length
    val totalDelta = rewrittenBlock.length - block.length
    return MarkdownEdit(
        text = newText,
        selectionStart = (from + firstLineDelta).coerceIn(lineStart, blockEnd),
        selectionEnd = (to + totalDelta).coerceIn(lineStart, blockEnd),
    )
}

/**
 * 勾选框：`- [x] 已完成` → 去掉标记；`- [ ] 未完成` → 勾上；其它行 → 变成未完成的勾选框。
 *
 * 渲染器不绘制复选框控件，但写进去的是标准 GFM 任务清单语法，预览里仍是一条清单项。
 */
fun toggleMarkdownCheckbox(
    text: String,
    selectionStart: Int,
    selectionEnd: Int,
): MarkdownEdit {
    val start = selectionStart.coerceIn(0, text.length)
    val end = selectionEnd.coerceIn(0, text.length)
    val from = minOf(start, end)
    val to = maxOf(start, end)
    val lineStart = text.lastIndexOf('\n', from - 1) + 1
    val lineEnd = text.indexOf('\n', to).let { if (it < 0) text.length else it }
    val block = text.substring(lineStart, lineEnd)

    var firstLineDelta = 0
    val rewritten = block.split('\n').mapIndexed { index, line ->
        val updated = when {
            line.startsWith(CHECKBOX_DONE) -> line.removePrefix(CHECKBOX_DONE)
            line.startsWith(CHECKBOX_OPEN) -> CHECKBOX_DONE + line.removePrefix(CHECKBOX_OPEN)
            line.startsWith("- ") -> CHECKBOX_OPEN + line.removePrefix("- ")
            line.isBlank() -> line
            else -> CHECKBOX_OPEN + line
        }
        if (index == 0) firstLineDelta = updated.length - line.length
        updated
    }.joinToString("\n")

    val newText = text.substring(0, lineStart) + rewritten + text.substring(lineEnd)
    val blockEnd = lineStart + rewritten.length
    val totalDelta = rewritten.length - block.length
    return MarkdownEdit(
        text = newText,
        selectionStart = (from + firstLineDelta).coerceIn(lineStart, blockEnd),
        selectionEnd = (to + totalDelta).coerceIn(lineStart, blockEnd),
    )
}

private const val CHECKBOX_OPEN = "- [ ] "
private const val CHECKBOX_DONE = "- [x] "

/** 生成 GFM 表格骨架：表头用 [columnLabel] 编号，正文行留空等用户填。 */
fun markdownTableSkeleton(columns: Int, rows: Int, columnLabel: String): String {
    val cols = columns.coerceIn(1, 8)
    val bodyRows = rows.coerceIn(0, 20)
    fun row(cell: (Int) -> String): String =
        (1..cols).joinToString(separator = " | ", prefix = "| ", postfix = " |", transform = cell)

    return buildString {
        append(row { index -> "$columnLabel $index" }).append('\n')
        append(row { "---" })
        if (bodyRows > 0) {
            append('\n')
            repeat(bodyRows) { rowIndex ->
                if (rowIndex > 0) append('\n')
                append(row { "" })
            }
        }
    }
}

/**
 * 编辑历史（撤销/重做）。
 *
 * `TextFieldState` 没有可编程的 undo/redo，所以这里按「正文快照」维护两条栈：
 * [record] 在正文变化前记下上一版，[undo] 回退并压入 [redo]，[redo] 反向回放。
 * 同时按条数与总字符数封顶，避免百万字笔记把内存吃满。
 */
class MarkdownEditHistory(
    private val maxEntries: Int = 60,
    private val maxChars: Int = 200_000,
) {
    private val past = ArrayDeque<String>()
    private val future = ArrayDeque<String>()
    private var pastChars = 0

    val canUndo: Boolean get() = past.isNotEmpty()
    val canRedo: Boolean get() = future.isNotEmpty()

    /** 记下变化前的正文；新编辑会丢弃所有可重做状态。 */
    fun record(previousText: String) {
        future.clear()
        if (past.lastOrNull() == previousText) return
        past.addLast(previousText)
        pastChars += previousText.length
        trimPast()
    }

    /** 回退一步，返回上一版正文；没有可撤销内容时返回 null。 */
    fun undo(currentText: String): String? {
        val previous = past.removeLastOrNull() ?: return null
        pastChars -= previous.length
        future.addLast(currentText)
        return previous
    }

    /** 前进一步，返回下一版正文；没有可重做内容时返回 null。 */
    fun redo(currentText: String): String? {
        val next = future.removeLastOrNull() ?: return null
        past.addLast(currentText)
        pastChars += currentText.length
        trimPast()
        return next
    }

    fun clear() {
        past.clear()
        future.clear()
        pastChars = 0
    }

    private fun trimPast() {
        while (past.size > maxEntries || (pastChars > maxChars && past.size > 1)) {
            pastChars -= past.removeFirst().length
        }
    }
}
