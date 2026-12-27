package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import me.rerere.rikkahub.ui.components.ui.FormScopeTitle
import me.rerere.rikkahub.ui.components.ui.ReadingHeader
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.ai.provider.ModelType
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.model.AssistantMemoryMode
import me.rerere.rikkahub.ui.components.ai.ModelField
import me.rerere.rikkahub.ui.components.ai.ModelListSheet
import me.rerere.rikkahub.ui.components.ai.rememberModelListState
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.switchItem
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.ui.components.Select
import org.koin.androidx.compose.koinViewModel

@Composable
fun MemorySettingsPage(
    initialConversationId: String? = null,
    initialAssistantId: String? = null,
    vm: MemorySettingsVM = koinViewModel(),
) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    val assistantOptions by vm.assistantOptions.collectAsStateWithLifecycle()
    val selectedAssistantId by vm.selectedAssistantId.collectAsStateWithLifecycle()
    val currentAssistant = remember(settings.assistants, selectedAssistantId) {
        settings.assistants.firstOrNull { it.id.toString() == selectedAssistantId }
    }
    val normalMode = currentAssistant?.memoryMode == AssistantMemoryMode.NORMAL
    val locked = currentAssistant?.isBuiltIn == true
    var ready by remember(initialConversationId, initialAssistantId) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(initialConversationId, initialAssistantId) {
        ready = if (initialConversationId != null) {
            vm.openConversation(initialConversationId)
        } else {
            initialAssistantId?.takeIf { it.isNotBlank() }?.let(vm::selectAssistant)
            true
        }
    }
    val normalEmbeddingModel = rememberModelListState(
        modelId = currentAssistant?.memoryEmbeddingModelId,
        providers = settings.providers,
        type = ModelType.EMBEDDING,
    )
    val navController = LocalNavController.current
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val header: LazyListScope.() -> Unit = {
        if (initialConversationId == null) {
            item {
                AssistantPickerCard(
                    options = if (progress.running) emptyList() else assistantOptions,
                    selectedAssistantId = selectedAssistantId,
                    onSelect = vm::selectAssistant,
                )
            }
        } else {
            item {
                Text(
                    text = stringResource(R.string.reading_memory_owner, currentAssistant?.name.orEmpty()),
                    modifier = Modifier.padding(horizontal = 16.dp),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
    }

    Scaffold(
        topBar = {
            ReadingHeader(
                title = {
                    Text(stringResource(if (initialConversationId == null) R.string.luzzy_memory_title else R.string.luzzy_memory_current_conversation))
                },
                navigationIcon = { BackButton() },
                scrollBehavior = scrollBehavior,
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
    ) { innerPadding ->
        if (ready != true || currentAssistant == null || (initialConversationId != null && normalMode)) {
            Column(Modifier.padding(innerPadding).padding(16.dp)) {
                if (ready == null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    Text(stringResource(R.string.reading_memory_unavailable))
                    if (initialConversationId == null && assistantOptions.isNotEmpty()) {
                        AssistantPickerCard(assistantOptions, selectedAssistantId, vm::selectAssistant)
                    }
                }
            }
        } else if (normalMode) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = innerPadding,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                header()

                item {
                    FormScopeTitle(
                        title = stringResource(R.string.luzzy_memory_mode_normal),
                        description = stringResource(R.string.luzzy_memory_normal_files_desc),
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
                item {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        CardGroup {
                            switchItem(
                                checked = currentAssistant.enableMemory,
                                enabled = !locked,
                                onCheckedChange = { enabled ->
                                    vm.updateAssistant(currentAssistant.copy(enableMemory = enabled))
                                },
                                supportingContent = { Text(stringResource(R.string.assistant_page_memory_desc)) },
                                headlineContent = { Text(stringResource(R.string.assistant_page_memory)) },
                            )
                            switchItem(
                                checked = currentAssistant.autoConsolidateMemory,
                                enabled = !locked && currentAssistant.enableMemory,
                                onCheckedChange = { enabled ->
                                    vm.updateAssistant(currentAssistant.copy(autoConsolidateMemory = enabled))
                                },
                                supportingContent = { Text(stringResource(R.string.assistant_page_memory_auto_dream_desc)) },
                                headlineContent = { Text(stringResource(R.string.assistant_page_memory_auto_dream)) },
                            )
                        }
                    }
                }
                item {
                    Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                        CardGroup {
                            formItem(
                                headlineContent = { Text(stringResource(R.string.luzzy_memory_normal_embedding)) },
                                supportingContent = { Text(stringResource(R.string.luzzy_memory_normal_embedding_desc)) },
                            ) {
                                ModelField(
                                    model = normalEmbeddingModel.currentModel,
                                    onClick = { normalEmbeddingModel.open() },
                                )
                                if (currentAssistant.memoryEmbeddingModelId != null) {
                                    TextButton(
                                        onClick = {
                                            vm.updateAssistant(currentAssistant.copy(memoryEmbeddingModelId = null))
                                        },
                                        modifier = Modifier.align(Alignment.End),
                                    ) {
                                        Text(stringResource(R.string.luzzy_memory_normal_embedding_off))
                                    }
                                }
                            }
                            item(
                                headlineContent = { Text(stringResource(R.string.reading_memory_open)) },
                                onClick = { navController.navigate(Screen.AssistantMemory(currentAssistant.id.toString())) },
                            )
                            item(
                                headlineContent = { Text(stringResource(R.string.memory_file_page_new)) },
                                onClick = {
                                    navController.navigate(Screen.MemoryFile(currentAssistant.id.toString(), null))
                                },
                            )
                        }
                    }
                }
                item {
                    Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                        CardGroup {
                            item(
                                headlineContent = { Text(stringResource(R.string.memory_dream_title)) },
                                supportingContent = { Text(stringResource(R.string.assistant_page_memory_auto_dream_desc)) },
                                onClick = { vm.organizeNormalMemory() },
                            )
                        }
                    }
                }
            }
        } else {
            RpMemoryContent(
                vm = vm,
                modifier = Modifier.padding(innerPadding),
                initialConversationId = initialConversationId,
                header = header,
            )
        }
    }

    ModelListSheet(normalEmbeddingModel) { model ->
        currentAssistant?.let { vm.updateAssistant(it.copy(memoryEmbeddingModelId = model.id)) }
    }
}

@Composable
private fun AssistantPickerCard(
    options: List<MemoryAssistantOption>,
    selectedAssistantId: String?,
    onSelect: (String) -> Unit,
) {
    Column(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FormScopeTitle(
            title = stringResource(R.string.luzzy_memory_assistant),
            description = stringResource(if (options.isEmpty()) R.string.reading_memory_busy else R.string.luzzy_memory_mode_locked),
        )
        val current = options.firstOrNull { it.id == selectedAssistantId }
        if (options.isNotEmpty()) {
            Select(
                options = options,
                selectedOption = current,
                onOptionSelected = { option -> option?.let { onSelect(it.id) } },
                optionToString = { it?.name.orEmpty() },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
