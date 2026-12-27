package me.rerere.rikkahub.ui.pages.setting

import me.rerere.rikkahub.ui.components.ui.ReadingHeader
import me.rerere.rikkahub.ui.components.ui.ReadingScaffold
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.AiMagic
import me.rerere.hugeicons.stroke.Book01
import me.rerere.hugeicons.stroke.Book02
import me.rerere.hugeicons.stroke.Book03
import me.rerere.hugeicons.stroke.Bookshelf01
import me.rerere.hugeicons.stroke.Brain02
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.Clapping01
import me.rerere.hugeicons.stroke.Database02
import me.rerere.hugeicons.stroke.Folder01
import me.rerere.hugeicons.stroke.GlobalSearch
import me.rerere.hugeicons.stroke.ImageUpload
import me.rerere.hugeicons.stroke.LookTop
import me.rerere.hugeicons.stroke.MagicWand01
import me.rerere.hugeicons.stroke.McpServer
import me.rerere.hugeicons.stroke.Megaphone01
import me.rerere.hugeicons.stroke.Package01
import me.rerere.hugeicons.stroke.PaintBoard
import me.rerere.hugeicons.stroke.Puzzle
import me.rerere.hugeicons.stroke.Search01
import me.rerere.hugeicons.stroke.SearchRemove
import me.rerere.hugeicons.stroke.Settings03
import me.rerere.hugeicons.stroke.UserCircle
import me.rerere.hugeicons.stroke.UserGroup
import me.rerere.hugeicons.stroke.Zap
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.getGlobalChatModel
import me.rerere.rikkahub.data.datastore.isNotConfigured
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.model.LuzzyRpPresets
import me.rerere.rikkahub.data.sync.importer.LocalImportScanner
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.StudioSectionHeading
import me.rerere.rikkahub.ui.components.ui.UIAvatar
import me.rerere.rikkahub.ui.components.ui.permission.NotificationPermissionCard
import me.rerere.rikkahub.ui.components.ui.permission.rememberNotificationPermissionState
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.pages.chat.UserSettingsDialog
import me.rerere.rikkahub.ui.theme.presets.LUZZY_THEME_ID
import me.rerere.rikkahub.utils.plus
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

private enum class SettingGroup(@StringRes val titleRes: Int) {
    GENERAL(R.string.setting_page_general_settings),
    MODEL(R.string.setting_page_model_and_services),
    CONTENT(R.string.setting_page_content_tools),
    DATA(R.string.setting_page_data_settings),
    ABOUT(R.string.setting_page_about),
}

// Promoted rows and search share the same entries and actions.
private class SettingEntry(
    val group: SettingGroup,
    val icon: ImageVector,
    val title: String,
    val description: String,
    val priority: Int? = null,
    val keywords: String = "",
    val profile: Boolean = false,
    val onClick: () -> Unit,
) {
    fun matches(query: String, groupTitle: String): Boolean =
        title.contains(query, ignoreCase = true) ||
            description.contains(query, ignoreCase = true) ||
            keywords.contains(query, ignoreCase = true) ||
            groupTitle.contains(query, ignoreCase = true)
}

@Composable
fun SettingPage(vm: SettingVM = koinViewModel()) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val navController = LocalNavController.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val filesManager: FilesManager = koinInject()
    val context = LocalContext.current
    var hasAllFilesAccess by remember { mutableStateOf(LocalImportScanner.canScanAllFiles()) }
    LifecycleResumeEffect(Unit) {
        hasAllFilesAccess = LocalImportScanner.canScanAllFiles()
        onPauseOrDispose {}
    }
    val notificationPermission = rememberNotificationPermissionState()
    var showUserSettings by remember { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }

    val userName = settings.displaySetting.userNickname.ifBlank { stringResource(R.string.user_default_name) }
    val groupTitles = SettingGroup.entries.associateWith { stringResource(it.titleRes) }
    val storageState by produceState(-1 to 0L) {
        value = filesManager.countChatFiles()
    }
    val storageDescription = if (storageState.first == -1) {
        stringResource(R.string.calculating)
    } else {
        stringResource(
            R.string.setting_page_chat_storage_desc,
            storageState.first,
            storageState.second / 1024 / 1024.0
        )
    }
    val chatModel = settings.getGlobalChatModel()
    val enabledProviders = settings.providers.count { it.enabled }
    val entries = listOf(
        // 通用设置
        SettingEntry(
            group = SettingGroup.GENERAL,
            icon = HugeIcons.UserCircle,
            title = userName,
            description = stringResource(R.string.luzzy_user_settings_entry_desc),
            profile = true,
            onClick = { showUserSettings = true },
        ),
        SettingEntry(
            group = SettingGroup.GENERAL,
            icon = HugeIcons.Settings03,
            title = stringResource(R.string.setting_page_preferences),
            priority = 2,
            description = stringResource(R.string.setting_page_preferences_desc),
            keywords = "玻璃 模糊 磨砂 发送 字体 高亮 代理 网络 通知 日志 proxy font blur glass",
            onClick = { navController.navigate(Screen.SettingPreferences) },
        ),
        SettingEntry(
            group = SettingGroup.GENERAL,
            icon = HugeIcons.PaintBoard,
            title = stringResource(R.string.setting_page_theme_setting),
            priority = 3,
            keywords = "深色 浅色 暗色 跟随系统 dark light",
            description = settings.customThemes.firstOrNull {
                it.id == settings.themeId && it.id.isNotBlank() && it.id != LUZZY_THEME_ID
            }?.name?.takeIf { it.isNotBlank() } ?: stringResource(R.string.setting_page_theme_setting_desc),
            onClick = { navController.navigate(Screen.SettingTheme) },
        ),
        SettingEntry(
            group = SettingGroup.GENERAL,
            icon = HugeIcons.LookTop,
            title = stringResource(R.string.setting_page_assistant),
            description = stringResource(R.string.setting_page_assistant_desc),
            onClick = { navController.navigate(Screen.Assistant) },
        ),
        SettingEntry(
            group = SettingGroup.GENERAL,
            icon = HugeIcons.UserGroup,
            title = stringResource(R.string.subagent_setting_title),
            description = stringResource(R.string.subagent_setting_desc),
            onClick = { navController.navigate(Screen.SettingSubAgent) },
        ),
        SettingEntry(
            group = SettingGroup.GENERAL,
            icon = HugeIcons.MagicWand01,
            title = stringResource(R.string.ui_script_page_title),
            description = stringResource(R.string.ui_script_settings_desc),
            onClick = { navController.navigate(Screen.SettingUiScripts) },
        ),

        // 内容工具
        SettingEntry(
            group = SettingGroup.CONTENT,
            icon = HugeIcons.Book03,
            title = stringResource(R.string.setting_page_presets),
            description = stringResource(R.string.setting_page_presets_desc),
            onClick = { navController.navigate(Screen.Prompts(0)) },
        ),
        SettingEntry(
            group = SettingGroup.CONTENT,
            icon = HugeIcons.Book01,
            title = stringResource(R.string.setting_page_lorebooks),
            description = stringResource(R.string.setting_page_lorebooks_desc),
            onClick = { navController.navigate(Screen.Prompts(1)) },
        ),
        SettingEntry(
            group = SettingGroup.CONTENT,
            icon = HugeIcons.Puzzle,
            title = stringResource(R.string.extensions_page_agent_skills),
            description = stringResource(R.string.extensions_page_agent_skills_desc),
            onClick = { navController.navigate(Screen.Skills) },
        ),
        SettingEntry(
            group = SettingGroup.CONTENT,
            icon = HugeIcons.Folder01,
            title = stringResource(R.string.extensions_page_workspace),
            description = stringResource(R.string.extensions_page_workspace_desc),
            onClick = { navController.navigate(Screen.Workspaces) },
        ),
        SettingEntry(
            group = SettingGroup.CONTENT,
            icon = HugeIcons.Zap,
            title = stringResource(R.string.assistant_page_quick_messages),
            description = stringResource(R.string.extensions_page_quick_messages_desc),
            onClick = { navController.navigate(Screen.QuickMessages) },
        ),
        // 模型与服务
        SettingEntry(
            group = SettingGroup.MODEL,
            icon = HugeIcons.AiMagic,
            title = stringResource(R.string.setting_page_default_model),
            priority = 1,
            description = chatModel?.let { it.displayName.ifBlank { it.modelId } }
                ?: stringResource(R.string.setting_page_default_model_desc),
            keywords = stringResource(R.string.setting_page_default_model_desc) + " OCR 翻译 绘图",
            onClick = { navController.navigate(Screen.SettingModels) },
        ),
        SettingEntry(
            group = SettingGroup.MODEL,
            icon = HugeIcons.Book02,
            title = stringResource(R.string.luzzy_memory_title),
            description = stringResource(R.string.luzzy_memory_desc),
            onClick = { navController.navigate(Screen.MemorySettings()) },
        ),
        SettingEntry(
            group = SettingGroup.MODEL,
            icon = HugeIcons.Brain02,
            title = stringResource(R.string.setting_page_providers),
            priority = 0,
            description = stringResource(R.string.setting_provider_page_enabled) +
                "  $enabledProviders / ${settings.providers.size}   ·   " +
                stringResource(R.string.setting_provider_page_model_count, settings.providers.sumOf { it.models.size }),
            keywords = stringResource(R.string.setting_page_providers_desc) + " API Key 供应商 密钥 协议",
            onClick = { navController.navigate(Screen.SettingProvider) },
        ),
        SettingEntry(
            group = SettingGroup.MODEL,
            icon = HugeIcons.GlobalSearch,
            title = stringResource(R.string.setting_page_search_service),
            description = stringResource(R.string.setting_page_search_service_desc),
            onClick = { navController.navigate(Screen.SettingSearch) },
        ),
        SettingEntry(
            group = SettingGroup.MODEL,
            icon = HugeIcons.Megaphone01,
            title = stringResource(R.string.setting_page_tts_service),
            description = stringResource(R.string.setting_page_tts_service_desc),
            onClick = { navController.navigate(Screen.SettingSpeech) },
        ),
        SettingEntry(
            group = SettingGroup.MODEL,
            icon = HugeIcons.McpServer,
            title = stringResource(R.string.setting_page_mcp),
            description = stringResource(R.string.setting_page_mcp_desc),
            onClick = { navController.navigate(Screen.SettingMcp) },
        ),
        SettingEntry(
            group = SettingGroup.MODEL,
            icon = HugeIcons.Package01,
            title = stringResource(R.string.setting_page_craft),
            description = stringResource(R.string.setting_craft_intro),
            onClick = { navController.navigate(Screen.SettingCraft) },
        ),
        // 数据设置
        SettingEntry(
            group = SettingGroup.DATA,
            icon = HugeIcons.Database02,
            title = stringResource(R.string.setting_page_data_backup),
            description = stringResource(R.string.setting_page_data_backup_desc),
            onClick = { navController.navigate(Screen.Backup) },
        ),
        SettingEntry(
            group = SettingGroup.DATA,
            icon = HugeIcons.ImageUpload,
            title = stringResource(R.string.setting_page_chat_storage),
            description = storageDescription,
            onClick = { navController.navigate(Screen.SettingFiles) },
        ),

        // 关于
        SettingEntry(
            group = SettingGroup.ABOUT,
            icon = HugeIcons.Clapping01,
            title = stringResource(R.string.setting_page_about),
            description = stringResource(R.string.setting_page_about_desc),
            onClick = { navController.navigate(Screen.SettingAbout) },
        ),
        SettingEntry(
            group = SettingGroup.ABOUT,
            icon = HugeIcons.Bookshelf01,
            title = stringResource(R.string.setting_page_request_logs),
            description = stringResource(R.string.setting_page_request_logs_desc),
            onClick = { navController.navigate(Screen.Log) },
        ),
    )

    val query = searchQuery.trim()
    val visible = if (query.isEmpty()) entries else entries.filter {
        it.matches(query, groupTitles[it.group].orEmpty())
    }
    val directory = rememberLazyListState()
    val results = rememberLazyListState()
    LaunchedEffect(query) {
        if (query.isNotEmpty()) results.scrollToItem(0)
    }
    ReadingScaffold(
        topBar = {
            Column {
                ReadingHeader(
                    translucent = true,
                    title = { Text(stringResource(R.string.settings)) },
                    navigationIcon = { BackButton() },
                    scrollBehavior = scrollBehavior,
                )
                SettingsSearchField(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                        .widthIn(max = 760.dp)
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .onFocusChanged {
                            if (it.isFocused) scrollBehavior.state.heightOffset = scrollBehavior.state.heightOffsetLimit
                        },
                )
            }
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
    ) { innerPadding ->
        Box(Modifier.fillMaxSize().padding(innerPadding).consumeWindowInsets(innerPadding).imePadding()) {
            LazyColumn(
                modifier = Modifier.align(Alignment.TopCenter).widthIn(max = 760.dp).fillMaxSize(),
                state = if (query.isEmpty()) directory else results,
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp),
            ) {
                if (visible.isEmpty()) item("empty") { SettingsSearchEmpty() }
                if (query.isEmpty()) {
                    if (settings.isNotConfigured()) {
                        item("configure") { ProviderConfigWarningCard { navController.navigate(Screen.SettingModels) } }
                    }
                    item("frequent") {
                        StudioSectionHeading(
                            stringResource(R.string.studio_frequent),
                            Modifier.padding(top = 8.dp),
                        )
                        val shortcuts = entries.filter { it.priority != null }.sortedBy { it.priority }
                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                            val twoColumns = maxWidth >= 352.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
                            Column {
                                shortcuts.chunked(if (twoColumns) 2 else 1).forEach { line ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                        line.forEach { entry -> DirectoryRow(entry, Modifier.weight(1f)) }
                                    }
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                }
                            }
                        }
                    }
                }
                SettingGroup.entries.forEach { group ->
                    val section = visible.filter { it.group == group && (query.isNotEmpty() || it.priority == null) }
                    if (section.isNotEmpty()) {
                        item("group-$group") {
                            StudioSectionHeading(groupTitles.getValue(group), Modifier.padding(top = 16.dp))
                        }
                        items(section.size, key = { "entry-$group-$it" }) { index ->
                            val entry = section[index]
                            DirectoryRow(entry) {
                                if (entry.profile) {
                                    UIAvatar(name = userName, value = settings.displaySetting.userAvatar, modifier = Modifier.size(36.dp))
                                } else {
                                    Icon(entry.icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                                }
                            }
                            if (index < section.lastIndex) {
                                HorizontalDivider(Modifier.padding(start = 36.dp), color = MaterialTheme.colorScheme.outlineVariant)
                            }
                        }
                    }
                    if (query.isEmpty() && group == SettingGroup.GENERAL &&
                        notificationPermission?.allRequiredPermissionsGranted == false
                    ) {
                        item("notificationPermission") { NotificationPermissionCard(permissionState = notificationPermission) }
                    }
                    if (query.isEmpty() && group == SettingGroup.DATA &&
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !hasAllFilesAccess
                    ) {
                        item("allFilesAccess") { AllFilesAccessCard { context.openAllFilesAccessPage() } }
                    }
                }
            }
        }
    }

    if (showUserSettings) {
        UserSettingsDialog(
            settings = settings.displaySetting,
            onDismiss = { showUserSettings = false },
            onSave = { updated ->
                vm.updateSettings { current ->
                    current.copy(
                        displaySetting = updated,
                        modeInjections = LuzzyRpPresets.applyPerspective(
                            current.modeInjections,
                            updated.userNarrativePerspective,
                        ),
                    )
                }
                showUserSettings = false
            },
        )
    }
}

@Composable
private fun SettingsSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = modifier.fillMaxWidth(),
        placeholder = { Text(stringResource(R.string.setting_page_search_settings_placeholder)) },
        leadingIcon = { Icon(HugeIcons.Search01, contentDescription = null) },
        trailingIcon = if (query.isNotEmpty()) {
            {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(
                        imageVector = HugeIcons.Cancel01,
                        contentDescription = stringResource(R.string.setting_page_search_settings_clear),
                    )
                }
            }
        } else {
            null
        },
        singleLine = true,
        shape = RoundedCornerShape(22.dp),
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
        ),
    )
}

@Composable
private fun SettingsSearchEmpty(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = HugeIcons.SearchRemove,
            contentDescription = null,
            modifier = Modifier.size(36.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = stringResource(R.string.setting_page_search_settings_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun DirectoryRow(
    entry: SettingEntry,
    modifier: Modifier = Modifier,
    leading: @Composable () -> Unit = {
        Icon(entry.icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
    },
) {
    Row(
        modifier.fillMaxWidth().clickable(role = Role.Button, onClick = entry.onClick)
            .heightIn(min = 64.dp).padding(vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading()
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(entry.title, style = MaterialTheme.typography.titleMedium)
            Text(
                entry.description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ProviderConfigWarningCard(onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.setting_page_config_api_title), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.setting_page_config_api_desc), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.setting_page_config), style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.align(Alignment.End))
        }
    }
}

@Composable
private fun AllFilesAccessCard(onClick: () -> Unit) {
    DirectoryRow(
        SettingEntry(
            SettingGroup.DATA,
            HugeIcons.Folder01,
            stringResource(R.string.luzzy_all_files_title),
            stringResource(R.string.luzzy_all_files_desc),
            onClick = onClick,
        )
    )
}

private fun Context.openAllFilesAccessPage() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
    val appIntent = Intent(
        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
        Uri.fromParts("package", packageName, null),
    )
    try {
        startActivity(appIntent)
    } catch (_: ActivityNotFoundException) {
        runCatching { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
    }
}
