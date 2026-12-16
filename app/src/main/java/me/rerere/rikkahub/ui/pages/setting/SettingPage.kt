package me.rerere.rikkahub.ui.pages.setting

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.AiMagic
import me.rerere.hugeicons.stroke.Alert01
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
import me.rerere.hugeicons.stroke.Image02
import me.rerere.hugeicons.stroke.ImageUpload
import me.rerere.hugeicons.stroke.InLove
import me.rerere.hugeicons.stroke.LookTop
import me.rerere.hugeicons.stroke.MagicWand01
import me.rerere.hugeicons.stroke.McpServer
import me.rerere.hugeicons.stroke.Megaphone01
import me.rerere.hugeicons.stroke.Moon02
import me.rerere.hugeicons.stroke.Package01
import me.rerere.hugeicons.stroke.Puzzle
import me.rerere.hugeicons.stroke.Rocket01
import me.rerere.hugeicons.stroke.Search01
import me.rerere.hugeicons.stroke.SearchRemove
import me.rerere.hugeicons.stroke.ServerStack01
import me.rerere.hugeicons.stroke.Settings03
import me.rerere.hugeicons.stroke.Share04
import me.rerere.hugeicons.stroke.SmartPhone01
import me.rerere.hugeicons.stroke.Sun01
import me.rerere.hugeicons.stroke.UserCircle
import me.rerere.hugeicons.stroke.WavingHand01
import me.rerere.hugeicons.stroke.Zap
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.isNotConfigured
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.model.LuzzyRpPresets
import me.rerere.rikkahub.data.sync.importer.LocalImportScanner
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.components.ui.CardGroupScope
import me.rerere.rikkahub.ui.components.ui.ConnectedChoiceButtons
import me.rerere.rikkahub.ui.components.ui.ConnectedChoiceLabel
import me.rerere.rikkahub.ui.components.ui.StudioHeading
import me.rerere.rikkahub.ui.components.ui.UIAvatar
import me.rerere.rikkahub.ui.pages.chat.UserSettingsDialog
import me.rerere.rikkahub.ui.components.ui.permission.LocalNetworkPermissionCard
import me.rerere.rikkahub.ui.components.ui.permission.NotificationPermissionCard
import me.rerere.rikkahub.ui.components.ui.permission.rememberLocalNetworkPermissionState
import me.rerere.rikkahub.ui.components.ui.permission.rememberNotificationPermissionState
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.hooks.rememberColorMode
import me.rerere.rikkahub.ui.theme.ColorMode
import me.rerere.rikkahub.utils.plus
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

// 图标底色：同一组里的入口共用一种，整页只有三种颜色
private enum class SettingAccent { PRIMARY, TERTIARY, SECONDARY }

private val SettingAccent.containerColor: Color
    @Composable get() = when (this) {
        SettingAccent.PRIMARY -> MaterialTheme.colorScheme.primaryContainer
        SettingAccent.TERTIARY -> MaterialTheme.colorScheme.tertiaryContainer
        SettingAccent.SECONDARY -> MaterialTheme.colorScheme.secondaryContainer
    }

private val SettingAccent.contentColor: Color
    @Composable get() = when (this) {
        SettingAccent.PRIMARY -> MaterialTheme.colorScheme.onPrimaryContainer
        SettingAccent.TERTIARY -> MaterialTheme.colorScheme.onTertiaryContainer
        SettingAccent.SECONDARY -> MaterialTheme.colorScheme.onSecondaryContainer
    }

private enum class SettingGroup(@StringRes val titleRes: Int, val accent: SettingAccent) {
    GENERAL(R.string.setting_page_general_settings, SettingAccent.PRIMARY),
    CONTENT(R.string.setting_page_content_tools, SettingAccent.PRIMARY),
    MODEL(R.string.setting_page_model_and_services, SettingAccent.TERTIARY),
    DATA(R.string.setting_page_data_settings, SettingAccent.SECONDARY),
    ABOUT(R.string.setting_page_about, SettingAccent.PRIMARY),
}

/**
 * 设置首页的一个入口。首页分组和顶部搜索共用这一份清单，新增设置项只在这里加一条。
 * [inHome] 为 false 的条目只出现在搜索结果里：首页那几行带头像、社交入口等专属内容，不走通用行。
 */
private class SettingEntry(
    val group: SettingGroup,
    val icon: ImageVector,
    val title: String,
    val description: String,
    val inHome: Boolean = true,
    val onClick: () -> Unit,
) {
    fun matches(query: String, groupTitle: String): Boolean =
        title.contains(query, ignoreCase = true) ||
            description.contains(query, ignoreCase = true) ||
            groupTitle.contains(query, ignoreCase = true)
}

@Composable
fun SettingPage(vm: SettingVM = koinViewModel()) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val navController = LocalNavController.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val launchCount by vm.launchCount.collectAsStateWithLifecycle()
    val filesManager: FilesManager = koinInject()
    val context = LocalContext.current
    var hasAllFilesAccess by remember { mutableStateOf(LocalImportScanner.canScanAllFiles()) }
    LifecycleResumeEffect(Unit) {
        hasAllFilesAccess = LocalImportScanner.canScanAllFiles()
        onPauseOrDispose {}
    }
    val localNetworkPermission = rememberLocalNetworkPermissionState()
    val notificationPermission = rememberNotificationPermissionState()
    var showUserSettings by remember { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }

    if (!settings.init && launchCount > 100 && (launchCount - settings.sponsorAlertDismissedAt) >= 50) {
        AlertDialog(
            onDismissRequest = {
                vm.updateSettings { it.copy(sponsorAlertDismissedAt = launchCount) }
            },
            icon = { Icon(HugeIcons.WavingHand01, null) },
            title = { Text(stringResource(R.string.setting_page_sponsor_alert_title)) },
            text = { Text(stringResource(R.string.setting_page_sponsor_alert_desc)) },
            confirmButton = {
                Button(onClick = {
                    vm.updateSettings { it.copy(sponsorAlertDismissedAt = launchCount) }
                    navController.navigate(Screen.SettingDonate)
                }) {
                    Text(stringResource(R.string.setting_page_sponsor_alert_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    vm.updateSettings { it.copy(sponsorAlertDismissedAt = launchCount) }
                }) {
                    Text(stringResource(R.string.setting_page_sponsor_alert_dismiss))
                }
            },
        )
    }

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
    val shareText = stringResource(R.string.setting_page_share_text)
    val share = stringResource(R.string.setting_page_share)
    val noShareApp = stringResource(R.string.setting_page_no_share_app)

    val entries = listOf(
        // 通用设置
        SettingEntry(
            group = SettingGroup.GENERAL,
            icon = HugeIcons.UserCircle,
            title = userName,
            description = stringResource(R.string.luzzy_user_settings_entry_desc),
            inHome = false,
            onClick = { showUserSettings = true },
        ),
        SettingEntry(
            group = SettingGroup.GENERAL,
            icon = HugeIcons.Settings03,
            title = stringResource(R.string.setting_page_preferences),
            description = stringResource(R.string.setting_page_preferences_desc),
            onClick = { navController.navigate(Screen.SettingPreferences) },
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
            icon = HugeIcons.Book02,
            title = stringResource(R.string.knowledge_base_title),
            description = stringResource(R.string.knowledge_base_desc),
            onClick = { navController.navigate(Screen.KnowledgeBaseList) },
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
            description = stringResource(R.string.setting_page_default_model_desc),
            onClick = { navController.navigate(Screen.SettingModels) },
        ),
        SettingEntry(
            group = SettingGroup.MODEL,
            icon = HugeIcons.Folder01,
            title = stringResource(R.string.local_models_setting_title),
            description = stringResource(R.string.local_models_setting_desc),
            onClick = { navController.navigate(Screen.SettingLocalModels) },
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
            description = stringResource(R.string.setting_page_providers_desc),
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
            icon = HugeIcons.Image02,
            title = stringResource(R.string.setting_page_media),
            description = stringResource(R.string.setting_page_media_desc),
            onClick = { navController.navigate(Screen.SettingMedia) },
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
        SettingEntry(
            group = SettingGroup.MODEL,
            icon = HugeIcons.ServerStack01,
            title = stringResource(R.string.setting_page_web_server),
            description = stringResource(R.string.setting_page_web_server_desc),
            onClick = { navController.navigate(Screen.SettingWeb) },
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
            inHome = false,
            onClick = { navController.navigate(Screen.SettingAbout) },
        ),
        SettingEntry(
            group = SettingGroup.ABOUT,
            icon = HugeIcons.Rocket01,
            title = stringResource(R.string.setting_page_quick_start),
            description = stringResource(R.string.setting_page_quick_start_desc),
            onClick = { navController.navigate(Screen.QuickStart) },
        ),
        SettingEntry(
            group = SettingGroup.ABOUT,
            icon = HugeIcons.Bookshelf01,
            title = stringResource(R.string.setting_page_request_logs),
            description = stringResource(R.string.setting_page_request_logs_desc),
            onClick = { navController.navigate(Screen.Log) },
        ),
        SettingEntry(
            group = SettingGroup.ABOUT,
            icon = HugeIcons.InLove,
            title = stringResource(R.string.setting_page_donate),
            description = stringResource(R.string.setting_page_donate_desc),
            onClick = { navController.navigate(Screen.SettingDonate) },
        ),
        SettingEntry(
            group = SettingGroup.ABOUT,
            icon = HugeIcons.Share04,
            title = stringResource(R.string.setting_page_share),
            description = stringResource(R.string.setting_page_share_desc),
            onClick = {
                val intent = Intent(Intent.ACTION_SEND)
                intent.type = "text/plain"
                intent.putExtra(Intent.EXTRA_TEXT, shareText)
                try {
                    context.startActivity(Intent.createChooser(intent, share))
                } catch (e: ActivityNotFoundException) {
                    Toast.makeText(context, noShareApp, Toast.LENGTH_SHORT).show()
                }
            },
        ),
    )

    val query = searchQuery.trim()
    val matchedEntries = if (query.isEmpty()) {
        emptyList()
    } else {
        entries.filter { it.matches(query, groupTitles[it.group].orEmpty()) }
    }

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = {
                    Text(text = stringResource(R.string.settings))
                },
                navigationIcon = {
                    BackButton()
                },
                scrollBehavior = scrollBehavior,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                )
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                // 搜索时键盘会挡住列表下半截，留出键盘的高度
                .imePadding(),
            contentPadding = innerPadding + PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item("settings-search") {
                SettingsSearchField(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                )
            }

            if (query.isNotEmpty()) {
                // 搜索时只留结果：分组、提醒卡片和标题都收起来
                if (matchedEntries.isEmpty()) {
                    item("settings-search-empty") {
                        SettingsSearchEmpty()
                    }
                } else {
                    item("settings-search-results") {
                        CardGroup {
                            matchedEntries.forEach { entry ->
                                item(
                                    onClick = entry.onClick,
                                    leadingContent = {
                                        CardGroupIcon(
                                            icon = entry.icon,
                                            containerColor = entry.group.accent.containerColor,
                                            contentColor = entry.group.accent.contentColor,
                                        )
                                    },
                                    overlineContent = { Text(groupTitles[entry.group].orEmpty()) },
                                    supportingContent = { Text(entry.description) },
                                    headlineContent = { Text(entry.title) },
                                )
                            }
                        }
                    }
                }
            } else {
                item("settings-heading") {
                    StudioHeading(
                        title = stringResource(R.string.app_name),
                        description = stringResource(R.string.studio_settings_desc),
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                    )
                }
                if (settings.isNotConfigured()) {
                    item {
                        ProviderConfigWarningCard(
                            onClick = { navController.navigate(Screen.QuickStart) }
                        )
                    }
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !hasAllFilesAccess) {
                    item("allFilesAccess") {
                        AllFilesAccessCard(
                            onClick = { context.openAllFilesAccessPage() },
                        )
                    }
                }

                if (localNetworkPermission?.allRequiredPermissionsGranted == false) {
                    item("localNetworkPermission") {
                        LocalNetworkPermissionCard(permissionState = localNetworkPermission)
                    }
                }

                if (notificationPermission?.allRequiredPermissionsGranted == false) {
                    item("notificationPermission") {
                        NotificationPermissionCard(permissionState = notificationPermission)
                    }
                }

                SettingGroup.entries.forEach { group ->
                    item("group-${group.name}") {
                        val containerColor = group.accent.containerColor
                        val contentColor = group.accent.contentColor
                        CardGroup(
                            title = { Text(stringResource(group.titleRes)) },
                        ) {
                            when (group) {
                                SettingGroup.GENERAL -> {
                                    item(
                                        onClick = { showUserSettings = true },
                                        leadingContent = {
                                            UIAvatar(
                                                name = userName,
                                                value = settings.displaySetting.userAvatar,
                                                modifier = Modifier.size(40.dp),
                                            )
                                        },
                                        supportingContent = { Text(stringResource(R.string.luzzy_user_settings_entry_desc)) },
                                        headlineContent = { Text(userName) },
                                    )
                                    ColorModeItem(
                                        onChanged = {
                                            navController.navigate(Screen.Setting) {
                                                popUpTo(Screen.Setting) {
                                                    inclusive = true
                                                }
                                            }
                                        },
                                    )
                                }

                                SettingGroup.ABOUT -> {
                                    item(
                                        onClick = { navController.navigate(Screen.SettingAbout) },
                                        leadingContent = {
                                            CardGroupIcon(
                                                HugeIcons.Clapping01,
                                                containerColor = containerColor,
                                                contentColor = contentColor,
                                            )
                                        },
                                        supportingContent = { Text(stringResource(R.string.setting_page_about_desc)) },
                                        headlineContent = { Text(stringResource(R.string.setting_page_about)) },
                                    )
                                }

                                else -> Unit
                            }
                            entries.forEach { entry ->
                                if (entry.group == group && entry.inHome) {
                                    item(
                                        onClick = entry.onClick,
                                        leadingContent = {
                                            CardGroupIcon(
                                                entry.icon,
                                                containerColor = containerColor,
                                                contentColor = contentColor,
                                            )
                                        },
                                        supportingContent = { Text(entry.description) },
                                        headlineContent = { Text(entry.title) },
                                    )
                                }
                            }
                        }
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
        shape = CircleShape,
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

private fun ColorMode.icon(): ImageVector = when (this) {
    ColorMode.SYSTEM -> HugeIcons.SmartPhone01
    ColorMode.LIGHT -> HugeIcons.Sun01
    ColorMode.DARK -> HugeIcons.Moon02
}

// 外观模式：整页只有这一行带分段按钮，单独拆出来。
// CardGroup 的内容 lambda 是普通 DSL，不能调 composable，所以状态放在 formItem 的内容里。
private fun CardGroupScope.ColorModeItem(onChanged: () -> Unit) = formItem {
    var colorMode by rememberColorMode()
    val containerColor = MaterialTheme.colorScheme.primaryContainer
    val contentColor = MaterialTheme.colorScheme.onPrimaryContainer
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        CardGroupIcon(colorMode.icon(), containerColor = containerColor, contentColor = contentColor)
        Text(stringResource(R.string.setting_page_color_mode))
    }
    ConnectedChoiceButtons(
        options = ColorMode.entries,
        selected = colorMode,
        onSelect = {
            colorMode = it
            onChanged()
        },
    ) { mode, selected ->
        ConnectedChoiceLabel(
            text = when (mode) {
                ColorMode.SYSTEM -> stringResource(R.string.setting_page_color_mode_system)
                ColorMode.LIGHT -> stringResource(R.string.setting_page_color_mode_light)
                ColorMode.DARK -> stringResource(R.string.setting_page_color_mode_dark)
            },
            selected = selected,
            icon = mode.icon(),
        )
    }
}

@Composable
private fun ProviderConfigWarningCard(onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .background(MaterialTheme.colorScheme.error, MaterialShapes.Cookie9Sided.toShape()),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = HugeIcons.Alert01,
                        contentDescription = null,
                        modifier = Modifier.size(28.dp),
                        tint = MaterialTheme.colorScheme.onError,
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.setting_page_config_api_title),
                        style = MaterialTheme.typography.titleMediumEmphasized,
                    )
                    Text(
                        text = stringResource(R.string.setting_page_config_api_desc),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            Button(
                onClick = onClick,
                modifier = Modifier.align(Alignment.End),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) {
                Text(stringResource(R.string.setting_page_config))
            }
        }
    }
}

@Composable
private fun AllFilesAccessCard(onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .background(
                        MaterialTheme.colorScheme.tertiary,
                        MaterialShapes.Cookie9Sided.toShape(),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = HugeIcons.Folder01,
                    contentDescription = null,
                    modifier = Modifier.size(28.dp),
                    tint = MaterialTheme.colorScheme.onTertiary,
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.luzzy_all_files_title),
                    style = MaterialTheme.typography.titleMediumEmphasized,
                )
                Text(
                    text = stringResource(R.string.luzzy_all_files_desc),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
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
