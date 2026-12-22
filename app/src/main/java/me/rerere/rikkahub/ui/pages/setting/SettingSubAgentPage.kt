package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.SubAgentModelOption
import me.rerere.rikkahub.data.model.SubAgentModelRoute
import me.rerere.rikkahub.data.model.SubAgentProviderGroup
import me.rerere.rikkahub.data.model.SubAgentSettings
import me.rerere.rikkahub.data.model.buildSubAgentModelCatalog
import me.rerere.rikkahub.ui.components.nav.BackButton
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import kotlin.uuid.Uuid

@Composable
fun SettingSubAgentPage(vm: SettingVM = koinViewModel()) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val settingsStore: SettingsStore = koinInject()
    val stored = settings.subAgentSettings
    var depthText by remember(stored) { mutableStateOf(stored.maxDepth.toString()) }
    var activeText by remember(stored) { mutableStateOf(stored.maxActiveSubagents.toString()) }
    var defaultModel by remember(stored) { mutableStateOf(stored.defaultModel) }
    var modelSelectionEnabled by remember(stored) { mutableStateOf(stored.modelSelectionEnabled) }
    var allowedModels by remember(stored) { mutableStateOf(stored.allowedModels.toSet()) }
    var catalogProviders by remember(settings.providers) { mutableStateOf(settings.providers) }
    var refreshCount by remember { mutableIntStateOf(0) }
    var showDefaultPicker by rememberSaveable { mutableStateOf(false) }
    var selectedProviderFilter by remember { mutableStateOf<Uuid?>(null) }

    val unnamedProviderLabel = stringResource(R.string.luzzyri_v250_subagent_unnamed_provider)
    val catalog = remember(catalogProviders, refreshCount, unnamedProviderLabel) {
        buildSubAgentModelCatalog(catalogProviders, unnamedProviderLabel)
    }
    val activeProviderFilter = selectedProviderFilter?.takeIf { providerId ->
        catalog.providers.any { it.providerId == providerId }
    }
    val options = remember(catalog, activeProviderFilter) { catalog.optionsFor(activeProviderFilter) }
    val unavailableAllowed = remember(catalog, allowedModels) { catalog.unavailableRoutes(allowedModels) }
    val depthValue = depthText.toIntOrNull()
    val activeValue = activeText.toIntOrNull()
    val depthInvalid = depthValue == null || depthValue !in 0..8
    val activeInvalid = activeValue == null || activeValue !in 1..64
    val modelsInvalid = modelSelectionEnabled && allowedModels.isEmpty()
    val canSave = !depthInvalid && !activeInvalid && !modelsInvalid
    val dirty = depthText != stored.maxDepth.toString() ||
        activeText != stored.maxActiveSubagents.toString() ||
        defaultModel != stored.defaultModel ||
        modelSelectionEnabled != stored.modelSelectionEnabled ||
        allowedModels != stored.allowedModels.toSet()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    fun discard() {
        depthText = stored.maxDepth.toString()
        activeText = stored.maxActiveSubagents.toString()
        defaultModel = stored.defaultModel
        modelSelectionEnabled = stored.modelSelectionEnabled
        allowedModels = stored.allowedModels.toSet()
        catalogProviders = settings.providers
        selectedProviderFilter = null
    }

    fun save() {
        if (!canSave) return
        val next = SubAgentSettings(
            maxDepth = depthValue!!,
            maxActiveSubagents = activeValue!!,
            defaultModel = defaultModel,
            modelSelectionEnabled = modelSelectionEnabled,
            allowedModels = allowedModels.toList(),
        ).normalized()
        vm.updateSettings { latest -> latest.copy(subAgentSettings = next) }
    }

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(stringResource(R.string.subagent_setting_title)) },
                navigationIcon = { BackButton() },
                scrollBehavior = scrollBehavior,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
    ) { contentPadding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(contentPadding),
        ) {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                stringResource(R.string.luzzyri_v250_subagent_normal_memory_only_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                            Text(
                                stringResource(R.string.luzzyri_v250_subagent_normal_memory_only_desc),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                        }
                    }
                }

                item {
                    SettingSection(title = stringResource(R.string.subagent_setting_limits)) {
                        OutlinedTextField(
                            value = depthText,
                            onValueChange = { depthText = it },
                            label = { Text(stringResource(R.string.subagent_setting_max_depth)) },
                            supportingText = {
                                Text(stringResource(if (depthInvalid) R.string.subagent_setting_depth_invalid else R.string.subagent_setting_depth_help))
                            },
                            isError = depthInvalid,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = activeText,
                            onValueChange = { activeText = it },
                            label = { Text(stringResource(R.string.subagent_setting_max_active)) },
                            supportingText = {
                                Text(stringResource(if (activeInvalid) R.string.subagent_setting_active_invalid else R.string.subagent_setting_active_help))
                            },
                            isError = activeInvalid,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                item {
                    SettingSection(title = stringResource(R.string.subagent_setting_models)) {
                        Text(
                            stringResource(R.string.luzzyri_v250_subagent_provider_filter),
                            style = MaterialTheme.typography.labelLarge,
                        )
                        SubAgentProviderFilterChips(
                            providers = catalog.providers,
                            selectedProviderId = activeProviderFilter,
                            onSelect = { selectedProviderFilter = it },
                        )
                        Text(stringResource(R.string.subagent_setting_default_model))
                        TextButton(onClick = { showDefaultPicker = true }) {
                            Text(defaultModel?.let { routeLabel(it, catalog.options) }
                                ?: stringResource(R.string.subagent_setting_follow_parent))
                        }
                        HorizontalDivider()
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(stringResource(R.string.subagent_setting_allow_model_selection))
                                Text(
                                    stringResource(R.string.subagent_setting_allow_model_selection_help),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = modelSelectionEnabled,
                                onCheckedChange = { modelSelectionEnabled = it },
                            )
                        }
                        if (modelSelectionEnabled) {
                            Text(stringResource(R.string.subagent_setting_allowed_models))
                            TextButton(onClick = {
                                catalogProviders = settingsStore.settingsFlow.value.providers
                                refreshCount++
                                selectedProviderFilter = null
                            }) {
                                Text(stringResource(R.string.subagent_setting_refresh_models))
                            }
                            if (catalog.options.isEmpty() && unavailableAllowed.isEmpty()) {
                                Text(
                                    stringResource(R.string.subagent_setting_no_models),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else if (activeProviderFilter != null && options.isEmpty()) {
                                Text(
                                    stringResource(R.string.luzzyri_v250_subagent_no_matching_models),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            options.forEach { option ->
                                ModelRouteCheckRow(
                                    title = option.model.displayName.ifBlank { option.model.modelId },
                                    detail = option.providerName + " · " + option.model.modelId,
                                    checked = option.route in allowedModels,
                                    onCheckedChange = { checked ->
                                        allowedModels = if (checked) allowedModels + option.route
                                        else allowedModels - option.route
                                    },
                                )
                            }
                            unavailableAllowed.forEach { route ->
                                ModelRouteCheckRow(
                                    title = routeLabel(route, catalog.options),
                                    detail = stringResource(R.string.subagent_setting_unavailable_model),
                                    checked = true,
                                    onCheckedChange = { checked ->
                                        if (!checked) allowedModels = allowedModels - route
                                    },
                                )
                            }
                            if (modelsInvalid) {
                                Text(
                                    stringResource(R.string.subagent_setting_models_required),
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = ::discard, enabled = dirty) {
                    Text(stringResource(R.string.subagent_setting_discard))
                }
                Button(onClick = ::save, enabled = dirty && canSave) {
                    Text(stringResource(R.string.subagent_setting_save))
                }
            }
        }
    }

    if (showDefaultPicker) {
        AlertDialog(
            onDismissRequest = { showDefaultPicker = false },
            title = { Text(stringResource(R.string.subagent_setting_default_model)) },
            text = {
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                    item {
                        DefaultModelRow(
                            title = stringResource(R.string.subagent_setting_follow_parent),
                            selected = defaultModel == null,
                            onClick = { defaultModel = null; showDefaultPicker = false },
                        )
                    }
                    if (options.isEmpty()) {
                        item {
                            Text(
                                stringResource(
                                    if (activeProviderFilter != null) {
                                        R.string.luzzyri_v250_subagent_no_matching_models
                                    } else {
                                        R.string.subagent_setting_no_models
                                    }
                                ),
                                modifier = Modifier.padding(vertical = 8.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    items(options, key = { it.route.providerId.toString() + ":" + it.route.modelId }) { option ->
                        DefaultModelRow(
                            title = option.model.displayName.ifBlank { option.model.modelId },
                            detail = option.providerName + " · " + option.model.modelId,
                            selected = defaultModel == option.route,
                            onClick = { defaultModel = option.route; showDefaultPicker = false },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDefaultPicker = false }) {
                    Text(stringResource(R.string.subagent_setting_close))
                }
            },
        )
    }
}

@Composable
private fun SubAgentProviderFilterChips(
    providers: List<SubAgentProviderGroup>,
    selectedProviderId: Uuid?,
    onSelect: (Uuid?) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilterChip(
            selected = selectedProviderId == null,
            onClick = { onSelect(null) },
            label = { Text(stringResource(R.string.luzzyri_v250_subagent_provider_all)) },
        )
        providers.forEach { provider ->
            FilterChip(
                selected = selectedProviderId == provider.providerId,
                onClick = { onSelect(provider.providerId) },
                label = { Text(provider.label) },
            )
        }
    }
}

@Composable
private fun SettingSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun ModelRouteCheckRow(
    title: String,
    detail: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onCheckedChange(!checked) }.padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = onCheckedChange)
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun DefaultModelRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    detail: String? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Column {
            Text(title)
            detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

private fun routeLabel(route: SubAgentModelRoute, options: List<SubAgentModelOption>): String =
    options.firstOrNull { it.route == route }?.let { option ->
        option.model.displayName.ifBlank { option.model.modelId } + " · " + option.providerName
    } ?: route.providerId.toString() + " / " + route.modelId.toString()

/* Main-thread route handoff: add Screen.SettingSubAgent, its RouteActivity entry, and
 * a SettingPage entry using the subagent_setting_title resource key. */
