package me.rerere.rikkahub.ui.pages.note

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.LinkInteractionListener
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import me.rerere.bettertext.highlight.HighlightTextColorPalette
import me.rerere.bettertext.markdown.ListItem
import me.rerere.bettertext.markdown.MarkdownBlock
import me.rerere.bettertext.markdown.MarkdownInline
import me.rerere.bettertext.markdown.TableCell
import me.rerere.bettertext.markdown.parseMarkdown
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.hugeicons.stroke.Copy01
import me.rerere.hugeicons.stroke.Download01
import me.rerere.hugeicons.stroke.Tick01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.notes.noteTableToCsv
import me.rerere.rikkahub.data.notes.noteTableToTsv
import me.rerere.rikkahub.data.notes.rewriteWikiLinksForPreview
import me.rerere.rikkahub.ui.components.ui.ImagePreviewDialog
import me.rerere.rikkahub.ui.components.richtext.CodeHighlightText
import me.rerere.rikkahub.ui.components.richtext.MathBlock
import me.rerere.rikkahub.ui.components.richtext.Mermaid
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.theme.JetbrainsMono
import me.rerere.ui.toast.ToastType
import kotlinx.coroutines.delay

internal enum class NoteCalloutKind(val label: String, val glyph: String) {
    NOTE("Note", "i"),
    TIP("Tip", "✓"),
    IMPORTANT("Important", "!"),
    WARNING("Warning", "!"),
    CAUTION("Caution", "×"),
}

private const val ANTHEIA_CALLOUT_START = "\uE000"
private const val ANTHEIA_CALLOUT_END = "\uE001"

private val CalloutLineRegex = Regex(
    """^(\s{0,3}>\s*)\[!(NOTE|TIP|IMPORTANT|WARNING|CAUTION)](\s*)(.*)$""",
    RegexOption.IGNORE_CASE,
)
private val CalloutMarkerRegex = Regex(
    """^\s*${ANTHEIA_CALLOUT_START}(NOTE|TIP|IMPORTANT|WARNING|CAUTION)${ANTHEIA_CALLOUT_END}\s*""",
    RegexOption.IGNORE_CASE,
)
private val LegacyCalloutMarkerRegex = Regex(
    """^\s*\[!(NOTE|TIP|IMPORTANT|WARNING|CAUTION)]\s*""",
    RegexOption.IGNORE_CASE,
)
private val FenceOpenRegex = Regex("""^\s{0,3}(`{3,}|~{3,})""")

/**
 * Antheia-MD 风格的笔记正文渲染器。
 *
 * 解析仍由 BetterText 完成，块级排版则按 antheia-typeset 的规则自行绘制：
 * 标题比例与 H1/H2 下划线、引用竖条与提示块、任务列表、表格横向滚动、
 * 代码块语言/复制、公式与图片缩放，以及 16sp/1.5 行高的正文节奏。
 */
@Composable
internal fun AntheiaNoteMarkdown(
    markdown: String,
    modifier: Modifier = Modifier,
    onLinkClick: (String) -> Unit,
    onToggleTask: ((Int) -> Unit)? = null,
    leadingSpace: androidx.compose.ui.unit.Dp = 0.dp,
) {
    val colors = rememberAntheiaNoteColors()
    val source = remember(markdown) {
        protectAntheiaCallouts(rewriteWikiLinksForPreview(markdown))
    }
    val document = remember(source) { parseMarkdown(source) }
    val bodyStyle = remember(colors) {
        TextStyle(
            color = colors.text,
            fontSize = AntheiaNoteMetrics.bodySize,
            lineHeight = AntheiaNoteMetrics.bodyLineHeight,
            letterSpacing = (-0.01).em,
        )
    }
    val taskCounter = remember(document) { intArrayOf(0) }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        document.blocks.forEachIndexed { index, block ->
            AntheiaBlock(
                block = block,
                colors = colors,
                bodyStyle = bodyStyle,
                taskCounter = taskCounter,
                onToggleTask = onToggleTask,
                onLinkClick = onLinkClick,
                modifier = Modifier.fillMaxWidth().then(
                    if (index == 0) {
                        if (leadingSpace > 0.dp) Modifier.padding(top = leadingSpace) else Modifier
                    } else {
                        Modifier.padding(top = blockTopMargin(block))
                    },
                ),
            )
            if (index != document.blocks.lastIndex) {
                Spacer(Modifier.height(blockBottomMargin(block)))
            }
        }
    }
}

/**
 * 单行 Markdown 行内渲染，供 Antheia 风格表格单元格在非编辑状态使用，
 * 与正文共用同一套行内样式、链接处理与代码/公式高亮。
 */
@Composable
internal fun AntheiaInlineMarkdown(
    markdown: String,
    colors: AntheiaNoteColors,
    style: TextStyle,
    onLinkClick: (String) -> Unit,
    textAlign: TextAlign? = null,
    modifier: Modifier = Modifier,
) {
    val source = remember(markdown) {
        protectAntheiaCallouts(rewriteWikiLinksForPreview(markdown))
    }
    val document = remember(source) { parseMarkdown(source) }
    val inline = remember(document) {
        document.blocks.flatMap { block ->
            when (block) {
                is MarkdownBlock.Paragraph -> block.content
                is MarkdownBlock.Heading -> block.content
                else -> emptyList()
            }
        }
    }
    if (inline.isEmpty()) {
        Text(
            text = markdown,
            style = if (textAlign != null) style.copy(textAlign = textAlign) else style,
            modifier = modifier.fillMaxWidth(),
        )
    } else {
        AntheiaInlineContent(
            content = inline,
            colors = colors,
            style = style,
            onLinkClick = onLinkClick,
            textAlign = textAlign,
            modifier = modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun AntheiaBlock(
    block: MarkdownBlock,
    colors: AntheiaNoteColors,
    bodyStyle: TextStyle,
    taskCounter: IntArray,
    onToggleTask: ((Int) -> Unit)?,
    onLinkClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tight = false
    when (block) {
        is MarkdownBlock.Heading -> AntheiaHeading(block, colors, onLinkClick, modifier)
        is MarkdownBlock.Paragraph -> AntheiaParagraph(block, colors, bodyStyle, onLinkClick, modifier)
        is MarkdownBlock.CodeBlock -> AntheiaCodeBlock(block, colors, modifier)
        is MarkdownBlock.Quote -> AntheiaQuote(block, colors, bodyStyle, taskCounter, onToggleTask, onLinkClick, modifier)
        is MarkdownBlock.ListBlock -> AntheiaList(block, colors, bodyStyle, taskCounter, onToggleTask, onLinkClick, modifier)
        is MarkdownBlock.Table -> AntheiaTable(block, colors, onLinkClick, modifier)
        is MarkdownBlock.Divider -> HorizontalDivider(
            modifier = modifier,
            thickness = 4.dp,
            color = colors.hr,
        )
        is MarkdownBlock.Details -> AntheiaDetails(block, colors, bodyStyle, taskCounter, onToggleTask, onLinkClick, modifier)
        is MarkdownBlock.Container -> AntheiaBlocks(
            blocks = block.children,
            colors = colors,
            bodyStyle = bodyStyle,
            taskCounter = taskCounter,
            onToggleTask = onToggleTask,
            onLinkClick = onLinkClick,
            tight = tight,
            modifier = modifier,
        )
        else -> Unit
    }
}

private fun blockTopMargin(block: MarkdownBlock): androidx.compose.ui.unit.Dp = when (block) {
    is MarkdownBlock.Heading -> 24.dp
    is MarkdownBlock.Divider -> 24.dp
    else -> 0.dp
}

private fun blockBottomMargin(block: MarkdownBlock): androidx.compose.ui.unit.Dp = when (block) {
    is MarkdownBlock.Divider -> 24.dp
    is MarkdownBlock.Heading -> 16.dp
    else -> 16.dp
}

@Composable
private fun AntheiaBlocks(
    blocks: List<MarkdownBlock>,
    colors: AntheiaNoteColors,
    bodyStyle: TextStyle,
    taskCounter: IntArray,
    onToggleTask: ((Int) -> Unit)?,
    onLinkClick: (String) -> Unit,
    tight: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        blocks.forEachIndexed { index, child ->
            val top = if (index == 0) 0.dp else when (child) {
                is MarkdownBlock.ListBlock -> if (tight) 4.dp else 16.dp
                else -> if (tight) 0.dp else 0.dp
            }
            val bottom = if (index == blocks.lastIndex) 0.dp else when (child) {
                is MarkdownBlock.Paragraph -> if (tight) 0.dp else 16.dp
                is MarkdownBlock.ListBlock -> if (tight) 4.dp else 16.dp
                is MarkdownBlock.Heading -> 16.dp
                is MarkdownBlock.Divider -> 24.dp
                else -> 16.dp
            }
            AntheiaBlock(
                block = child,
                colors = colors,
                bodyStyle = bodyStyle,
                taskCounter = taskCounter,
                onToggleTask = onToggleTask,
                onLinkClick = onLinkClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = top),
            )
            if (bottom > 0.dp) Spacer(Modifier.height(bottom))
        }
    }
}

@Composable
private fun AntheiaHeading(
    block: MarkdownBlock.Heading,
    colors: AntheiaNoteColors,
    onLinkClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val level = block.level.coerceIn(1, 6)
    val size = AntheiaNoteMetrics.headingSize(level)
    val style = TextStyle(
        color = if (level == 6) colors.textMuted else colors.heading,
        fontSize = size.sp,
        lineHeight = (size * 1.25f).sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.01).em,
    )
    Column(modifier = modifier) {
        AntheiaInlineContent(
            content = block.content,
            colors = colors,
            style = style,
            onLinkClick = onLinkClick,
            modifier = Modifier.fillMaxWidth(),
        )
        if (level <= 2) {
            Spacer(Modifier.height((size * 0.3f).dp))
            HorizontalDivider(thickness = 1.dp, color = colors.border)
        }
    }
}

@Composable
private fun AntheiaParagraph(
    block: MarkdownBlock.Paragraph,
    colors: AntheiaNoteColors,
    bodyStyle: TextStyle,
    onLinkClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val displayMath = block.content.singleOrNull() as? MarkdownInline.Math
    if (displayMath != null && displayMath.display) {
        val enableLatex = LocalSettings.current.displaySetting.enableLatexRendering
        if (enableLatex) {
            MathBlock(
                latex = displayMath.formula,
                modifier = modifier.fillMaxWidth(),
                fontSize = (AntheiaNoteMetrics.bodySize.value * 1.1f).sp,
            )
        } else {
            Text(
                text = "$${displayMath.formula}$$",
                modifier = modifier,
                style = bodyStyle.copy(fontFamily = JetbrainsMono, color = colors.mathFg),
            )
        }
        return
    }
    AntheiaInlineContent(
        content = block.content,
        colors = colors,
        style = bodyStyle,
        onLinkClick = onLinkClick,
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
private fun AntheiaQuote(
    block: MarkdownBlock.Quote,
    colors: AntheiaNoteColors,
    bodyStyle: TextStyle,
    taskCounter: IntArray,
    onToggleTask: ((Int) -> Unit)?,
    onLinkClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val callout = detectAntheiaCallout(block.children)
    if (callout != null) {
        val (kind, children) = callout
        val bg: Color
        val bar: Color
        val fg: Color
        when (kind) {
            NoteCalloutKind.NOTE -> { bg = colors.calloutNoteBg; bar = colors.calloutNoteBar; fg = colors.calloutNoteFg }
            NoteCalloutKind.TIP -> { bg = colors.calloutTipBg; bar = colors.calloutTipBar; fg = colors.calloutTipFg }
            NoteCalloutKind.IMPORTANT -> { bg = colors.calloutImportantBg; bar = colors.calloutImportantBar; fg = colors.calloutImportantFg }
            NoteCalloutKind.WARNING -> { bg = colors.calloutWarningBg; bar = colors.calloutWarningBar; fg = colors.calloutWarningFg }
            NoteCalloutKind.CAUTION -> { bg = colors.calloutCautionBg; bar = colors.calloutCautionBar; fg = colors.calloutCautionFg }
        }
        Row(
            modifier = modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .clip(RoundedCornerShape(topStart = 0.dp, bottomStart = 0.dp, topEnd = 6.dp, bottomEnd = 6.dp))
                .background(bg),
        ) {
            Box(Modifier.width(4.dp).fillMaxHeight().background(bar))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
            ) {
                Text(
                    text = "${kind.glyph}  ${kind.label}",
                    style = bodyStyle.copy(color = bar, fontWeight = FontWeight.Bold),
                )
                Spacer(Modifier.height(4.dp))
                AntheiaBlocks(
                    blocks = children,
                    colors = colors,
                    bodyStyle = bodyStyle,
                    taskCounter = taskCounter,
                    onToggleTask = onToggleTask,
                    onLinkClick = onLinkClick,
                    tight = false,
                )
            }
        }
        return
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
    ) {
        Box(Modifier.width(4.dp).fillMaxHeight().background(colors.quoteBar))
        AntheiaBlocks(
            blocks = block.children,
            colors = colors,
            bodyStyle = bodyStyle.copy(color = colors.quoteText),
            taskCounter = taskCounter,
            onToggleTask = onToggleTask,
            onLinkClick = onLinkClick,
            tight = false,
            modifier = Modifier
                .weight(1f)
                .padding(start = 16.dp),
        )
    }
}

internal fun detectAntheiaCallout(
    children: List<MarkdownBlock>,
): Pair<NoteCalloutKind, List<MarkdownBlock>>? {
    val first = children.firstOrNull() as? MarkdownBlock.Paragraph ?: return null
    val textIndex = first.content.indexOfFirst {
        it is MarkdownInline.Text && (
            CalloutMarkerRegex.containsMatchIn(it.text) ||
                LegacyCalloutMarkerRegex.containsMatchIn(it.text)
            )
    }
    if (textIndex < 0) return null
    val text = first.content[textIndex] as MarkdownInline.Text
    val match = CalloutMarkerRegex.find(text.text) ?: LegacyCalloutMarkerRegex.find(text.text) ?: return null
    val kind = when (match.groupValues[1].uppercase()) {
        "NOTE" -> NoteCalloutKind.NOTE
        "TIP" -> NoteCalloutKind.TIP
        "IMPORTANT" -> NoteCalloutKind.IMPORTANT
        "WARNING" -> NoteCalloutKind.WARNING
        "CAUTION" -> NoteCalloutKind.CAUTION
        else -> return null
    }
    val remainingText = text.text.substring(match.range.last + 1).trimStart('\n', '\r')
    val remainingContent = buildList {
        if (remainingText.isNotBlank()) add(MarkdownInline.Text(remainingText))
        addAll(first.content.drop(textIndex + 1))
    }
    val newChildren = buildList {
        if (remainingContent.isNotEmpty()) {
            add(MarkdownBlock.Paragraph(remainingContent, first.style))
        }
        addAll(children.drop(1))
    }
    return kind to newChildren
}

/**
 * BetterText 会将 GFM `[!NOTE]` 提示语法直接降级为普通段落并丢弃种类。
 * 在解析前将类型改成私有区标记，既保留普通引用块结构，又让渲染器能恢复
 * Antheia-MD 的提示块外观；代码围栏中的示例保持原样。
 */
internal fun protectAntheiaCallouts(markdown: String): String {
    if (!markdown.contains("[!")) return markdown
    val lines = markdown.split("\n")
    var fenceChar: Char? = null
    var fenceLength = 0
    val transformed = lines.map { rawLine ->
        val line = rawLine.trimEnd('\r')
        val carriage = if (rawLine.endsWith('\r')) "\r" else ""
        val fenceMatch = FenceOpenRegex.find(line)
        if (fenceChar == null) {
            if (fenceMatch != null) {
                val run = fenceMatch.groupValues[1]
                fenceChar = run.first()
                fenceLength = run.length
                return@map rawLine
            }
        } else {
            if (fenceMatch != null) {
                val run = fenceMatch.groupValues[1]
                if (run.first() == fenceChar && run.length >= fenceLength && line.trim() == run) {
                    fenceChar = null
                    fenceLength = 0
                }
            }
            return@map rawLine
        }
        val match = CalloutLineRegex.matchEntire(line) ?: return@map rawLine
        val prefix = match.groupValues[1]
        val kind = match.groupValues[2].uppercase()
        val spacing = match.groupValues[3].ifEmpty { " " }
        val tail = match.groupValues[4]
        "$prefix$ANTHEIA_CALLOUT_START$kind$ANTHEIA_CALLOUT_END$spacing$tail$carriage"
    }
    return transformed.joinToString("\n")
}

@Composable
private fun AntheiaList(
    block: MarkdownBlock.ListBlock,
    colors: AntheiaNoteColors,
    bodyStyle: TextStyle,
    taskCounter: IntArray,
    onToggleTask: ((Int) -> Unit)?,
    onLinkClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        block.items.forEachIndexed { index, item ->
            if (index > 0) Spacer(Modifier.height(if (block.tight) 4.dp else 4.dp))
            AntheiaListItem(
                item = item,
                ordered = block.ordered,
                number = block.start + index,
                colors = colors,
                bodyStyle = bodyStyle,
                taskCounter = taskCounter,
                onToggleTask = onToggleTask,
                onLinkClick = onLinkClick,
            )
        }
    }
}

@Composable
private fun AntheiaListItem(
    item: ListItem,
    ordered: Boolean,
    number: Int,
    colors: AntheiaNoteColors,
    bodyStyle: TextStyle,
    taskCounter: IntArray,
    onToggleTask: ((Int) -> Unit)?,
    onLinkClick: (String) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .width(32.dp)
                .padding(top = 0.dp),
        ) {
            val checked = item.checked
            when {
                checked != null -> {
                    val ordinal = taskCounter[0]++
                    val done = checked
                    Box(
                        modifier = Modifier
                            .padding(start = 10.dp, top = 5.dp)
                            .size(14.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (done) colors.taskDone else Color.Transparent)
                            .border(
                                width = 1.dp,
                                color = if (done) colors.taskDone else colors.borderStrong,
                                shape = RoundedCornerShape(4.dp),
                            )
                            .then(
                                if (onToggleTask != null) {
                                    Modifier.clickable { onToggleTask(ordinal) }
                                } else Modifier
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (done) {
                            Icon(
                                imageVector = HugeIcons.Tick01,
                                contentDescription = null,
                                tint = colors.bg,
                                modifier = Modifier.size(10.dp),
                            )
                        }
                    }
                }
                ordered -> Text(
                    text = "$number.",
                    modifier = Modifier.fillMaxWidth().padding(end = 4.dp),
                    style = bodyStyle.copy(color = colors.textMuted),
                    textAlign = TextAlign.End,
                )
                else -> Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp, end = 10.dp),
                    contentAlignment = Alignment.TopEnd,
                ) {
                    Box(
                        modifier = Modifier
                            .size(4.dp)
                            .clip(CircleShape)
                            .background(colors.accentMuted),
                    )
                }
            }
        }
        AntheiaBlocks(
            blocks = item.children,
            colors = colors,
            bodyStyle = bodyStyle,
            taskCounter = taskCounter,
            onToggleTask = onToggleTask,
            onLinkClick = onLinkClick,
            tight = true,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun AntheiaTable(
    block: MarkdownBlock.Table,
    colors: AntheiaNoteColors,
    onLinkClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val columnCount = antheiaTableColumnCount(block)
    if (columnCount == 0) return
    val context = LocalContext.current
    val toaster = LocalToaster.current
    val clipboard = LocalClipboardManager.current
    val tableRows = remember(block, columnCount) {
        fun rowTexts(cells: List<TableCell>): List<String> = List(columnCount) { column ->
            cells.getOrNull(column)?.content?.joinToString("") { inlinePlainText(it) }.orEmpty()
        }
        listOf(rowTexts(block.header)) + block.rows.map(::rowTexts)
    }
    val tsv = remember(tableRows) { noteTableToTsv(tableRows) }
    val csv = remember(tableRows) { noteTableToCsv(tableRows) }
    var copied by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1_200)
            copied = false
        }
    }
    val exportCsvLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri ->
        if (uri != null) {
            val success = runCatching {
                val stream = context.contentResolver.openOutputStream(uri)
                    ?: error("Unable to open CSV output stream")
                stream.use { output ->
                    output.write(("\uFEFF" + csv).toByteArray(Charsets.UTF_8))
                }
            }.isSuccess
            toaster.show(
                context.getString(
                    if (success) R.string.note_table_csv_exported else R.string.note_table_csv_failed
                ),
                type = if (success) ToastType.Success else ToastType.Error,
            )
        }
    }
    val scrollState = rememberScrollState()
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val viewportDp = maxWidth
        val columnWidths = remember(block, viewportDp) {
            antheiaTableColumnWidths(block, columnCount, viewportDp.value)
        }.map { it.dp }
        val tableWidth = columnWidths.fold(0.dp) { total, width -> total + width }
        val hintVisible = tableWidth > viewportDp + 0.5.dp
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(scrollState),
            ) {
                Column(
                    modifier = Modifier
                        .width(tableWidth)
                        .clip(RoundedCornerShape(6.dp))
                        .border(1.dp, colors.tableBorder, RoundedCornerShape(6.dp)),
                ) {
                    TableRow(
                        cells = block.header,
                        columnCount = columnCount,
                        alignments = block.alignments,
                        header = true,
                        colors = colors,
                        columnWidths = columnWidths,
                        onLinkClick = onLinkClick,
                    )
                    block.rows.forEach { row ->
                        HorizontalDivider(thickness = 1.dp, color = colors.tableLine)
                        TableRow(
                            cells = row,
                            columnCount = columnCount,
                            alignments = block.alignments,
                            header = false,
                            colors = colors,
                            columnWidths = columnWidths,
                            onLinkClick = onLinkClick,
                        )
                    }
                }
            }
            if (hintVisible) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.note_table_scroll_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textFaint,
                )
                Spacer(Modifier.height(6.dp))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                IconButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(tsv))
                        copied = true
                    },
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(
                        imageVector = if (copied) HugeIcons.Tick01 else HugeIcons.Copy01,
                        contentDescription = stringResource(R.string.note_table_copy),
                        tint = colors.textMuted,
                        modifier = Modifier.size(16.dp),
                    )
                }
                IconButton(
                    onClick = { exportCsvLauncher.launch("table.csv") },
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(
                        imageVector = HugeIcons.Download01,
                        contentDescription = stringResource(R.string.note_table_export_csv),
                        tint = colors.textMuted,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun TableRow(
    cells: List<TableCell>,
    columnCount: Int,
    alignments: List<TextAlign?>,
    header: Boolean,
    colors: AntheiaNoteColors,
    columnWidths: List<androidx.compose.ui.unit.Dp>,
    onLinkClick: (String) -> Unit,
) {
    val cellStyle = TextStyle(
        color = colors.text,
        fontSize = AntheiaNoteMetrics.tableSize,
        lineHeight = AntheiaNoteMetrics.tableLineHeight,
        fontWeight = if (header) FontWeight.SemiBold else FontWeight.Normal,
        letterSpacing = (-0.01).em,
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (header) colors.tableHeaderBg else Color.Transparent)
            .height(IntrinsicSize.Min),
    ) {
        repeat(columnCount) { column ->
            val cell = cells.getOrNull(column)
            val cellWidth = columnWidths[column]
            Box(
                modifier = Modifier
                    .width(cellWidth)
                    .height(IntrinsicSize.Min)
                    .padding(horizontal = 11.dp, vertical = 7.dp),
            ) {
                if (cell != null) {
                    AntheiaInlineContent(
                        content = cell.content,
                        colors = colors,
                        style = cellStyle,
                        onLinkClick = onLinkClick,
                        textAlign = alignments.getOrNull(column),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            if (column != columnCount - 1) {
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .fillMaxHeight()
                        .background(colors.tableLine),
                )
            }
        }
    }
}

/** GFM 表格末尾多写一个 `|` 时解析器可能产出纯空尾列；去掉不影响任何数据的空尾列。 */
internal fun antheiaTableColumnCount(block: MarkdownBlock.Table): Int {
    val rawColumns = maxOf(block.header.size, block.rows.maxOfOrNull { it.size } ?: 0)
    fun TableCell.isBlank(): Boolean = content.isEmpty() || content.all { inlinePlainText(it).isBlank() }
    var columns = rawColumns
    while (columns > 1) {
        val headerBlank = block.header.getOrNull(columns - 1)?.isBlank() ?: true
        val rowsBlank = block.rows.all { row -> row.getOrNull(columns - 1)?.isBlank() ?: true }
        if (headerBlank && rowsBlank) columns -= 1 else break
    }
    return columns
}

private fun antheiaTableColumnWidths(
    block: MarkdownBlock.Table,
    columnCount: Int,
    viewportWidth: Float,
): List<Float> {
    val widths = (0 until columnCount).map { column ->
        val texts = buildList {
            block.header.getOrNull(column)?.content?.let { add(it) }
            block.rows.forEach { row ->
                row.getOrNull(column)?.content?.let { add(it) }
            }
        }
        val maxUnits = texts.maxOfOrNull { content ->
            val text = content.joinToString("") { inlinePlainText(it) }
            text.lineSequence().maxOfOrNull { line ->
                line.sumOf { char -> if (char.code >= 0x2E80) 2.0 else 1.15 }
            } ?: 0.0
        }?.toFloat() ?: 0f
        (maxUnits * 8f + 24f).coerceIn(106f, 260f)
    }.toMutableList()
    val total = widths.sum()
    if (total < viewportWidth) {
        val extra = (viewportWidth - total) / widths.size
        for (index in widths.indices) widths[index] += extra
    }
    return widths
}

@Composable
private fun AntheiaCodeBlock(
    block: MarkdownBlock.CodeBlock,
    colors: AntheiaNoteColors,
    modifier: Modifier = Modifier,
) {
    val language = block.language?.trim().orEmpty()
    if (language.equals("mermaid", ignoreCase = true)) {
        val baseScheme = MaterialTheme.colorScheme
        val diagramScheme = remember(colors, baseScheme) {
            baseScheme.copy(
                background = colors.codeBg,
                surface = colors.surfaceAlt,
                primaryContainer = colors.surfaceAlt,
                onPrimaryContainer = colors.text,
                secondaryContainer = colors.surface,
                onSecondaryContainer = colors.text,
                tertiaryContainer = colors.surfaceAlt,
                onTertiaryContainer = colors.text,
                onBackground = colors.text,
                onSurfaceVariant = colors.quoteBar,
                outline = colors.borderStrong,
                error = colors.danger,
                onError = colors.bg,
            )
        }
        Column(modifier = modifier) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(colors.codeBg)
                    .padding(8.dp),
            ) {
                Mermaid(
                    code = block.code,
                    modifier = Modifier.fillMaxWidth(),
                    height = 260.dp,
                    fitToWidth = true,
                    adaptiveHeight = true,
                    colorScheme = diagramScheme,
                )
            }
        }
        return
    }
    val clipboard = LocalClipboardManager.current
    var copied by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1_200)
            copied = false
        }
    }
    val palette = remember(colors) {
        HighlightTextColorPalette(
            colors.syntaxKeyword,
            colors.syntaxString,
            colors.syntaxNumber,
            colors.syntaxComment,
            colors.syntaxFunction,
            colors.syntaxOperator,
            colors.syntaxPunctuation,
            colors.syntaxType,
            colors.syntaxAttribute,
            colors.syntaxNumber,
            colors.codeFg,
            colors.syntaxKeyword,
            colors.syntaxAttribute,
            colors.syntaxString,
            colors.codeFg,
        )
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(AntheiaNoteMetrics.radiusCode))
            .background(colors.codeBg)
            .padding(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            if (language.isNotEmpty()) {
                Text(
                    text = language.lowercase(),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetbrainsMono,
                        fontSize = 12.sp,
                    ),
                    color = colors.textMuted.copy(alpha = 0.7f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Spacer(Modifier.width(1.dp))
            }
            IconButton(
                onClick = {
                    clipboard.setText(AnnotatedString(block.code))
                    copied = true
                },
                modifier = Modifier.size(28.dp),
            ) {
                Icon(
                    imageVector = if (copied) HugeIcons.Tick01 else HugeIcons.Copy01,
                    contentDescription = stringResource(R.string.note_code_copy),
                    tint = colors.textMuted,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        CodeHighlightText(
            code = block.code,
            language = language.ifEmpty { "plaintext" },
            modifier = Modifier.fillMaxWidth(),
            colors = palette,
            fontSize = AntheiaNoteMetrics.codeSize,
            fontFamily = JetbrainsMono,
            lineHeight = AntheiaNoteMetrics.codeLineHeight,
            softWrap = true,
        )
    }
}

@Composable
private fun AntheiaDetails(
    block: MarkdownBlock.Details,
    colors: AntheiaNoteColors,
    bodyStyle: TextStyle,
    taskCounter: IntArray,
    onToggleTask: ((Int) -> Unit)?,
    onLinkClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val summaryText = block.summary.joinToString("") { inlinePlainText(it) }
    var expanded by rememberSaveable(summaryText) { mutableStateOf(block.open) }
    val rotation by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        label = "note_details_arrow",
    )
    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(AntheiaNoteMetrics.radiusInline))
                .clickable { expanded = !expanded }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = HugeIcons.ArrowRight01,
                contentDescription = null,
                modifier = Modifier.size(18.dp).rotate(rotation),
                tint = colors.textMuted,
            )
            Spacer(Modifier.width(4.dp))
            AntheiaInlineContent(
                content = block.summary,
                colors = colors,
                style = bodyStyle,
                onLinkClick = onLinkClick,
                modifier = Modifier.weight(1f),
            )
        }
        AnimatedVisibility(visible = expanded) {
            AntheiaBlocks(
                blocks = block.children,
                colors = colors,
                bodyStyle = bodyStyle,
                taskCounter = taskCounter,
                onToggleTask = onToggleTask,
                onLinkClick = onLinkClick,
                tight = false,
                modifier = Modifier.padding(start = 22.dp, top = 8.dp),
            )
        }
    }
}

@Composable
private fun AntheiaNoteImage(
    url: String,
    alt: String?,
    modifier: Modifier = Modifier,
) {
    val colors = rememberAntheiaNoteColors()
    val description = alt?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.note_image_description)
    val painter = rememberAsyncImagePainter(url)
    var showViewer by rememberSaveable(url) { mutableStateOf(false) }
    val state by painter.state.collectAsState()
    when (state) {
        is AsyncImagePainter.State.Error -> {
            Column(
                modifier = modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(AntheiaNoteMetrics.radiusCode))
                    .background(colors.surfaceAlt)
                    .border(1.dp, colors.border, RoundedCornerShape(AntheiaNoteMetrics.radiusCode))
                    .padding(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = stringResource(R.string.note_image_load_failed),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textMuted,
                )
                if (!alt.isNullOrBlank()) {
                    Text(
                        text = alt,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textFaint,
                    )
                }
            }
        }
        is AsyncImagePainter.State.Empty,
        is AsyncImagePainter.State.Loading -> {
            Box(
                modifier = modifier
                    .fillMaxWidth()
                    .heightIn(min = 96.dp, max = 620.dp)
                    .clip(RoundedCornerShape(AntheiaNoteMetrics.radiusCode))
                    .background(colors.surfaceAlt),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    color = colors.accentMuted,
                    strokeWidth = 2.dp,
                )
            }
        }
        is AsyncImagePainter.State.Success -> {
            Image(
                painter = painter,
                contentDescription = description,
                modifier = modifier
                    .fillMaxWidth()
                    .heightIn(min = 80.dp, max = 620.dp)
                    .clip(RoundedCornerShape(AntheiaNoteMetrics.radiusCode))
                    .clickable { showViewer = true },
                alignment = Alignment.Center,
                contentScale = ContentScale.Fit,
            )
        }
    }
    if (showViewer) {
        ImagePreviewDialog(images = listOf(url)) { showViewer = false }
    }
}

@Composable
private fun AntheiaInlineContent(
    content: List<MarkdownInline>,
    colors: AntheiaNoteColors,
    style: TextStyle,
    onLinkClick: (String) -> Unit,
    textAlign: TextAlign? = null,
    modifier: Modifier = Modifier,
) {
    val uriHandler = LocalUriHandler.current
    val renderMath = LocalSettings.current.displaySetting.enableLatexRendering
    val listener = remember(onLinkClick, uriHandler) {
        object : LinkInteractionListener {
            override fun onClick(link: LinkAnnotation) {
                val url = when (link) {
                    is LinkAnnotation.Url -> link.url
                    is LinkAnnotation.Clickable -> link.tag
                    else -> return
                }
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    runCatching { uriHandler.openUri(url) }
                } else {
                    onLinkClick(url)
                }
            }
        }
    }
    // 按原始行内顺序切成「文字段 / 图片」节点：保留图片在段落中间的位置，
    // 同时保留图片 alt 描述用于可访问性，不把全部文字先拼在一起。
    val segments = remember(content, colors, listener, renderMath) {
        splitInlineRuns(content, colors, listener, renderMath)
    }
    Column(modifier = modifier) {
        var lastWasImage = false
        var emittedAny = false
        segments.forEach { run ->
            when (run) {
                is InlineRun.TextRun -> {
                    if (run.text.text.isEmpty()) return@forEach
                    if (lastWasImage && emittedAny) Spacer(Modifier.height(8.dp))
                    Text(
                        text = run.text,
                        modifier = Modifier.fillMaxWidth(),
                        style = if (textAlign != null) style.copy(textAlign = textAlign) else style,
                    )
                    emittedAny = true
                    lastWasImage = false
                }
                is InlineRun.ImageRun -> {
                    if (emittedAny) Spacer(Modifier.height(8.dp))
                    AntheiaNoteImage(
                        url = run.image.url,
                        alt = run.image.alt,
                        modifier = Modifier
                            .clip(RoundedCornerShape(AntheiaNoteMetrics.radiusCode))
                            .widthIn(max = 640.dp),
                    )
                    emittedAny = true
                    lastWasImage = true
                }
            }
        }
    }
}

internal sealed interface InlineRun {
    data class TextRun(val text: AnnotatedString) : InlineRun
    data class ImageRun(val image: MarkdownInline.Image) : InlineRun
}

/**
 * 将 inlines 展平为保留顺序的文字段与图片段。Styled/Link 包装不影响顺序，
 * 图片一旦遇到就结束当前文字段并插入 ImageRun。
 */
internal fun splitInlineRuns(
    content: List<MarkdownInline>,
    colors: AntheiaNoteColors,
    listener: LinkInteractionListener? = null,
    renderMath: Boolean,
): List<InlineRun> {
    val result = mutableListOf<InlineRun>()
    var buffer = AnnotatedString.Builder()
    fun flush() {
        if (buffer.length > 0) {
            result += InlineRun.TextRun(buffer.toAnnotatedString())
            buffer = AnnotatedString.Builder()
        }
    }
    fun append(
        nodes: List<MarkdownInline>,
    ) {
        nodes.forEach { inline ->
            when (inline) {
                is MarkdownInline.Text -> buffer.append(inline.text)
                is MarkdownInline.Code -> {
                    buffer.withStyle(
                        SpanStyle(
                            color = colors.inlineCodeFg,
                            background = colors.inlineCodeBg,
                            fontFamily = JetbrainsMono,
                            fontSize = 0.85.em,
                        ),
                    ) {
                        buffer.append(inline.code)
                    }
                }
                is MarkdownInline.Styled -> {
                    val source = inline.style
                    val mapped = SpanStyle(
                        fontWeight = source.fontWeight,
                        fontStyle = source.fontStyle,
                        textDecoration = source.textDecoration,
                        background = if (source.background != Color.Unspecified) {
                            colors.highlight
                        } else {
                            Color.Unspecified
                        },
                        letterSpacing = source.letterSpacing,
                        baselineShift = source.baselineShift,
                    )
                    buffer.withStyle(mapped) {
                        append(inline.children)
                    }
                }
                is MarkdownInline.Link -> {
                    val linkStyle = SpanStyle(
                        color = colors.link,
                        textDecoration = TextDecoration.Underline,
                    )
                    val styles = TextLinkStyles(style = linkStyle)
                    if (listener != null) {
                        buffer.withLink(LinkAnnotation.Url(inline.destination, styles, listener)) {
                            append(inline.children)
                        }
                    } else {
                        buffer.withStyle(linkStyle) { append(inline.children) }
                    }
                }
                is MarkdownInline.Math -> {
                    buffer.withStyle(SpanStyle(color = colors.mathFg, fontFamily = me.rerere.rikkahub.ui.theme.JetbrainsMono)) {
                        buffer.append(if (renderMath) prettifyInlineLatex(inline.formula) else inline.formula)
                    }
                }
                is MarkdownInline.Image -> {
                    flush()
                    result += InlineRun.ImageRun(inline)
                }
                else -> Unit
            }
        }
    }
    append(content)
    flush()
    return result
}


internal fun inlinePlainText(inline: MarkdownInline): String = when (inline) {
    is MarkdownInline.Text -> inline.text
    is MarkdownInline.Code -> inline.code
    is MarkdownInline.Math -> inline.formula
    is MarkdownInline.Styled -> inline.children.joinToString("") { inlinePlainText(it) }
    is MarkdownInline.Link -> inline.children.joinToString("") { inlinePlainText(it) }
    is MarkdownInline.Image -> inline.alt ?: inline.url
    else -> ""
}

private val LatexFracRegex = Regex("""\\frac\s*\{([^{}]+)\}\s*\{([^{}]+)\}""")
private val LatexTextRegex = Regex("""\\(?:text|mathrm|mathit|mathbf)\{([^{}]*)\}""")
private val LatexLeftRightRegex = Regex("""\\(?:left|right)\s*""")
private val LatexSqrtRegex = Regex("""\\sqrt\s*\{([^{}]+)\}""")
private val LatexSpacingRegex = Regex("""\\(?:,|;|:|!| )""")

private val LATEX_SYMBOLS = listOf(
    """\\times""" to "×",
    """\\cdot""" to "·",
    """\\div""" to "÷",
    """\\pm""" to "±",
    """\\mp""" to "∓",
    """\\leq""" to "≤",
    """\\le""" to "≤",
    """\\geq""" to "≥",
    """\\ge""" to "≥",
    """\\neq""" to "≠",
    """\\ne""" to "≠",
    """\\approx""" to "≈",
    """\\infty""" to "∞",
    """\\rightarrow""" to "→",
    """\\leftarrow""" to "←",
    """\\to""" to "→",
    """\\sum""" to "∑",
    """\\prod""" to "∏",
    """\\int""" to "∫",
    """\\partial""" to "∂",
    """\\nabla""" to "∇",
    """\\alpha""" to "α",
    """\\beta""" to "β",
    """\\gamma""" to "γ",
    """\\delta""" to "δ",
    """\\epsilon""" to "ε",
    """\\theta""" to "θ",
    """\\lambda""" to "λ",
    """\\mu""" to "μ",
    """\\pi""" to "π",
    """\\rho""" to "ρ",
    """\\sigma""" to "σ",
    """\\tau""" to "τ",
    """\\phi""" to "φ",
    """\\omega""" to "ω",
    """\\Delta""" to "Δ",
    """\\Sigma""" to "Σ",
    """\\Omega""" to "Ω",
    """\\quad""" to " ",
    """\\qquad""" to "  ",
)

private val SUPERSCRIPTS = mapOf(
    '0' to '⁰', '1' to '¹', '2' to '²', '3' to '³', '4' to '⁴',
    '5' to '⁵', '6' to '⁶', '7' to '⁷', '8' to '⁸', '9' to '⁹',
    '+' to '⁺', '-' to '⁻', '=' to '⁼', '(' to '⁽', ')' to '⁾',
    'a' to 'ᵃ', 'b' to 'ᵇ', 'c' to 'ᶜ', 'd' to 'ᵈ', 'e' to 'ᵉ',
    'f' to 'ᶠ', 'g' to 'ᵍ', 'h' to 'ʰ', 'i' to 'ⁱ', 'j' to 'ʲ',
    'k' to 'ᵏ', 'l' to 'ˡ', 'm' to 'ᵐ', 'n' to 'ⁿ', 'o' to 'ᵒ',
    'p' to 'ᵖ', 'r' to 'ʳ', 's' to 'ˢ', 't' to 'ᵗ', 'u' to 'ᵘ',
    'v' to 'ᵛ', 'w' to 'ʷ', 'x' to 'ˣ', 'y' to 'ʸ', 'z' to 'ᶻ',
    'T' to 'ᵀ', 'N' to 'ⁿ', 'P' to 'ᴾ', 'R' to 'ᴿ', 'A' to 'ᴬ',
    'B' to 'ᴮ', 'D' to 'ᴰ', 'E' to 'ᴱ', 'G' to 'ᴳ', 'H' to 'ᴴ',
    'I' to 'ᴵ', 'J' to 'ᴶ', 'K' to 'ᴷ', 'L' to 'ᴸ', 'M' to 'ᴹ',
    'O' to 'ᴼ', 'U' to 'ᵁ', 'V' to 'ⱽ', 'W' to 'ᵂ',
)

private val SUBSCRIPTS = mapOf(
    '0' to '₀', '1' to '₁', '2' to '₂', '3' to '₃', '4' to '₄',
    '5' to '₅', '6' to '₆', '7' to '₇', '8' to '₈', '9' to '₉',
    '+' to '₊', '-' to '₋', '=' to '₌', '(' to '₍', ')' to '₎',
    'a' to 'ₐ', 'e' to 'ₑ', 'h' to 'ₕ', 'i' to 'ᵢ', 'j' to 'ⱼ',
    'k' to 'ₖ', 'l' to 'ₗ', 'm' to 'ₘ', 'n' to 'ₙ', 'o' to 'ₒ',
    'p' to 'ₚ', 'r' to 'ᵣ', 's' to 'ₛ', 't' to 'ₜ', 'u' to 'ᵤ',
    'v' to 'ᵥ', 'x' to 'ₓ',
)

internal fun prettifyInlineLatex(source: String): String {
    var result = source.trim()
    repeat(4) {
        val replaced = LatexFracRegex.replace(result) { match ->
            val numerator = match.groupValues[1]
            val denominator = match.groupValues[2]
            "${if (numerator.length > 1) "($numerator)" else numerator}/" +
                "${if (denominator.length > 1) "($denominator)" else denominator}"
        }
        if (replaced == result) return@repeat
        result = replaced
    }
    result = LatexTextRegex.replace(result, "$1")
    result = LatexLeftRightRegex.replace(result, "")
    LATEX_SYMBOLS.forEach { (pattern, symbol) ->
        result = result.replace(Regex(pattern), symbol)
    }
    result = LatexSqrtRegex.replace(result, "√($1)")
    result = LatexSpacingRegex.replace(result, " ")
    result = convertScripts(result, '_', SUBSCRIPTS)
    result = convertScripts(result, '^', SUPERSCRIPTS)
    result = result.replace("\\{", "{").replace("\\}", "}").replace("{", "").replace("}", "")
    if (result.contains('\\')) return source.trim()
    return result
}

private fun convertScripts(
    text: String,
    marker: Char,
    table: Map<Char, Char>,
): String {
    val escaped = Regex.escape(marker.toString())
    val braced = Regex("""$escaped\{([^{}]+)\}""")
    var result = braced.replace(text) { match ->
        val body = match.groupValues[1]
        val converted = StringBuilder()
        var ok = true
        for (char in body) {
            val mapped = table[char] ?: table[char.lowercaseChar()]
            if (mapped == null) {
                ok = false
                break
            }
            converted.append(mapped)
        }
        if (ok) converted.toString() else match.value
    }
    val single = Regex("""$escaped([A-Za-z0-9+\-=()])""")
    result = single.replace(result) { match ->
        val char = match.groupValues[1].singleOrNull() ?: return@replace match.value
        (table[char] ?: table[char.lowercaseChar()])?.toString() ?: match.value
    }
    return result
}
