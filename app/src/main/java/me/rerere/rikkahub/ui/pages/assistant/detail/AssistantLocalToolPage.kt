package me.rerere.rikkahub.ui.pages.assistant.detail

import android.Manifest
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.hugeicons.stroke.Book01
import me.rerere.hugeicons.stroke.Calendar03
import me.rerere.hugeicons.stroke.AiMagic
import me.rerere.rikkahub.data.ai.tools.local.FIXED_SYSTEM_TOOLS
import me.rerere.rikkahub.data.ai.tools.local.LocalToolCategory
import me.rerere.rikkahub.data.ai.tools.local.LocalToolCatalog
import me.rerere.rikkahub.data.ai.tools.local.LocalToolSpec
import me.rerere.rikkahub.data.ai.dedup.resolveRpDedupEmbedding
import me.rerere.rikkahub.data.model.effectiveLocalTools
import me.rerere.rikkahub.data.model.RP_DEDUP_CAPABILITY_ID
import me.rerere.rikkahub.data.model.RpDedupMode
import me.rerere.hugeicons.stroke.ChartLineData01
import me.rerere.hugeicons.stroke.ClipboardPaste
import me.rerere.hugeicons.stroke.Clock01
import me.rerere.hugeicons.stroke.Code
import me.rerere.hugeicons.stroke.Dice
import me.rerere.hugeicons.stroke.FileEdit
import me.rerere.hugeicons.stroke.Folder01
import me.rerere.hugeicons.stroke.GlobalSearch
import me.rerere.hugeicons.stroke.JavaScript
import me.rerere.hugeicons.stroke.MessageQuestion
import me.rerere.hugeicons.stroke.Puzzle
import me.rerere.hugeicons.stroke.Search01
import me.rerere.hugeicons.stroke.SmartPhone01
import me.rerere.hugeicons.stroke.Sparkles
import me.rerere.hugeicons.stroke.Tap01
import me.rerere.hugeicons.stroke.UserGroup
import me.rerere.hugeicons.stroke.VolumeHigh
import me.rerere.hugeicons.stroke.Video01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.model.DefaultAssistant
import me.rerere.rikkahub.data.model.withTimeInfoEnabled
import me.rerere.rikkahub.data.ai.tools.local.LocalToolOption
import me.rerere.rikkahub.data.bilibili.BilibiliDataSource
import me.rerere.rikkahub.data.bilibili.BilibiliLoginState
import me.rerere.rikkahub.data.craft.compareCraftVersions
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantMemoryMode
import me.rerere.rikkahub.data.model.LuzzyPresetRules
import me.rerere.rikkahub.data.skills.SkillManager
import me.rerere.rikkahub.data.skills.SkillMetadata
import me.rerere.rikkahub.phoneuse.PhoneUseManager
import me.rerere.rikkahub.phoneuse.isFloatingChatWindowOn
import me.rerere.rikkahub.phoneuse.isPhoneUseCheckedInSystem
import me.rerere.rikkahub.ui.components.knowledge.KnowledgeBaseBindingSheet
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.components.ui.UIAvatar
import me.rerere.rikkahub.ui.components.ui.permission.PermissionInfo
import me.rerere.rikkahub.ui.components.ui.permission.PermissionManager
import me.rerere.rikkahub.ui.components.ui.permission.rememberPermissionState
import me.rerere.rikkahub.ui.pages.knowledge.rememberKnowledgeRepository
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.utils.hasUsageStatsPermission
import me.rerere.rikkahub.utils.openAccessibilitySettings
import me.rerere.rikkahub.utils.openUsageAccessSettings
import me.rerere.ui.toast.ToastType
import kotlin.math.roundToInt
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import org.koin.core.parameter.parametersOf

@Composable
fun AssistantLocalToolPage(id: String) {
    val vm: AssistantDetailVM = koinViewModel(
        parameters = {
            parametersOf(id)
        }
    )
    val assistant by vm.assistant.collectAsStateWithLifecycle()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = {
                    Text(stringResource(R.string.assistant_page_tool_list))
                },
                navigationIcon = {
                    BackButton()
                },
                scrollBehavior = scrollBehavior,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface,
    ) { innerPadding ->
        AssistantLocalToolContent(
            innerPadding = innerPadding,
            assistant = assistant,
            onUpdate = { vm.update(it) }
        )
    }
}

@Composable
private fun AssistantLocalToolContent(
    innerPadding: PaddingValues,
    assistant: Assistant,
    onUpdate: (Assistant) -> Unit
) {
    val context = LocalContext.current
    val toaster = LocalToaster.current
    val navController = LocalNavController.current
    val settingsStore: SettingsStore = koinInject()
    val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
    val skillManager: SkillManager = koinInject()
    var skills by remember { mutableStateOf<List<SkillMetadata>>(emptyList()) }
    LaunchedEffect(Unit) {
        skills = withContext(Dispatchers.IO) { skillManager.listSkills() }
    }
    val scope = rememberCoroutineScope()
    val phoneUseManager: PhoneUseManager = koinInject()
    val craftStore: me.rerere.rikkahub.data.craft.CraftStore = koinInject()
    val bilibiliRepository: BilibiliDataSource = koinInject()
    val craftInstaller: me.rerere.rikkahub.data.craft.CraftInstaller = koinInject()
    val pythonManager: me.rerere.rikkahub.data.craft.PythonRuntimeManager = koinInject()
    val craftState by craftStore.state.collectAsStateWithLifecycle()
    val craftManifest by craftStore.manifest.collectAsStateWithLifecycle()
    val craftProgress by craftInstaller.progress.collectAsStateWithLifecycle()
    val pythonState by pythonManager.state.collectAsStateWithLifecycle()
    val craftApps = craftManifest.apps.filterNot { it.experimental }
    val craftAbi = craftStore.abi()
    val phoneUseServiceOn = phoneUseManager.controller.collectAsStateWithLifecycle().value != null
    // 系统设置里勾选着但服务没连上：被系统停掉了，要关掉重开。从系统设置回来时重新读
    var phoneUseCheckedInSystem by remember { mutableStateOf(isPhoneUseCheckedInSystem(context)) }
    LifecycleResumeEffect(Unit) {
        phoneUseCheckedInSystem = isPhoneUseCheckedInSystem(context)
        onPauseOrDispose {}
    }
    val phoneUseServiceStopped = !phoneUseServiceOn && phoneUseCheckedInSystem
    val permissionRequiredText =
        stringResource(R.string.assistant_page_local_tools_screen_time_permission_required)
    val floatingWindowRequiredText =
        stringResource(R.string.assistant_page_local_tools_phone_use_floating_window_required)
    val enableServiceText = stringResource(R.string.assistant_page_local_tools_phone_use_enable_service)
    val restartServiceText = stringResource(R.string.assistant_page_local_tools_phone_use_restart_service)
    val craftInstallFailedText = stringResource(R.string.craft_install_failed)
    val craftOperationFailedText = stringResource(R.string.craft_operation_failed)
    val craftAllInstalledText = stringResource(R.string.craft_install_all_done)
    val craftAllFailedText = stringResource(R.string.craft_install_all_partial)
    var craftAppSheetId by remember { mutableStateOf<String?>(null) }
    var selectedToolGroup by remember { mutableStateOf<String?>(null) }
    var toolSearch by remember { mutableStateOf("") }
    var enableCalendarAfterPermission by remember { mutableStateOf(false) }
    var enableLocationAfterPermission by remember { mutableStateOf(false) }
    var bilibiliLogin by remember { mutableStateOf<BilibiliLoginState?>(null) }
    var checkingBilibiliLogin by remember { mutableStateOf(false) }
    var showKnowledgeBindingSheet by remember { mutableStateOf(false) }
    val knowledgeRepository = rememberKnowledgeRepository()
    // 绑定数量只用于「已绑定 N 个库」这一行文案；面板关掉后重算，保证与知识库页改动的结果一致
    var boundKnowledgeCount by remember { mutableStateOf(0) }
    LaunchedEffect(assistant.id, showKnowledgeBindingSheet) {
        if (showKnowledgeBindingSheet) return@LaunchedEffect
        boundKnowledgeCount = runCatching {
            knowledgeRepository.accessibleBaseIds(assistant.id.toString()).size
        }.getOrDefault(0)
    }

    fun refreshBilibiliLogin() {
        scope.launch {
            checkingBilibiliLogin = true
            bilibiliLogin = bilibiliRepository.loginState()
            checkingBilibiliLogin = false
        }
    }

    LifecycleResumeEffect(Unit) {
        refreshBilibiliLogin()
        onPauseOrDispose {}
    }

    val calendarPermissionState = rememberPermissionState(
        permissions = setOf(
            PermissionInfo(
                permission = Manifest.permission.READ_CALENDAR,
                displayName = { Text(stringResource(R.string.permission_calendar_read)) },
                usage = { Text(stringResource(R.string.permission_calendar_read_desc)) },
                required = true
            ),
            PermissionInfo(
                permission = Manifest.permission.WRITE_CALENDAR,
                displayName = { Text(stringResource(R.string.permission_calendar_write)) },
                usage = { Text(stringResource(R.string.permission_calendar_write_desc)) },
                required = true
            ),
        ),
        onPermissionResult = { results ->
            if (enableCalendarAfterPermission) {
                val granted = results[Manifest.permission.READ_CALENDAR] == true &&
                    results[Manifest.permission.WRITE_CALENDAR] == true
                if (granted) {
                    onUpdate(
                        assistant.copy(
                            localTools = (assistant.localTools + LocalToolOption.Calendar).distinct()
                        )
                    )
                }
                enableCalendarAfterPermission = false
            }
        },
    )
    PermissionManager(
        permissionState = calendarPermissionState,
        onRequestCancelled = { enableCalendarAfterPermission = false },
    )

    val locationPermissionState = rememberPermissionState(
        permissions = setOf(
            PermissionInfo(
                permission = Manifest.permission.ACCESS_FINE_LOCATION,
                displayName = { Text(stringResource(R.string.permission_location_fine)) },
                usage = { Text(stringResource(R.string.permission_location_fine_desc)) },
                required = true
            ),
            PermissionInfo(
                permission = Manifest.permission.ACCESS_COARSE_LOCATION,
                displayName = { Text(stringResource(R.string.permission_location_coarse)) },
                usage = { Text(stringResource(R.string.permission_location_coarse_desc)) },
                required = false
            ),
        ),
        onPermissionResult = { results ->
            if (enableLocationAfterPermission) {
                if (results[Manifest.permission.ACCESS_FINE_LOCATION] == true) {
                    onUpdate(
                        assistant.copy(
                            localTools = (assistant.localTools + LocalToolOption.Location).distinct()
                        )
                    )
                }
                enableLocationAfterPermission = false
            }
        },
    )
    PermissionManager(
        permissionState = locationPermissionState,
        onRequestCancelled = { enableLocationAfterPermission = false },
    )

    fun toggleLocalTool(option: LocalToolOption, enabled: Boolean) {
        if (assistant.id == DefaultAssistant.id && option == LocalToolOption.BilibiliVideo && !enabled) return
        if (option == LocalToolOption.TimeInfo) {
            onUpdate(assistant.withTimeInfoEnabled(enabled))
            return
        }
        // 没有悬浮窗就看不到 AI 在做什么、也不方便随时停下，先去把它打开，这次不开启工具
        if (enabled && option == LocalToolOption.PhoneUse &&
            !isFloatingChatWindowOn(context, settingsStore.settingsFlow.value)
        ) {
            toaster.show(message = floatingWindowRequiredText, type = ToastType.Warning)
            navController.navigate(Screen.SettingPreferencesNotification)
            return
        }
        // 无障碍服务还没开时带用户去系统设置，开关照常打开，开完服务就能用
        if (enabled && option == LocalToolOption.PhoneUse && !phoneUseServiceOn) {
            toaster.show(
                message = if (phoneUseServiceStopped) restartServiceText else enableServiceText,
                type = ToastType.Warning,
            )
            context.openAccessibilitySettings()
        }
        if (enabled && option == LocalToolOption.ScreenTime && !context.hasUsageStatsPermission()) {
            toaster.show(message = permissionRequiredText, type = ToastType.Warning)
            context.openUsageAccessSettings()
        }
        if (enabled && option == LocalToolOption.Calendar && !calendarPermissionState.allPermissionsGranted) {
            enableCalendarAfterPermission = true
            calendarPermissionState.requestPermissions()
            return
        }
        if (enabled && option == LocalToolOption.Location && !locationPermissionState.allRequiredPermissionsGranted) {
            enableLocationAfterPermission = true
            locationPermissionState.requestPermissions()
            return
        }
        val newLocalTools = if (enabled) {
            assistant.localTools + option
        } else {
            assistant.localTools - option
        }
        onUpdate(assistant.copy(localTools = newLocalTools))
    }

    fun setLocalTool(option: LocalToolOption, enabled: Boolean) {
        if (assistant.id == DefaultAssistant.id && option == LocalToolOption.BilibiliVideo && !enabled) return
        if (option == LocalToolOption.TimeInfo) {
            onUpdate(assistant.withTimeInfoEnabled(enabled))
            return
        }
        onUpdate(
            assistant.copy(
                localTools = if (enabled) {
                    (assistant.localTools + option).distinct()
                } else {
                    assistant.localTools - option
                }
            )
        )
    }

    fun installCraft(appId: String) {
        if (craftInstaller.progress.value != null) return
        scope.launch {
            runCatching {
                craftInstaller.install(appId, assistant.workspaceId?.toString())
            }.onFailure { error ->
                toaster.show(
                    message = error.message ?: craftInstallFailedText,
                    type = ToastType.Error,
                )
            }
        }
    }

    fun installPython() {
        if (pythonManager.state.value is me.rerere.rikkahub.data.craft.PythonRuntimeState.Installing) return
        scope.launch {
            runCatching { pythonManager.install() }.onFailure { error ->
                toaster.show(message = error.message ?: craftInstallFailedText, type = ToastType.Error)
            }
        }
    }

    fun installAllCraft() {
        if (craftInstaller.progress.value != null) return
        if (pythonManager.state.value is me.rerere.rikkahub.data.craft.PythonRuntimeState.Installing) return
        val targets = craftApps
            .filter { app -> !app.experimental && app.assetFor(craftAbi) != null }
            .filter { app ->
                val installed = craftState.installed[app.id]
                installed == null || compareCraftVersions(app.version, installed.version) > 0
            }
            .map { it.id }
        val pythonMissing = pythonManager.state.value !is me.rerere.rikkahub.data.craft.PythonRuntimeState.Installed
        if (targets.isEmpty() && !pythonMissing) return
        scope.launch {
            runCatching {
                var failed = 0
                var lastError: String? = null
                val pythonInstalled = if (pythonMissing) {
                    pythonManager.install().onFailure { error ->
                        failed++
                        lastError = error.message
                    }.isSuccess
                } else {
                    false
                }
                var installedCount = if (pythonInstalled) 1 else 0
                if (targets.isNotEmpty()) {
                    val result = craftInstaller.installAll(targets, assistant.workspaceId?.toString())
                    installedCount += result.installed
                    failed += result.failed
                    if (result.lastError != null) lastError = result.lastError
                }
                if (failed == 0) {
                    toaster.show(
                        message = craftAllInstalledText.format(installedCount),
                        type = ToastType.Success,
                    )
                } else {
                    toaster.show(
                        message = craftAllFailedText.format(installedCount, failed, lastError.orEmpty()),
                        type = ToastType.Error,
                    )
                }
            }.onFailure { error ->
                toaster.show(
                    message = error.message ?: craftInstallFailedText,
                    type = ToastType.Error,
                )
            }
        }
    }

    fun uninstallCraft(appId: String) {
        if (craftInstaller.progress.value != null) return
        scope.launch {
            runCatching {
                craftInstaller.uninstall(appId)
            }.onFailure { error ->
                toaster.show(
                    message = error.message ?: craftOperationFailedText,
                    type = ToastType.Error,
                )
            }
        }
    }

    val codeOptions = listOf(
        LocalToolOption.JavascriptEngine,
        LocalToolOption.KnowledgeBase,
        LocalToolOption.AgentTeam,
        LocalToolOption.TimeInfo,
        LocalToolOption.Clipboard,
        LocalToolOption.Tts,
        LocalToolOption.AskUser,
        LocalToolOption.ScreenTime,
        LocalToolOption.Calendar,
        LocalToolOption.ChartDisplay,
        LocalToolOption.PhoneUse,
        LocalToolOption.SemanticSearch,
    )
    val knowledgeEnabled = assistant.id == DefaultAssistant.id ||
        LocalToolOption.KnowledgeBase in assistant.localTools
    val codeEnabled = codeOptions.count { option ->
        if (option == LocalToolOption.KnowledgeBase) knowledgeEnabled else option in assistant.localTools
    }
    val codeSearchEntries = codeOptions.map { option ->
        val spec = LocalToolCatalog.spec(option) ?: error("Not a code tool")
        option to (spec.titleText() to spec.descriptionText())
    }
    val rpOptions = listOf(LocalToolOption.RpGrep, LocalToolOption.RpRandom, LocalToolOption.RpEnhanced)
    val rpEnabled = rpOptions.count { it in assistant.localTools }
    val visiblePresetCount = LuzzyPresetRules.visible(settings.modeInjections)
        .count { it.id in assistant.modeInjectionIds }
    val pythonReady = pythonState is me.rerere.rikkahub.data.craft.PythonRuntimeState.Installed
    // 摘要把 Python 运行时也算作一个组件，和下方总览卡的 X/Y 口径保持一致
    val installedCraft = craftApps.count { app ->
        craftState.installed[app.id]?.let { installed ->
            compareCraftVersions(app.version, installed.version) <= 0
        } == true
    } + if (pythonReady) 1 else 0
    val craftComponentCount = craftApps.size + 1

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(innerPadding)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        CardGroup {
            formItem(
                headlineContent = {
                    Text(assistant.name, style = MaterialTheme.typography.titleLarge)
                },
                supportingContent = {
                    Text(stringResource(R.string.assistant_tools_catalog_enabled, assistant.localTools.size))
                },
                leadingContent = {
                    UIAvatar(
                        name = assistant.name,
                        value = assistant.avatar,
                        modifier = Modifier.size(44.dp),
                        shape = MaterialTheme.shapes.medium,
                    )
                },
            ) {}
        }
        OutlinedTextField(
            value = toolSearch,
            onValueChange = { toolSearch = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text(stringResource(R.string.assistant_tools_search)) },
        )
        Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    null to stringResource(R.string.assistant_tools_all),
                    "Strategy" to stringResource(R.string.assistant_page_tool_strategy_title),
                    "Search" to stringResource(R.string.assistant_detail_web_search),
                    "Media" to stringResource(R.string.assistant_page_tool_group_media),
                    "Code" to stringResource(R.string.assistant_page_tool_group_code),
                    "System" to stringResource(R.string.system_tool_group),
                    "Craft" to stringResource(R.string.craft_section_title),
                    "RP" to stringResource(R.string.assistant_page_tool_group_rp),
                    "Extensions" to stringResource(R.string.assistant_page_tool_group_extensions),
                ).forEach { (group, label) ->
                    FilterChip(
                        selected = selectedToolGroup == group,
                        onClick = { selectedToolGroup = group },
                        label = { Text(label) },
                    )
                }
            }
        val searchFilter = toolSearch.trim().lowercase()
        val groupAllowed: (String) -> Boolean = { key -> selectedToolGroup == null || selectedToolGroup == key }
        val matches: (String, String?) -> Boolean = { title, description ->
            searchFilter.isBlank() || title.lowercase().contains(searchFilter) ||
                description?.lowercase()?.contains(searchFilter) == true
        }
        val codeMatches = codeSearchEntries.filter { (_, text) -> matches(text.first, text.second) }.map { it.first }.toSet()
        val craftMatches = craftApps.filter { app ->
            matches(app.name, app.summary + " " + app.capabilities.joinToString(" ") + " " + app.formatsRead.joinToString(" ") + " " + app.formatsWrite.joinToString(" "))
        }
        val showPresets = groupAllowed("Extensions") && settings.modeInjections.any { it.id in assistant.modeInjectionIds && matches(it.name, null) }
        val showLorebooks = groupAllowed("Extensions") && settings.lorebooks.any { it.id in assistant.lorebookIds && matches(it.name, it.description) }
        val showQuickMessages = groupAllowed("Extensions") && settings.quickMessages.any { it.id in assistant.quickMessageIds && matches(it.title.ifBlank { it.content }, it.content) }
        val showSkills = groupAllowed("Extensions") && skills.any { it.name in assistant.enabledSkills && matches(it.name, it.description) }
        val showStrategy = groupAllowed("Strategy") && matches(stringResource(R.string.assistant_page_tool_strategy_title), stringResource(R.string.assistant_page_tool_strategy_desc))
        val showSearch = groupAllowed("Search") && matches(stringResource(R.string.assistant_detail_web_search), stringResource(R.string.assistant_detail_search_desc, settings.searchServices.getOrNull(settings.searchServiceSelected)?.displayName ?: ""))
        val bilibiliSpec = LocalToolCatalog.spec(LocalToolOption.BilibiliVideo)
        val bilibiliTitle = bilibiliSpec?.titleText() ?: stringResource(R.string.assistant_page_local_tools_bilibili_title)
        val bilibiliDesc = bilibiliSpec?.descriptionText() ?: stringResource(R.string.assistant_page_local_tools_bilibili_desc)
        val showBilibili = groupAllowed("Media") && matches(bilibiliTitle, bilibiliDesc)
        val showCode = groupAllowed("Code") && codeMatches.isNotEmpty()
        val systemTools = LocalToolCatalog.specs.filter { it.category == LocalToolCategory.SYSTEM }.mapNotNull { spec ->
            val option = spec.option
            val title = spec.titleRes ?: return@mapNotNull null
            val description = spec.descriptionRes ?: return@mapNotNull null
            Triple(option, title, description)
        }.filter { (_, title, description) -> matches(stringResource(title), stringResource(description)) }
        val showSystem = groupAllowed("System") && systemTools.isNotEmpty()
        val showKnowledge = groupAllowed("Code") && LocalToolOption.KnowledgeBase in codeMatches
        val showCraft = groupAllowed("Craft") && craftMatches.isNotEmpty()
        val rpDedupCapability = LocalToolCatalog.capability(RP_DEDUP_CAPABILITY_ID)
        val rpDedupTitle = rpDedupCapability?.let { stringResource(it.titleRes) }
            ?: stringResource(R.string.assistant_page_tool_rp_dedup_title)
        val rpDedupDescription = rpDedupCapability?.let { stringResource(it.descriptionRes) }
            ?: stringResource(R.string.assistant_page_tool_rp_dedup_desc)
        val rpDedupMatch = matches(rpDedupTitle, rpDedupDescription)
        val rpMatches = rpOptions.filter { option ->
            val title = LocalToolCatalog.spec(option)?.titleText().orEmpty()
            matches(title, null)
        }.toSet()
        val showRp = groupAllowed("RP") && (rpMatches.isNotEmpty() || rpDedupMatch)
        val anyResults = showStrategy || showSearch || showBilibili || showCode || showCraft || showRp || showSystem ||
            showPresets || showLorebooks || showQuickMessages || showSkills
        if ((searchFilter.isNotBlank() || selectedToolGroup != null) && !anyResults) {
            Text(
                text = stringResource(R.string.assistant_tools_no_results),
                modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        if (showStrategy) ToolCatalogSection(
            icon = HugeIcons.AiMagic,
            title = stringResource(R.string.assistant_page_tool_strategy_title),
            summary = stringResource(R.string.assistant_page_tool_strategy_desc),
        ) {
            ToolFormRow(
                icon = HugeIcons.AiMagic,
                title = stringResource(R.string.assistant_page_tool_strategy_label),
                dividerBefore = false,
                description = {
                    Text(
                        text = stringResource(R.string.assistant_page_tool_strategy_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
            ) {
                val modes = me.rerere.ai.provider.ToolChoiceMode.entries
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    modes.forEachIndexed { index, mode ->
                        SegmentedButton(
                            selected = assistant.toolCallStrategy == mode,
                            enabled = !assistant.isBuiltIn,
                            onClick = { onUpdate(assistant.copy(toolCallStrategy = mode)) },
                            shape = SegmentedButtonDefaults.itemShape(index, modes.size),
                        ) {
                            Text(
                                stringResource(
                                    when (mode) {
                                        me.rerere.ai.provider.ToolChoiceMode.AUTO -> R.string.assistant_page_tool_strategy_auto
                                        me.rerere.ai.provider.ToolChoiceMode.REQUIRED -> R.string.assistant_page_tool_strategy_required
                                    }
                                )
                            )
                        }
                    }
                }
            }
        }

        if (showSearch) ToolCatalogSection(
            icon = HugeIcons.GlobalSearch,
            title = stringResource(R.string.assistant_detail_web_search),
            summary = stringResource(
                R.string.assistant_detail_search_desc,
                settings.searchServices
                    .getOrNull(settings.searchServiceSelected)
                    ?.displayName
                    ?: stringResource(R.string.setting_page_search_service),
            ),
        ) {
            ToolSwitchRow(
                icon = HugeIcons.GlobalSearch,
                title = stringResource(R.string.assistant_detail_web_search),
                checked = assistant.enableWebSearch,
                enabled = !assistant.isBuiltIn,
                onCheckedChange = { enabled -> onUpdate(assistant.copy(enableWebSearch = enabled)) },
                dividerBefore = false,
                visible = true,
                description = {
                    Text(
                        text = stringResource(
                            R.string.assistant_detail_search_desc,
                            settings.searchServices
                                .getOrNull(settings.searchServiceSelected)
                                ?.displayName
                                ?: stringResource(R.string.setting_page_search_service),
                        ),
                        modifier = Modifier.clickable {
                            navController.navigate(Screen.SettingSearch)
                        },
                    )
                },
            )
        }

        if (showBilibili) {
            ToolCatalogSection(
                icon = HugeIcons.Video01,
                title = bilibiliTitle,
                summary = bilibiliDesc,
            ) {
                ToolSwitchRow(
                    icon = HugeIcons.Video01,
                    title = bilibiliTitle,
                    checked = assistant.id == DefaultAssistant.id || LocalToolOption.BilibiliVideo in assistant.localTools,
                    enabled = assistant.id != DefaultAssistant.id,
                    onCheckedChange = { toggleLocalTool(LocalToolOption.BilibiliVideo, it) },
                    dividerBefore = false,
                    description = {
                        Text(if (assistant.id == DefaultAssistant.id) {
                            stringResource(R.string.assistant_page_local_tools_bilibili_locked)
                        } else {
                            bilibiliDesc
                        })
                    },
                )
                BilibiliLoginRow(
                    loginState = bilibiliLogin,
                    checking = checkingBilibiliLogin,
                    onLogin = { navController.navigate(Screen.BilibiliLogin) },
                    onLogout = {
                        scope.launch {
                            bilibiliRepository.logout()
                            refreshBilibiliLogin()
                        }
                    },
                )
            }
        }

        if (showCode) ToolCatalogSection(
            icon = HugeIcons.Code,
            title = stringResource(R.string.assistant_page_tool_group_code),
            summary = stringResource(R.string.assistant_page_tool_group_code_summary, codeEnabled, codeOptions.size),
        ) {
            ToolSwitchRow(
                icon = HugeIcons.JavaScript,
                title = stringResource(R.string.assistant_page_local_tools_javascript_engine_title),
                checked = LocalToolOption.JavascriptEngine in assistant.localTools,
                enabled = !assistant.isBuiltIn,
                onCheckedChange = { toggleLocalTool(LocalToolOption.JavascriptEngine, it) },
                dividerBefore = false,
                description = { Text(stringResource(R.string.assistant_page_local_tools_javascript_engine_desc)) },
                visible = LocalToolOption.JavascriptEngine in codeMatches,
            )
            ToolSwitchRow(
                icon = HugeIcons.Book01,
                title = stringResource(R.string.assistant_page_local_tools_knowledge_title),
                checked = knowledgeEnabled,
                enabled = assistant.id != DefaultAssistant.id,
                onCheckedChange = { toggleLocalTool(LocalToolOption.KnowledgeBase, it) },
                dividerBefore = LocalToolOption.JavascriptEngine in codeMatches,
                description = {
                    Text(
                        stringResource(
                            if (assistant.id == DefaultAssistant.id) {
                                R.string.assistant_page_local_tools_knowledge_locked
                            } else {
                                R.string.assistant_page_local_tools_knowledge_desc
                            }
                        )
                    )
                },
                visible = showKnowledge,
            )
            // 只有开启后才展示绑定入口：工具关着时绑定没有意义，留着只会让用户困惑
            if (showKnowledge && knowledgeEnabled) {
                ToolSwitchRow(
                    icon = HugeIcons.Folder01,
                    title = stringResource(R.string.assistant_page_local_tools_knowledge_bind),
                    checked = true,
                    enabled = true,
                    onCheckedChange = {},
                    onClick = { showKnowledgeBindingSheet = true },
                    description = {
                        Text(
                            text = stringResource(
                                R.string.assistant_page_local_tools_knowledge_bound_count,
                                boundKnowledgeCount,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    trailing = {
                        Icon(
                            imageVector = HugeIcons.ArrowRight01,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                )
            }
            ToolSwitchRow(
                icon = HugeIcons.UserGroup,
                title = stringResource(R.string.assistant_page_local_tools_agent_team_title),
                checked = LocalToolOption.AgentTeam in assistant.localTools,
                enabled = !assistant.isBuiltIn,
                onCheckedChange = { toggleLocalTool(LocalToolOption.AgentTeam, it) },
                description = { Text(stringResource(R.string.assistant_page_local_tools_agent_team_desc)) },
                visible = LocalToolOption.AgentTeam in codeMatches,
            )
            ToolSwitchRow(
                icon = HugeIcons.Clock01,
                title = stringResource(R.string.assistant_page_local_tools_time_info_title),
                checked = LocalToolOption.TimeInfo in assistant.localTools,
                enabled = !assistant.isBuiltIn,
                onCheckedChange = { toggleLocalTool(LocalToolOption.TimeInfo, it) },
                description = { Text(stringResource(R.string.assistant_page_local_tools_time_info_desc)) },
                visible = LocalToolOption.TimeInfo in codeMatches,
            )
            val semanticSearchResolution = me.rerere.rikkahub.data.ai.tools.resolveSemanticSearchEmbedding(settings, assistant)
            ToolSwitchRow(
                icon = HugeIcons.GlobalSearch,
                title = stringResource(R.string.assistant_page_local_tools_semantic_search_title),
                checked = LocalToolOption.SemanticSearch in assistant.localTools,
                enabled = !assistant.isBuiltIn,
                onCheckedChange = { toggleLocalTool(LocalToolOption.SemanticSearch, it) },
                description = {
                    Column {
                        Text(stringResource(R.string.assistant_page_local_tools_semantic_search_desc))
                        if (!semanticSearchResolution.available) {
                            Text(
                                text = stringResource(R.string.assistant_page_local_tools_semantic_search_unavailable),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                },
                visible = LocalToolOption.SemanticSearch in codeMatches,
            )
            ToolSwitchRow(
                icon = HugeIcons.ClipboardPaste,
                title = stringResource(R.string.assistant_page_local_tools_clipboard_title),
                checked = LocalToolOption.Clipboard in assistant.localTools,
                enabled = !assistant.isBuiltIn,
                onCheckedChange = { toggleLocalTool(LocalToolOption.Clipboard, it) },
                description = { Text(stringResource(R.string.assistant_page_local_tools_clipboard_desc)) },
                visible = LocalToolOption.Clipboard in codeMatches,
            )
            ToolSwitchRow(
                icon = HugeIcons.VolumeHigh,
                title = stringResource(R.string.assistant_page_local_tools_tts_title),
                checked = LocalToolOption.Tts in assistant.localTools,
                enabled = !assistant.isBuiltIn,
                onCheckedChange = { toggleLocalTool(LocalToolOption.Tts, it) },
                description = { Text(stringResource(R.string.assistant_page_local_tools_tts_desc)) },
                visible = LocalToolOption.Tts in codeMatches,
            )
            ToolSwitchRow(
                icon = HugeIcons.MessageQuestion,
                title = stringResource(R.string.assistant_page_local_tools_ask_user_title),
                checked = LocalToolOption.AskUser in assistant.localTools,
                enabled = !assistant.isBuiltIn,
                onCheckedChange = { toggleLocalTool(LocalToolOption.AskUser, it) },
                description = { Text(stringResource(R.string.assistant_page_local_tools_ask_user_desc)) },
                visible = LocalToolOption.AskUser in codeMatches,
            )
            ToolSwitchRow(
                icon = HugeIcons.SmartPhone01,
                title = stringResource(R.string.assistant_page_local_tools_screen_time_title),
                checked = LocalToolOption.ScreenTime in assistant.localTools,
                enabled = !assistant.isBuiltIn,
                onCheckedChange = { toggleLocalTool(LocalToolOption.ScreenTime, it) },
                description = { Text(stringResource(R.string.assistant_page_local_tools_screen_time_desc)) },
                visible = LocalToolOption.ScreenTime in codeMatches,
            )
            ToolSwitchRow(
                icon = HugeIcons.Calendar03,
                title = stringResource(R.string.assistant_page_local_tools_calendar_title),
                checked = LocalToolOption.Calendar in assistant.localTools,
                enabled = !assistant.isBuiltIn,
                onCheckedChange = { toggleLocalTool(LocalToolOption.Calendar, it) },
                description = { Text(stringResource(R.string.assistant_page_local_tools_calendar_desc)) },
                visible = LocalToolOption.Calendar in codeMatches,
            )
            ToolSwitchRow(
                icon = HugeIcons.ChartLineData01,
                title = stringResource(R.string.assistant_page_local_tools_chart_display_title),
                checked = LocalToolOption.ChartDisplay in assistant.localTools,
                enabled = !assistant.isBuiltIn,
                onCheckedChange = { toggleLocalTool(LocalToolOption.ChartDisplay, it) },
                description = { Text(stringResource(R.string.assistant_page_local_tools_chart_display_desc)) },
                visible = LocalToolOption.ChartDisplay in codeMatches,
            )
            ToolSwitchRow(
                icon = HugeIcons.Tap01,
                title = stringResource(R.string.assistant_page_local_tools_phone_use_title),
                checked = LocalToolOption.PhoneUse in assistant.localTools,
                enabled = !assistant.isBuiltIn && PhoneUseManager.isSupported,
                onCheckedChange = { toggleLocalTool(LocalToolOption.PhoneUse, it) },
                visible = LocalToolOption.PhoneUse in codeMatches,
                description = {
                    Text(stringResource(R.string.assistant_page_local_tools_phone_use_desc))
                    if (!PhoneUseManager.isSupported) {
                        Column {
                            Text(
                                text = stringResource(R.string.assistant_page_local_tools_phone_use_unsupported),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (LocalToolOption.PhoneUse in assistant.localTools && !assistant.isBuiltIn) {
                                TextButton(onClick = { setLocalTool(LocalToolOption.PhoneUse, false) }) {
                                    Text(stringResource(R.string.assistant_tools_remove_unsupported))
                                }
                            }
                        }
                    } else if (LocalToolOption.PhoneUse in assistant.localTools && !phoneUseServiceOn) {
                        Text(
                            text = stringResource(
                                if (phoneUseServiceStopped) {
                                    R.string.assistant_page_local_tools_phone_use_service_stopped
                                } else {
                                    R.string.assistant_page_local_tools_phone_use_service_off
                                }
                            ),
                            modifier = Modifier.clickable {
                                context.openAccessibilitySettings()
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                },
            )
        }

        if (showSystem) ToolCatalogSection(
            icon = HugeIcons.AiMagic,
            title = stringResource(R.string.system_tool_group),
            summary = stringResource(R.string.system_tool_group_desc),
        ) {
            systemTools.forEachIndexed { index, (option, title, description) ->
                ToolSwitchRow(
                    icon = HugeIcons.AiMagic,
                    title = stringResource(title),
                    checked = option in assistant.effectiveLocalTools,
                    enabled = !(assistant.id == me.rerere.rikkahub.data.model.DefaultAssistant.id && option in FIXED_SYSTEM_TOOLS),
                    onCheckedChange = { toggleLocalTool(option, it) },
                    dividerBefore = index != 0,
                    description = { Text(stringResource(description)) },
                )
            }
        }

        if (showCraft) ToolCatalogSection(
            icon = HugeIcons.FileEdit,
            title = stringResource(R.string.craft_section_title),
            summary = stringResource(
                R.string.craft_section_summary,
                installedCraft,
                craftComponentCount,
                stringResource(
                    if (pythonReady) R.string.craft_python_ready_short else R.string.craft_python_missing_short
                ),
            ),
        ) {
            CraftToolRows(
                assistant = assistant,
                apps = craftApps,
                craftState = craftState,
                abi = craftAbi,
                installProgress = craftProgress,
                pythonState = pythonState,
                onPythonInstall = { installPython() },
                onPythonUninstall = {
                    scope.launch { pythonManager.uninstall() }
                },
                onToggle = { option, enabled -> setLocalTool(option, enabled) },
                visibleAppIds = craftMatches.mapTo(hashSetOf()) { it.id },
                onInstall = { installCraft(it) },
                onInstallAll = { installAllCraft() },
                onOpenApp = { craftAppSheetId = it },
            )
        }

        if (showRp) ToolCatalogSection(
            icon = HugeIcons.Dice,
            title = stringResource(R.string.assistant_page_tool_group_rp),
            summary = stringResource(R.string.assistant_page_tool_group_rp_summary, rpEnabled, rpOptions.size),
        ) {
            val rpEnhancedSpec = LocalToolCatalog.spec(LocalToolOption.RpEnhanced)
            val rpGrepSpec = LocalToolCatalog.spec(LocalToolOption.RpGrep)
            val rpRandomSpec = LocalToolCatalog.spec(LocalToolOption.RpRandom)
            val rpEnhancedOn = LocalToolOption.RpEnhanced in assistant.localTools
            val rpDedup = assistant.rpDedup.normalized()
            val rpDedupEmbedding = resolveRpDedupEmbedding(settings)
            val showRpDedupRow = rpDedupMatch || searchFilter.isBlank()
            val rpModeActive = assistant.memoryMode == AssistantMemoryMode.RP
            var rpDedupSettingsExpanded by rememberSaveable(assistant.id) { mutableStateOf(false) }
            val onDedupEnabledChange: (Boolean) -> Unit = { checked ->
                onUpdate(
                    assistant.copy(
                        rpDedup = assistant.rpDedup.copy(enabled = checked).normalized(),
                    )
                )
            }
            val rpDedupModeLabels = mapOf(
                RpDedupMode.SMART to stringResource(R.string.assistant_page_tool_rp_dedup_mode_smart),
                RpDedupMode.LIGHT to stringResource(R.string.assistant_page_tool_rp_dedup_mode_light),
                RpDedupMode.FULL to stringResource(R.string.assistant_page_tool_rp_dedup_mode_full),
            )
            val rpDedupModeDescriptions = mapOf(
                RpDedupMode.SMART to stringResource(R.string.assistant_page_tool_rp_dedup_mode_smart_desc),
                RpDedupMode.LIGHT to stringResource(R.string.assistant_page_tool_rp_dedup_mode_light_desc),
                RpDedupMode.FULL to stringResource(R.string.assistant_page_tool_rp_dedup_mode_full_desc),
            )
            ToolSwitchRow(
                icon = HugeIcons.AiMagic,
                title = rpEnhancedSpec?.titleText() ?: stringResource(R.string.assistant_page_tool_rp_enhanced_title),
                checked = LocalToolOption.RpEnhanced in assistant.localTools,
                enabled = !assistant.isBuiltIn,
                onCheckedChange = { setLocalTool(LocalToolOption.RpEnhanced, it) },
                dividerBefore = false,
                description = {
                    Text(rpEnhancedSpec?.descriptionText() ?: stringResource(R.string.assistant_page_tool_rp_enhanced_desc))
                },
                visible = LocalToolOption.RpEnhanced in rpMatches || rpDedupMatch,
            )
            Column(modifier = Modifier.padding(start = 14.dp)) {
                ToolSwitchRow(
                    icon = HugeIcons.Sparkles,
                    title = rpDedupTitle,
                    checked = rpDedup.enabled,
                    enabled = !assistant.isBuiltIn && rpEnhancedOn,
                    onCheckedChange = onDedupEnabledChange,
                    dividerBefore = true,
                    visible = showRpDedupRow,
                    trailing = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            if (rpEnhancedOn) {
                                IconButton(
                                    onClick = { rpDedupSettingsExpanded = !rpDedupSettingsExpanded },
                                ) {
                                    Icon(
                                        imageVector = HugeIcons.ArrowDown01,
                                        contentDescription = stringResource(
                                            if (rpDedupSettingsExpanded) {
                                                R.string.assistant_page_tool_rp_dedup_settings_collapse
                                            } else {
                                                R.string.assistant_page_tool_rp_dedup_settings_expand
                                            }
                                        ),
                                        modifier = Modifier
                                            .size(20.dp)
                                            .rotate(if (rpDedupSettingsExpanded) 180f else 0f),
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                            Switch(
                                checked = rpDedup.enabled,
                                enabled = !assistant.isBuiltIn && rpEnhancedOn,
                                onCheckedChange = onDedupEnabledChange,
                            )
                        }
                    },
                    description = {
                        val descriptionText = when {
                            !rpEnhancedOn -> stringResource(R.string.assistant_page_tool_rp_dedup_requires_parent)
                            !rpModeActive -> stringResource(R.string.assistant_page_tool_rp_dedup_requires_rp_mode)
                            !rpDedup.enabled -> rpDedupDescription
                            !settings.rpMemory.enabled ->
                                stringResource(R.string.assistant_page_tool_rp_dedup_embedding_memory_off)

                            !rpDedupEmbedding.available ->
                                stringResource(R.string.assistant_page_tool_rp_dedup_embedding_model_missing)

                            rpDedupEmbedding.autoSelected -> stringResource(
                                R.string.assistant_page_tool_rp_dedup_embedding_auto,
                                rpDedupEmbedding.modelName.orEmpty(),
                            )

                            else -> stringResource(
                                R.string.assistant_page_tool_rp_dedup_embedding_ready,
                                rpDedupEmbedding.modelName.orEmpty(),
                            )
                        }
                        Text(
                            text = descriptionText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                )
                AnimatedVisibility(
                    visible = rpEnhancedOn && rpDedupSettingsExpanded && showRpDedupRow,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        ToolFormRow(
                            icon = HugeIcons.Sparkles,
                            title = stringResource(R.string.assistant_page_tool_rp_dedup_mode_title),
                            description = {
                                Text(
                                    text = rpDedupModeDescriptions.getValue(rpDedup.mode),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            },
                        ) {
                            val modes = RpDedupMode.entries
                            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                                modes.forEachIndexed { index, mode ->
                                    SegmentedButton(
                                        selected = rpDedup.mode == mode,
                                        enabled = !assistant.isBuiltIn,
                                        onClick = {
                                            onUpdate(
                                                assistant.copy(
                                                    rpDedup = rpDedup.copy(mode = mode).normalized(),
                                                )
                                            )
                                        },
                                        shape = SegmentedButtonDefaults.itemShape(index, modes.size),
                                    ) {
                                        Text(rpDedupModeLabels.getValue(mode))
                                    }
                                }
                            }
                        }
                        ToolFormRow(
                            icon = HugeIcons.Sparkles,
                            title = stringResource(R.string.assistant_page_tool_rp_dedup_threshold_title),
                            description = {
                                Text(
                                    text = stringResource(
                                        R.string.assistant_page_tool_rp_dedup_threshold_value,
                                        rpDedup.threshold,
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            },
                        ) {
                            Slider(
                                value = rpDedup.threshold,
                                enabled = !assistant.isBuiltIn,
                                onValueChange = { value ->
                                    val snapped = (value * 100f).roundToInt() / 100f
                                    onUpdate(
                                        assistant.copy(
                                            rpDedup = rpDedup.copy(threshold = snapped).normalized(),
                                        )
                                    )
                                },
                                valueRange = 0.35f..0.95f,
                                steps = 11,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        ToolFormRow(
                            icon = HugeIcons.Sparkles,
                            title = stringResource(R.string.assistant_page_tool_rp_dedup_retries_title),
                            description = {
                                Text(
                                    text = stringResource(
                                        R.string.assistant_page_tool_rp_dedup_retries_value,
                                        rpDedup.maxRetries,
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            },
                        ) {
                            val retries = listOf(0, 1, 2)
                            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                                retries.forEachIndexed { index, value ->
                                    SegmentedButton(
                                        selected = rpDedup.maxRetries == value,
                                        enabled = !assistant.isBuiltIn,
                                        onClick = {
                                            onUpdate(
                                                assistant.copy(
                                                    rpDedup = rpDedup.copy(maxRetries = value).normalized(),
                                                )
                                            )
                                        },
                                        shape = SegmentedButtonDefaults.itemShape(index, retries.size),
                                    ) {
                                        Text(value.toString())
                                    }
                                }
                            }
                        }
                        ToolFormRow(
                            icon = HugeIcons.Sparkles,
                            title = stringResource(R.string.assistant_page_tool_rp_dedup_history_title),
                            description = {
                                Text(
                                    text = stringResource(
                                        R.string.assistant_page_tool_rp_dedup_history_value,
                                        rpDedup.historyWindow,
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            },
                        ) {
                            Slider(
                                value = rpDedup.historyWindow.toFloat(),
                                enabled = !assistant.isBuiltIn,
                                onValueChange = { value ->
                                    onUpdate(
                                        assistant.copy(
                                            rpDedup = rpDedup.copy(
                                                historyWindow = value.roundToInt().coerceIn(1, 8),
                                            ).normalized(),
                                        )
                                    )
                                },
                                valueRange = 1f..8f,
                                steps = 6,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        ToolFormRow(
                            icon = HugeIcons.Sparkles,
                            title = stringResource(R.string.assistant_page_tool_rp_dedup_embedding_limit_title),
                            description = {
                                Text(
                                    text = stringResource(
                                        R.string.assistant_page_tool_rp_dedup_embedding_limit_value,
                                        rpDedup.embeddingCallLimit,
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            },
                        ) {
                            Slider(
                                value = rpDedup.embeddingCallLimit.toFloat(),
                                enabled = !assistant.isBuiltIn,
                                onValueChange = { value ->
                                    onUpdate(
                                        assistant.copy(
                                            rpDedup = rpDedup.copy(
                                                embeddingCallLimit = value.roundToInt().coerceIn(0, 4),
                                            ).normalized(),
                                        )
                                    )
                                },
                                valueRange = 0f..4f,
                                steps = 3,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        ToolSwitchRow(
                            icon = HugeIcons.Sparkles,
                            title = stringResource(R.string.assistant_page_tool_rp_dedup_stream_title),
                            checked = rpDedup.streamBuffering,
                            enabled = !assistant.isBuiltIn,
                            onCheckedChange = { checked ->
                                onUpdate(
                                    assistant.copy(
                                        rpDedup = rpDedup.copy(streamBuffering = checked).normalized(),
                                    )
                                )
                            },
                            dividerBefore = true,
                            description = {
                                Text(
                                    text = stringResource(R.string.assistant_page_tool_rp_dedup_stream_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            },
                        )
                        if (!rpDedup.streamBuffering) {
                            Text(
                                text = stringResource(R.string.assistant_page_tool_rp_dedup_stream_off_hint),
                                modifier = Modifier.padding(start = 50.dp, bottom = 10.dp, end = 8.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            val grepEnabled = LocalToolOption.RpGrep in assistant.localTools
            ToolSwitchRow(
                icon = HugeIcons.Search01,
                title = rpGrepSpec?.titleText() ?: stringResource(R.string.assistant_page_tool_rp_grep_title),
                checked = grepEnabled,
                enabled = !assistant.isBuiltIn,
                onCheckedChange = { setLocalTool(LocalToolOption.RpGrep, it) },
                dividerBefore = false,
                description = {
                    Text(rpGrepSpec?.descriptionText() ?: stringResource(R.string.assistant_page_tool_rp_grep_desc))
                },
                visible = LocalToolOption.RpGrep in rpMatches,
            )
            AnimatedVisibility(
                visible = grepEnabled,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                ToolFormRow(
                    icon = HugeIcons.Search01,
                    title = stringResource(R.string.assistant_page_tool_rp_grep_count),
                    description = {
                        Text(
                            text = stringResource(
                                R.string.assistant_page_tool_rp_grep_count_value,
                                assistant.rpGrepResultCount.coerceIn(5, 10),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                ) {
                    Slider(
                        value = assistant.rpGrepResultCount.coerceIn(5, 10).toFloat(),
                        enabled = !assistant.isBuiltIn,
                        onValueChange = {
                            onUpdate(assistant.copy(rpGrepResultCount = it.roundToInt().coerceIn(5, 10)))
                        },
                        valueRange = 5f..10f,
                        steps = 4,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            ToolSwitchRow(
                icon = HugeIcons.Dice,
                title = rpRandomSpec?.titleText() ?: stringResource(R.string.assistant_page_tool_rp_random_title),
                checked = LocalToolOption.RpRandom in assistant.localTools,
                enabled = !assistant.isBuiltIn,
                onCheckedChange = { setLocalTool(LocalToolOption.RpRandom, it) },
                description = {
                    Text(rpRandomSpec?.descriptionText() ?: stringResource(R.string.assistant_page_tool_rp_random_desc))
                },
                visible = LocalToolOption.RpRandom in rpMatches,
            )
        }

        if (showPresets || showLorebooks || showQuickMessages || showSkills) ToolCatalogSection(
            icon = HugeIcons.Puzzle,
            title = stringResource(R.string.assistant_page_tool_group_extensions),
            summary = stringResource(
                R.string.assistant_page_tool_group_extensions_summary,
                visiblePresetCount,
                assistant.lorebookIds.size,
                assistant.enabledSkills.size,
            ),
        ) {
            ExtensionSubGroup(
                icon = HugeIcons.Sparkles,
                title = stringResource(R.string.assistant_detail_presets),
                count = visiblePresetCount,
                dividerBefore = false,
                visible = showPresets,
            ) {
                val visiblePresets = LuzzyPresetRules.visible(settings.modeInjections)
                    .filter { preset -> matches(preset.name, null) }
                if (visiblePresets.isEmpty()) {
                    Text(
                        text = stringResource(R.string.assistant_extensions_page_empty_mode_injections),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    visiblePresets.forEach { preset ->
                        ToolCheckRow(
                            title = preset.name,
                            checked = preset.id in assistant.modeInjectionIds,
                            enabled = !assistant.isBuiltIn,
                            icon = HugeIcons.Sparkles,
                            visible = matches(preset.name, null),
                            onCheckedChange = { checked ->
                                onUpdate(
                                    assistant.copy(
                                        modeInjectionIds = if (checked) {
                                            assistant.modeInjectionIds + preset.id
                                        } else {
                                            assistant.modeInjectionIds - preset.id
                                        }
                                    )
                                )
                            },
                        )
                    }
                }
            }
            ExtensionSubGroup(
                icon = HugeIcons.FileEdit,
                title = stringResource(R.string.assistant_detail_lorebooks),
                count = assistant.lorebookIds.size,
                visible = showLorebooks,
            ) {
                if (settings.lorebooks.isEmpty()) {
                    Text(
                        text = stringResource(R.string.assistant_extensions_page_empty_lorebooks),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    settings.lorebooks.forEach { book ->
                        ToolCheckRow(
                            title = book.name,
                            checked = book.id in assistant.lorebookIds,
                            enabled = !assistant.isBuiltIn,
                            icon = HugeIcons.FileEdit,
                            description = book.description.takeIf { it.isNotBlank() },
                            visible = matches(book.name, book.description),
                            onCheckedChange = { checked ->
                                onUpdate(
                                    assistant.copy(
                                        lorebookIds = if (checked) {
                                            assistant.lorebookIds + book.id
                                        } else {
                                            assistant.lorebookIds - book.id
                                        }
                                    )
                                )
                                if (checked && !book.enabled) {
                                    scope.launch {
                                        settingsStore.update { latest ->
                                            latest.copy(
                                                lorebooks = latest.lorebooks.map {
                                                    if (it.id == book.id) it.copy(enabled = true) else it
                                                }
                                            )
                                        }
                                    }
                                }
                            },
                        )
                    }
                }
            }
            ExtensionSubGroup(
                icon = HugeIcons.MessageQuestion,
                title = stringResource(R.string.assistant_page_quick_messages),
                count = assistant.quickMessageIds.size,
                visible = showQuickMessages,
            ) {
                if (settings.quickMessages.isEmpty()) {
                    Text(
                        text = stringResource(R.string.assistant_extensions_page_empty_quick_messages),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    settings.quickMessages.forEach { message ->
                        ToolCheckRow(
                            title = message.title.ifBlank { message.content.take(40) },
                            checked = message.id in assistant.quickMessageIds,
                            enabled = true,
                            icon = HugeIcons.MessageQuestion,
                            visible = matches(message.title.ifBlank { message.content }, message.content),
                            onCheckedChange = { checked ->
                                onUpdate(
                                    assistant.copy(
                                        quickMessageIds = if (checked) {
                                            assistant.quickMessageIds + message.id
                                        } else {
                                            assistant.quickMessageIds - message.id
                                        }
                                    )
                                )
                            },
                        )
                    }
                }
            }
            ExtensionSubGroup(
                icon = HugeIcons.Puzzle,
                title = stringResource(R.string.extensions_page_agent_skills),
                count = assistant.enabledSkills.size,
                visible = showSkills,
            ) {
                if (skills.isEmpty()) {
                    Text(
                        text = stringResource(R.string.assistant_extensions_page_empty_skills),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    skills.forEach { skill ->
                        ToolCheckRow(
                            title = skill.name,
                            checked = skill.name in assistant.enabledSkills,
                            enabled = true,
                            icon = HugeIcons.Puzzle,
                            description = skill.description.takeIf { it.isNotBlank() },
                            visible = matches(skill.name, skill.description),
                            onCheckedChange = { checked ->
                                onUpdate(
                                    assistant.copy(
                                        enabledSkills = if (checked) {
                                            assistant.enabledSkills + skill.name
                                        } else {
                                            assistant.enabledSkills - skill.name
                                        }
                                    )
                                )
                            },
                        )
                    }
                }
            }
        }

        craftAppSheetId?.let { appId ->
            CraftAppSheet(
                assistant = assistant,
                appId = appId,
                apps = craftApps,
                craftState = craftState,
                abi = craftAbi,
                installProgress = craftProgress,
                onInstall = { installCraft(it) },
                onUninstall = { uninstallCraft(it) },
                onDismiss = { craftAppSheetId = null },
            )
        }

        if (showKnowledgeBindingSheet) {
            KnowledgeBaseBindingSheet(
                assistantId = assistant.id.toString(),
                onDismiss = { showKnowledgeBindingSheet = false },
            )
        }
    }
}

@Composable
private fun LocalToolSpec.titleText(): String =
    titleRes?.let { stringResource(it) } ?: option::class.simpleName.orEmpty()

@Composable
private fun LocalToolSpec.descriptionText(): String =
    descriptionRes?.let { stringResource(it) }.orEmpty()

@Composable
private fun BilibiliLoginRow(
    loginState: BilibiliLoginState?,
    checking: Boolean,
    onLogin: () -> Unit,
    onLogout: () -> Unit,
) {
    ToolRowDivider()
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        CardGroupIcon(
            icon = HugeIcons.Video01,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = when {
                    checking -> stringResource(R.string.assistant_page_local_tools_bilibili_checking)
                    loginState?.loggedIn == true ->
                        stringResource(
                            R.string.assistant_page_local_tools_bilibili_logged_in,
                            loginState.userName.orEmpty(),
                        )
                    loginState?.error != null ->
                        stringResource(R.string.assistant_page_local_tools_bilibili_check_failed)
                    else -> stringResource(R.string.assistant_page_local_tools_bilibili_logged_out)
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        TextButton(
            enabled = !checking,
            onClick = if (loginState?.loggedIn == true) onLogout else onLogin,
        ) {
            Text(
                stringResource(
                    if (loginState?.loggedIn == true) {
                        R.string.assistant_page_local_tools_bilibili_logout
                    } else {
                        R.string.assistant_page_local_tools_bilibili_login
                    },
                ),
            )
        }
    }
}

@Composable
private fun ExtensionSubGroup(
    icon: ImageVector,
    title: String,
    count: Int,
    dividerBefore: Boolean = true,
    visible: Boolean = true,
    content: @Composable () -> Unit,
) {
    if (!visible) return
    Column(modifier = Modifier.fillMaxWidth()) {
        if (dividerBefore) ToolRowDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            CardGroupIcon(
                icon = icon,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            if (count > 0) {
                ToolStatusChip(
                    text = count.toString(),
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
        Column(modifier = Modifier.padding(start = 54.dp, bottom = 4.dp)) {
            content()
        }
    }
}
