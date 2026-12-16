package me.rerere.rikkahub.ui.pages.knowledge

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.db.entity.KnowledgeItemEntity
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.richtext.MarkdownBlock

/**
 * Read-only view for a note copy stored inside a knowledge base. Writing happens only in the
 * local note workspace; users re-import the edited note to refresh this independent copy.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KnowledgeNoteViewerPage(baseId: String, itemId: String) {
    val repository = rememberKnowledgeRepository()
    var title by remember(itemId) { mutableStateOf("") }
    var markdown by remember(itemId) { mutableStateOf<String?>(null) }
    var loaded by remember(itemId) { mutableStateOf(false) }
    val fallbackTitle = stringResource(R.string.knowledge_note_viewer_title)

    LaunchedEffect(baseId, itemId) {
        val item = repository.getItem(itemId)
            ?.takeIf { it.baseId == baseId && it.type == KnowledgeItemEntity.TYPE_NOTE }
        title = item?.title.orEmpty()
        markdown = repository.getNote(itemId)
        loaded = true
    }

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = {
                    Text(title.ifBlank { fallbackTitle })
                },
                navigationIcon = { BackButton() },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
        containerColor = MaterialTheme.colorScheme.surface,
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when {
                !loaded -> CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                markdown.isNullOrBlank() -> Text(
                    text = stringResource(R.string.knowledge_note_preview_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp),
                )

                else -> Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                ) {
                    Text(
                        text = stringResource(R.string.knowledge_note_read_only_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SelectionContainer {
                        MarkdownBlock(
                            content = markdown.orEmpty(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 12.dp),
                        )
                    }
                }
            }
        }
    }
}
