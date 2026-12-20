package me.rerere.rikkahub.ui.pages.note

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.data.notes.NotePreviewSection

/**
 * 笔记阅读视图。按大纲切 section 以便点击定位，但每个 section 内使用统一的
 * Antheia-MD 块级排版，段落间距、标题层级与引用/表格/代码块连续一致。
 */
@Composable
fun NotePreviewList(
    sections: List<NotePreviewSection>,
    listState: LazyListState,
    onLinkClick: (String) -> Unit,
    onToggleTask: ((sectionIndex: Int, taskOrdinal: Int) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxWidth().widthIn(max = AntheiaNoteMetrics.contentMaxWidth + 32.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
    ) {
        itemsIndexed(
            items = sections,
            key = { _, section -> section.heading?.offset ?: -1 },
        ) { index, section ->
            AntheiaNoteMarkdown(
                markdown = section.markdown,
                modifier = Modifier.fillMaxWidth(),
                onLinkClick = onLinkClick,
                leadingSpace = if (index == 0) 0.dp else 24.dp,
                onToggleTask = if (onToggleTask == null) {
                    null
                } else {
                    { ordinal -> onToggleTask(index, ordinal) }
                },
            )
        }
    }
}
