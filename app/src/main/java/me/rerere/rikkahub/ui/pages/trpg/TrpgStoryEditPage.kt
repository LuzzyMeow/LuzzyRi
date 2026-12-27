package me.rerere.rikkahub.ui.pages.trpg

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.trpg.domain.CanonicalJson
import me.rerere.rikkahub.data.trpg.domain.StoryDefinitionV1
import me.rerere.rikkahub.data.trpg.repository.TrpgContentRepository
import me.rerere.rikkahub.ui.components.nav.BackButton
import org.koin.compose.koinInject

private val storyEditorJson = Json { prettyPrint = true; encodeDefaults = true; explicitNulls = true }

/**
 * Minimal but complete story editor: validate the canonical structure, preview, save as draft or
 * publish. Published revisions are immutable in storage; editing creates a new revision.
 */
@Composable
fun TrpgStoryEditPage(storyCardId: String) {
    val repository: TrpgContentRepository = koinInject()
    val scope = rememberCoroutineScope()
    var definition by remember { mutableStateOf<StoryDefinitionV1?>(null) }
    var draftText by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(storyCardId) {
        runCatching {
            val story = repository.getStory(storyCardId) ?: throw IllegalArgumentException("STORY_NOT_FOUND")
            val def = story.definition ?: throw IllegalArgumentException("STORY_DEFINITION_INVALID")
            definition = def
            draftText = storyEditorJson.encodeToString(StoryDefinitionV1.serializer(), def)
        }.onFailure { error = it.message }
    }

    TrpgChatScaffold(
        title = stringResource(R.string.trpg_story_edit),
        subtitle = definition?.title,
    ) { innerPadding: PaddingValues, _ ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val def = definition
            if (def != null) {
                Text(def.title, style = MaterialTheme.typography.headlineSmall)
                Text(
                    stringResource(
                        R.string.trpg_story_edit_meta,
                        def.chapters.size,
                        def.locations.size,
                        def.events.size,
                        def.actions.size,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedTextField(
                value = draftText,
                onValueChange = { draftText = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .padding(bottom = 4.dp),
                label = { Text(stringResource(R.string.trpg_story_json_label)) },
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                minLines = 18,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        runCatching {
                            val parsed = storyEditorJson.decodeFromString(StoryDefinitionV1.serializer(), draftText)
                            parsed.requireValid()
                            draftText = storyEditorJson.encodeToString(StoryDefinitionV1.serializer(), parsed)
                            definition = parsed
                            status = "结构校验通过 · " + CanonicalJson.encode(parsed).length + " bytes"
                            error = null
                        }.onFailure { error = it.message; status = null }
                    },
                ) { Text(stringResource(R.string.trpg_story_validate)) }
                OutlinedButton(
                    onClick = {
                        runCatching {
                            val parsed = storyEditorJson.decodeFromString(StoryDefinitionV1.serializer(), draftText)
                            draftText = storyEditorJson.encodeToString(StoryDefinitionV1.serializer(), parsed)
                            definition = parsed
                            status = previewSummary(parsed)
                            error = null
                        }.onFailure { error = it.message }
                    },
                ) { Text(stringResource(R.string.trpg_story_preview)) }
            }
            if (status != null) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(status ?: "", modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (error != null) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(error ?: "", modifier = Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onErrorContainer)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        val parsed = runCatching {
                            storyEditorJson.decodeFromString(StoryDefinitionV1.serializer(), draftText)
                        }.getOrElse { error = it.message; return@Button }
                        busy = true
                        scope.launch {
                            runCatching { repository.saveStoryDefinition(storyCardId, parsed, publish = false) }
                                .onSuccess { status = "草稿已保存"; error = null }
                                .onFailure { error = it.message }
                            busy = false
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.trpg_story_save_draft)) }
                Button(
                    onClick = {
                        val parsed = runCatching {
                            storyEditorJson.decodeFromString(StoryDefinitionV1.serializer(), draftText)
                        }.getOrElse { error = it.message; return@Button }
                        busy = true
                        scope.launch {
                            runCatching { repository.saveStoryDefinition(storyCardId, parsed, publish = true) }
                                .onSuccess { status = "已发布新修订"; error = null }
                                .onFailure { error = it.message }
                            busy = false
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.trpg_story_publish)) }
            }
        }
    }
}

private fun previewSummary(definition: StoryDefinitionV1): String =
    "开场：${definition.opening}\n首章：${definition.chapters.firstOrNull()?.title.orEmpty()}\n" +
        "地点数：${definition.locations.size} · 结局数：${definition.endings.size}"
