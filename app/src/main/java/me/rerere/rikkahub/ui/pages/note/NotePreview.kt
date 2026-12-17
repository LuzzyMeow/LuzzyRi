package me.rerere.rikkahub.ui.pages.note

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import me.rerere.bettertext.latex.LatexInline
import me.rerere.bettertext.markdown.MarkdownComponents
import me.rerere.rikkahub.data.notes.NotePreviewSection
import me.rerere.rikkahub.data.notes.rewriteWikiLinksForPreview
import me.rerere.rikkahub.ui.components.richtext.HighlightCodeBlock
import me.rerere.rikkahub.ui.components.richtext.MaterialMarkdown
import me.rerere.rikkahub.ui.components.richtext.MaterialMarkdownDefaults
import me.rerere.rikkahub.ui.components.richtext.MathBlock
import me.rerere.rikkahub.ui.components.richtext.ZoomableAsyncImage
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.theme.JetbrainsMono

@Composable
fun NotePreviewList(
    sections: List<NotePreviewSection>,
    listState: LazyListState,
    onLinkClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val enableLatexRendering = LocalSettings.current.displaySetting.enableLatexRendering
    val baseTheme = MaterialMarkdownDefaults.theme()
    val theme = remember(baseTheme) {
        baseTheme.copy(
            inlineCode = baseTheme.inlineCode.copy(fontFamily = JetbrainsMono),
        )
    }
    val components = remember(enableLatexRendering) {
        MarkdownComponents(
            codeBlock = { block ->
                HighlightCodeBlock(
                    code = block.code,
                    language = block.language ?: "plaintext",
                    modifier = Modifier.fillMaxWidth(),
                    completeCodeBlock = block.closed,
                )
            },
            image = { image, _ ->
                ZoomableAsyncImage(
                    model = image.url,
                    contentDescription = image.alt,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .widthIn(min = 120.dp)
                        .heightIn(min = 120.dp),
                )
            },
            mathBlock = if (enableLatexRendering) {
                { formula -> MathBlock(latex = formula, modifier = Modifier.fillMaxWidth()) }
            } else {
                null
            },
            table = { table -> MaterialMarkdownDefaults.Table(table) },
            details = MaterialMarkdownDefaults.components.details,
            inlineMath = if (enableLatexRendering) {
                { formula -> LatexInline.cached(formula, context) }
            } else {
                null
            },
        )
    }
    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
    ) {
        itemsIndexed(
            items = sections,
            key = { _, section -> section.heading?.offset ?: -1 },
        ) { _, section ->
            val rendered = remember(section.markdown) {
                rewriteWikiLinksForPreview(section.markdown)
            }
            MaterialMarkdown(
                content = rendered,
                modifier = Modifier.fillMaxWidth(),
                theme = theme,
                components = components,
                onLinkClick = onLinkClick,
            )
        }
    }
}
