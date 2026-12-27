package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.clip
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import me.rerere.rikkahub.ui.components.ui.readingGlass
import me.rerere.rikkahub.ui.components.ui.ReadingHeader
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.roundToInt
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.ai.compaction.CompactionThresholdInput
import me.rerere.rikkahub.data.datastore.BackgroundEffectType
import me.rerere.rikkahub.data.datastore.ChatSendMode
import me.rerere.rikkahub.data.datastore.DisplaySetting
import me.rerere.rikkahub.data.model.LuzzyRpPresets
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupValue
import me.rerere.rikkahub.ui.components.ui.ConnectedChoiceButtons
import me.rerere.rikkahub.ui.components.ui.ConnectedChoiceLabel
import me.rerere.rikkahub.ui.components.ui.switchItem
import me.rerere.rikkahub.utils.plus
import me.rerere.rikkahub.ui.pages.chat.UserSettingsDialog
import org.koin.androidx.compose.koinViewModel

@Composable
fun SettingPreferencesGeneralPage(vm: SettingVM = koinViewModel()) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    var displaySetting by remember(settings) { mutableStateOf(settings.displaySetting) }
    var ttsPlaybackSpeed by remember(settings.defaultTTSPlaybackSpeed) {
        mutableFloatStateOf(settings.defaultTTSPlaybackSpeed)
    }
    var showUserSettings by remember { mutableStateOf(false) }

    fun updateDisplaySetting(setting: DisplaySetting) {
        displaySetting = setting
        vm.updateSettings { it.copy(displaySetting = setting) }
    }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        topBar = {
            ReadingHeader(
                title = {
                    Text(stringResource(R.string.setting_page_preferences_general))
                },
                navigationIcon = {
                    BackButton()
                },
                scrollBehavior = scrollBehavior,
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface
    ) { contentPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding + PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                CardGroup {
                    switchItem(
                        checked = displaySetting.sendOnEnter,
                        onCheckedChange = { updateDisplaySetting(displaySetting.copy(sendOnEnter = it)) },
                        supportingContent = { Text(stringResource(R.string.setting_display_page_send_on_enter_desc)) },
                        headlineContent = { Text(stringResource(R.string.setting_display_page_send_on_enter_title)) },
                    )
                }
            }

            item {
                CardGroup {
                    formItem(
                        headlineContent = { Text(stringResource(R.string.setting_display_page_chat_send_mode_title)) },
                        supportingContent = { Text(stringResource(R.string.setting_display_page_chat_send_mode_desc)) },
                    ) {
                        ConnectedChoiceButtons(
                            options = ChatSendMode.entries,
                            selected = settings.chatSendMode,
                            onSelect = { mode ->
                                vm.updateSettings { it.copy(chatSendMode = mode) }
                            },
                        ) { mode, selected ->
                            ConnectedChoiceLabel(
                                text = when (mode) {
                                    ChatSendMode.QUEUE ->
                                        stringResource(R.string.setting_display_page_chat_send_mode_queue)
                                    ChatSendMode.INTERJECT ->
                                        stringResource(R.string.setting_display_page_chat_send_mode_interject)
                                },
                                selected = selected,
                            )
                        }
                        Text(
                            text = stringResource(
                                when (settings.chatSendMode) {
                                    ChatSendMode.QUEUE ->
                                        R.string.setting_display_page_chat_send_mode_queue_desc
                                    ChatSendMode.INTERJECT ->
                                        R.string.setting_display_page_chat_send_mode_interject_desc
                                }
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            item {
                CardGroup {
                    switchItem(
                        checked = settings.enableAutoCompress,
                        onCheckedChange = {
                            vm.updateSettings { latest -> latest.copy(enableAutoCompress = it) }
                        },
                        supportingContent = { Text(stringResource(R.string.luzzyri_v250_compaction_auto_compress_desc)) },
                        headlineContent = { Text(stringResource(R.string.setting_display_page_auto_compress_title)) },
                    )
                    if (settings.enableAutoCompress) {
                        val thresholdTokens = settings.compactionThresholdTokens?.takeIf { it > 0 }
                        formItem(
                            headlineContent = { Text(stringResource(R.string.luzzyri_v250_compaction_threshold_title)) },
                            supportingContent = { Text(stringResource(R.string.luzzyri_v250_compaction_threshold_desc)) },
                            trailingContent = {
                                CardGroupValue(
                                    thresholdTokens
                                        ?.let { CompactionThresholdInput.formatTokens(it) }
                                        ?: stringResource(R.string.luzzyri_v250_compaction_threshold_follow_default)
                                )
                            },
                        ) {
                            CompactionThresholdEditor(
                                thresholdTokens = thresholdTokens,
                                onThresholdChange = { tokens ->
                                    vm.updateSettings { latest ->
                                        latest.copy(compactionThresholdTokens = tokens)
                                    }
                                },
                            )
                        }
                    }
                }
            }

            item {
                CardGroup {
                    switchItem(
                        checked = displaySetting.showMessageJumper,
                        onCheckedChange = { updateDisplaySetting(displaySetting.copy(showMessageJumper = it)) },
                        supportingContent = { Text(stringResource(R.string.setting_display_page_show_message_jumper_desc)) },
                        headlineContent = { Text(stringResource(R.string.setting_display_page_show_message_jumper_title)) },
                    )
                    if (displaySetting.showMessageJumper) {
                        switchItem(
                            checked = displaySetting.messageJumperOnLeft,
                            onCheckedChange = { updateDisplaySetting(displaySetting.copy(messageJumperOnLeft = it)) },
                            supportingContent = { Text(stringResource(R.string.setting_display_page_message_jumper_position_desc)) },
                            headlineContent = { Text(stringResource(R.string.setting_display_page_message_jumper_position_title)) },
                        )
                    }
                    switchItem(
                        checked = displaySetting.enableAutoScroll,
                        onCheckedChange = { updateDisplaySetting(displaySetting.copy(enableAutoScroll = it)) },
                        supportingContent = { Text(stringResource(R.string.setting_display_page_enable_auto_scroll_desc)) },
                        headlineContent = { Text(stringResource(R.string.setting_display_page_enable_auto_scroll_title)) },
                    )
                    switchItem(
                        checked = displaySetting.swipeToConversationMap,
                        onCheckedChange = { updateDisplaySetting(displaySetting.copy(swipeToConversationMap = it)) },
                        supportingContent = { Text(stringResource(R.string.studio_map_swipe_desc)) },
                        headlineContent = { Text(stringResource(R.string.studio_map_swipe)) },
                    )
                }
            }

            item {
                EffectPreview(displaySetting)
                androidx.compose.foundation.layout.Spacer(Modifier.height(12.dp))
                CardGroup {
                    switchItem(
                        checked = displaySetting.enableBlurEffect,
                        onCheckedChange = { updateDisplaySetting(displaySetting.copy(enableBlurEffect = it)) },
                        supportingContent = { Text(stringResource(R.string.setting_display_page_background_effect_desc)) },
                        headlineContent = { Text(stringResource(R.string.setting_display_page_background_effect_title)) },
                    )
                    if (displaySetting.enableBlurEffect) {
                        formItem(
                            headlineContent = { Text(stringResource(R.string.setting_display_page_background_effect_type)) },
                        ) {
                            ConnectedChoiceButtons(
                                options = BackgroundEffectType.entries,
                                selected = displaySetting.backgroundEffectType,
                                onSelect = { updateDisplaySetting(displaySetting.copy(backgroundEffectType = it)) },
                            ) { type, selected ->
                                ConnectedChoiceLabel(
                                    text = when (type) {
                                        BackgroundEffectType.BLUR -> stringResource(R.string.setting_display_page_background_effect_blur)
                                        BackgroundEffectType.GLASS -> stringResource(R.string.setting_display_page_background_effect_glass)
                                    },
                                    selected = selected,
                                )
                            }
                        }
                    }
                    switchItem(
                        checked = displaySetting.keepScreenOnDuringAgentTask,
                        onCheckedChange = {
                            updateDisplaySetting(displaySetting.copy(keepScreenOnDuringAgentTask = it))
                        },
                        supportingContent = { Text(stringResource(R.string.setting_display_page_keep_screen_on_agent_desc)) },
                        headlineContent = { Text(stringResource(R.string.setting_display_page_keep_screen_on_agent_title)) },
                    )
                    switchItem(
                        checked = displaySetting.enableMessageGenerationHapticEffect,
                        onCheckedChange = {
                            updateDisplaySetting(displaySetting.copy(enableMessageGenerationHapticEffect = it))
                        },
                        supportingContent = { Text(stringResource(R.string.setting_display_page_enable_message_generation_haptic_effect_desc)) },
                        headlineContent = { Text(stringResource(R.string.setting_display_page_enable_message_generation_haptic_effect_title)) },
                    )
                }
            }

            item {
                CardGroup {
                    switchItem(
                        checked = displaySetting.skipCropImage,
                        onCheckedChange = { updateDisplaySetting(displaySetting.copy(skipCropImage = it)) },
                        supportingContent = { Text(stringResource(R.string.setting_display_page_skip_crop_image_desc)) },
                        headlineContent = { Text(stringResource(R.string.setting_display_page_skip_crop_image_title)) },
                    )
                }
            }

            item {
                CardGroup {
                    switchItem(
                        checked = displaySetting.enableVolumeKeyScroll,
                        onCheckedChange = { updateDisplaySetting(displaySetting.copy(enableVolumeKeyScroll = it)) },
                        supportingContent = { Text(stringResource(R.string.setting_display_page_volume_key_scroll_desc)) },
                        headlineContent = { Text(stringResource(R.string.setting_display_page_volume_key_scroll_title)) },
                    )
                    if (displaySetting.enableVolumeKeyScroll) {
                        formItem(
                            headlineContent = { Text(stringResource(R.string.setting_display_page_volume_key_scroll_ratio)) },
                            trailingContent = { CardGroupValue("${(displaySetting.volumeKeyScrollRatio * 100).toInt()}%") },
                        ) {
                            Slider(
                                value = displaySetting.volumeKeyScrollRatio,
                                onValueChange = {
                                    updateDisplaySetting(displaySetting.copy(volumeKeyScrollRatio = it))
                                },
                                valueRange = 0.25f..1.0f,
                                steps = 2,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }

            item {
                CardGroup(
                    title = { Text(stringResource(R.string.setting_page_tts_settings)) },
                ) {
                    formItem(
                        headlineContent = { Text(stringResource(R.string.setting_tts_page_default_playback_speed)) },
                        supportingContent = { Text(stringResource(R.string.setting_tts_page_default_playback_speed_description)) },
                        trailingContent = { CardGroupValue("x${"%.1f".format(ttsPlaybackSpeed)}") },
                    ) {
                        Slider(
                            value = ttsPlaybackSpeed,
                            onValueChange = {
                                ttsPlaybackSpeed = (it * 10).roundToInt() / 10f
                            },
                            onValueChangeFinished = {
                                vm.updateSettings {
                                    it.copy(defaultTTSPlaybackSpeed = ttsPlaybackSpeed)
                                }
                            },
                            valueRange = 0.5f..2.0f,
                            steps = 14,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    switchItem(
                        checked = displaySetting.ttsOnlyReadQuoted,
                        onCheckedChange = { updateDisplaySetting(displaySetting.copy(ttsOnlyReadQuoted = it)) },
                        supportingContent = { Text(stringResource(R.string.setting_display_page_tts_only_read_quoted_desc)) },
                        headlineContent = { Text(stringResource(R.string.setting_display_page_tts_only_read_quoted_title)) },
                    )
                    switchItem(
                        checked = displaySetting.ttsOnlyReadOutsideBrackets,
                        onCheckedChange = { updateDisplaySetting(displaySetting.copy(ttsOnlyReadOutsideBrackets = it)) },
                        supportingContent = { Text(stringResource(R.string.setting_display_page_tts_read_outside_brackets_desc)) },
                        headlineContent = { Text(stringResource(R.string.setting_display_page_tts_read_outside_brackets_title)) },
                    )
                    switchItem(
                        checked = displaySetting.autoPlayTTSAfterGeneration,
                        onCheckedChange = { updateDisplaySetting(displaySetting.copy(autoPlayTTSAfterGeneration = it)) },
                        supportingContent = { Text(stringResource(R.string.setting_display_page_auto_play_tts_desc)) },
                        headlineContent = { Text(stringResource(R.string.setting_display_page_auto_play_tts_title)) },
                    )
                    switchItem(
                        checked = displaySetting.voiceModeListenWhileReplying,
                        onCheckedChange = { updateDisplaySetting(displaySetting.copy(voiceModeListenWhileReplying = it)) },
                        supportingContent = { Text(stringResource(R.string.setting_display_page_voice_listen_while_replying_desc)) },
                        headlineContent = { Text(stringResource(R.string.setting_display_page_voice_listen_while_replying_title)) },
                    )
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

// 常见压缩阈值预设，其余走自定义输入
private val CompactionThresholdPresets = listOf(
    128_000,
    200_000,
    272_000,
    400_000,
    1_000_000,
)

@Composable
private fun CompactionThresholdEditor(
    thresholdTokens: Int?,
    onThresholdChange: (Int?) -> Unit,
) {
    val storedTokens = thresholdTokens?.takeIf { it > 0 }
    val storedIsPreset = storedTokens != null && storedTokens in CompactionThresholdPresets
    // 自定义模式在输入过程中保持不变，只有点选预设/跟随默认时才退出
    var customMode by remember { mutableStateOf<Boolean?>(null) }
    val customSelected = customMode ?: (storedTokens != null && !storedIsPreset)
    var customText by remember {
        mutableStateOf(if (storedTokens != null && !storedIsPreset) storedTokens.toString() else "")
    }
    // 页面首次组合时设置可能尚未加载完成；加载出非预设阈值时补显自定义输入
    LaunchedEffect(storedTokens) {
        if (customSelected && customText.isBlank() && storedTokens != null && !storedIsPreset) {
            customText = storedTokens.toString()
        }
    }
    val followDefaultSelected = !customSelected && storedTokens == null
    val selectedPreset = if (customSelected) null else storedTokens?.takeIf { it in CompactionThresholdPresets }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = followDefaultSelected,
                onClick = {
                    customMode = false
                    customText = ""
                    if (storedTokens != null) onThresholdChange(null)
                },
                label = { Text(stringResource(R.string.luzzyri_v250_compaction_threshold_follow_default)) },
            )
            CompactionThresholdPresets.forEach { preset ->
                FilterChip(
                    selected = selectedPreset == preset,
                    onClick = {
                        customMode = false
                        customText = ""
                        if (storedTokens != preset) onThresholdChange(preset)
                    },
                    label = { Text(CompactionThresholdInput.formatTokens(preset)) },
                )
            }
            FilterChip(
                selected = customSelected,
                onClick = {
                    if (!customSelected) {
                        customMode = true
                        customText = storedTokens
                            ?.let { CompactionThresholdInput.formatTokens(it) }
                            .orEmpty()
                    }
                },
                label = { Text(stringResource(R.string.luzzyri_v250_compaction_threshold_custom)) },
            )
        }
        AnimatedVisibility(visible = customSelected) {
            val parsedTokens = CompactionThresholdInput.parseInput(customText)
            val blank = customText.isBlank()
            val invalid = !blank && parsedTokens == null
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(
                    value = customText,
                    onValueChange = { raw ->
                        customText = CompactionThresholdInput.sanitizeInput(raw)
                        if (customText.isBlank()) {
                            onThresholdChange(null)
                        } else {
                            CompactionThresholdInput.parseInput(customText)?.let(onThresholdChange)
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    suffix = { Text("tokens") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                    singleLine = true,
                    isError = invalid,
                )
                Text(
                    text = stringResource(
                        when {
                            blank -> R.string.luzzyri_v250_compaction_threshold_custom_empty
                            invalid -> R.string.luzzyri_v250_compaction_threshold_custom_invalid
                            else -> R.string.luzzyri_v250_compaction_threshold_custom_hint
                        }
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (invalid) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
    }
}

@Composable
private fun EffectPreview(display: DisplaySetting) {
    val haze = rememberHazeState()
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.large
    val label = when {
        !display.enableBlurEffect -> stringResource(R.string.studio_effect_off)
        display.backgroundEffectType == BackgroundEffectType.GLASS -> stringResource(R.string.setting_display_page_background_effect_glass)
        else -> stringResource(R.string.setting_display_page_background_effect_blur)
    }
    Box(Modifier.fillMaxWidth().clip(shape), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize().hazeSource(haze)) {
            drawRect(colors.surfaceContainerHigh)
            drawCircle(colors.primary, size.height * 0.72f, Offset(size.width * 0.20f, size.height * 0.2f))
            drawCircle(colors.tertiary, size.height * 0.58f, Offset(size.width * 0.80f, size.height * 0.95f))
        }
        val lens = RoundedCornerShape(22.dp)
        Box(
            Modifier.padding(vertical = 24.dp, horizontal = 18.dp).clip(lens),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.matchParentSize().readingGlass(haze, display, colors.surfaceContainerLow, lens))
            Text(
                label, style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.background(colors.surfaceContainerLow.copy(alpha = 0.60f))
                    .padding(horizontal = 32.dp, vertical = 14.dp),
            )
        }
    }
}
