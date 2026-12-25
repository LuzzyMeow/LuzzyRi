package me.rerere.rikkahub.data.datastore

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.elementNames
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.ModelCacheWritePrice
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelPriceConfig
import me.rerere.ai.provider.ModelPriceTier
import me.rerere.ai.provider.Modality
import me.rerere.ai.provider.ProviderSetting
import me.rerere.asr.ASRProviderSetting
import me.rerere.mediagen.provider.MediaGenerationProviderSetting
import me.rerere.rikkahub.data.ai.mcp.McpServerConfig
import me.rerere.rikkahub.data.ai.tools.local.LocalToolOption
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantArchive
import me.rerere.rikkahub.data.model.AssistantRevision
import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.model.PromptInjection
import me.rerere.rikkahub.data.model.QuickMessage
import me.rerere.rikkahub.data.model.RpMemoryMode
import me.rerere.rikkahub.data.model.RpMemorySettings
import me.rerere.rikkahub.data.model.Tag
import me.rerere.rikkahub.data.model.UiScript
import me.rerere.rikkahub.data.model.UiScriptRegexRule
import me.rerere.rikkahub.data.model.UiScriptRegexType
import me.rerere.rikkahub.data.model.UiScriptSettings
import me.rerere.rikkahub.data.model.UiScriptVariableMode
import me.rerere.rikkahub.data.model.withSkillBinding
import me.rerere.rikkahub.data.model.withSkillEnabled
import me.rerere.rikkahub.data.sync.s3.S3Config
import me.rerere.rikkahub.ui.theme.CustomTheme
import me.rerere.rikkahub.ui.theme.PresetThemes
import me.rerere.rikkahub.ui.theme.ThemeRevision
import me.rerere.search.SearchCommonOptions
import me.rerere.search.SearchServiceOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class SettingsFieldsTest {
    @Test
    fun legacyGeminiToggleDoesNotEnableChatReplyProtectionAfterUpgrade() {
        val preferences = mutablePreferencesOf(
            booleanPreferencesKey("gemini_anti_truncation_enabled") to true,
        )

        assertFalse(preferences.toSettings().chatAntiTruncationEnabled)
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Test
    fun `every settings property has exactly one field`() {
        val properties = Settings.serializer().descriptor.elementNames.sorted()

        assertEquals(properties, SETTINGS_FIELDS.map { it.property.name }.sorted())
    }

    @Test
    fun `settings survive a round trip through preferences`() {
        // 样本里和默认值相同的字段测不出读写是否对得上
        val defaults = emptyPreferences().toSettings()
        assertEquals(
            emptyList<String>(),
            SETTINGS_FIELDS.filterNot { it.changed(defaults, SAMPLE) }.map { it.property.name },
        )

        val preferences = mutablePreferencesOf().apply { putSettings(SAMPLE) }

        assertEquals(SAMPLE, preferences.toSettings())
    }

    // 这里的 key 名和取值就是用户盘上的格式，改动它们等于丢掉已有的设置
    @Test
    fun `stored format stays compatible with existing data`() {
        val stored = mutablePreferencesOf().apply { putSettings(SAMPLE) }.asMap().mapKeys { it.key.name }

        assertEquals(STORED_KEYS, stored.keys)
        assertEquals(true, stored["dynamic_color"])
        assertEquals(1.5f, stored["default_tts_playback_speed"])
        assertEquals(0.9f, stored["auto_compress_threshold"])
        assertEquals("200000", stored["compaction_threshold_tokens"])
        assertEquals("title", stored["title_prompt"])
        assertEquals("00000000-0000-0000-0000-000000000001", stored["chat_model"])
        assertEquals("LOW", stored["fast_model_reasoning_level"])
        assertEquals("""[{"id":"00000000-0000-0000-0000-000000000007","name":"tag"}]""", stored["assistant_tags"])
        assertEquals("""{"resultSize":3}""", stored["search_common"])
    }

    @Test
    fun `missing keys read as first launch values`() {
        val settings = emptyPreferences().toSettings()

        assertEquals(DEFAULT_AUTO_MODEL_ID, settings.chatModelId)
        assertEquals(null, settings.fastModelId)
        assertEquals(null, settings.translateModeId)
        assertEquals(null, settings.ocrModelId)
        assertEquals(DEFAULT_MODE_INJECTIONS, settings.modeInjections)
        assertEquals(DEFAULT_ASSISTANT_ID, settings.assistantId)
        assertEquals(DEFAULT_SYSTEM_TTS_ID, settings.selectedTTSProviderId)
        assertEquals(null, settings.selectedASRProviderId)
        assertEquals(null, settings.memoryModelId)
        assertEquals(true, settings.rpMemory.enabled)
        assertEquals(RpMemoryMode.ENHANCED, settings.rpMemory.mode)
        assertEquals(20, settings.rpMemory.summaryKeepFloors)
        assertEquals(5, settings.rpMemory.classicConcurrency)
        assertEquals(false, settings.dynamicColor)
        assertEquals(PresetThemes[0].id, settings.themeId)
        assertNull(settings.compactionThresholdTokens)
        assertTrue(settings.displaySetting.enableBlurEffect)
        assertEquals(BackgroundEffectType.GLASS, settings.displaySetting.backgroundEffectType)
        assertTrue(settings.displaySetting.keepScreenOnDuringAgentTask)
    }

    @Test
    fun `screen awake preference round trips without affecting voice recording default`() {
        val settings = Settings(
            displaySetting = DisplaySetting(keepScreenOnDuringAgentTask = false),
        )
        val stored = mutablePreferencesOf().apply { putSettings(settings) }

        assertFalse(stored.toSettings().displaySetting.keepScreenOnDuringAgentTask)
        assertTrue(DisplaySetting().keepScreenOnDuringAgentTask)
    }

    @Test
    fun `legacy display setting keeps avatar injection disabled and setup flag untouched`() {
        val preferences = mutablePreferencesOf(
            SettingsStore.DISPLAY_SETTING to """{"userNickname":"legacy"}"""
        )

        val display = preferences.toSettings().displaySetting

        assertEquals("legacy", display.userNickname)
        assertFalse(display.injectUserAvatar)
        val normalized = Settings(displaySetting = DisplaySetting(injectUserAvatar = true)).normalized()
        assertFalse(normalized.displaySetting.userSetupShown)
    }

    @Test
    fun `skill binding migration aligns legacy enabled skills for every assistant`() {
        val legacySkills = setOf("legacy-skill", "second-skill")
        val settings = Settings(
            assistants = listOf(
                Assistant(id = id(40), name = "legacy", enabledSkills = legacySkills),
                Assistant(id = id(41), name = "group", isGroup = true, enabledSkills = setOf("group-skill")),
                Assistant(id = id(42), name = "builtin", isBuiltIn = true, enabledSkills = setOf("builtin-skill")),
                Assistant(
                    id = id(43),
                    name = "mixed",
                    boundSkills = setOf("bound-skill"),
                    enabledSkills = setOf("bound-skill", "orphan-skill"),
                ),
            )
        )

        val assistants = settings.normalized().assistants.associateBy { it.id }

        assertEquals(legacySkills, assistants.getValue(id(40)).boundSkills)
        assertEquals(legacySkills, assistants.getValue(id(40)).enabledSkills)
        assertEquals(setOf("group-skill"), assistants.getValue(id(41)).boundSkills)
        assertEquals(setOf("group-skill"), assistants.getValue(id(41)).enabledSkills)
        assertEquals(setOf("builtin-skill"), assistants.getValue(id(42)).boundSkills)
        assertEquals(setOf("builtin-skill"), assistants.getValue(id(42)).enabledSkills)
        assertEquals(setOf("bound-skill"), assistants.getValue(id(43)).boundSkills)
        assertEquals(setOf("bound-skill"), assistants.getValue(id(43)).enabledSkills)
    }

    @Test
    fun `skill binding helpers separate binding from enabling`() {
        val bound = Assistant().withSkillBinding("alpha", true)
        assertEquals(setOf("alpha"), bound.boundSkills)
        assertEquals(setOf("alpha"), bound.enabledSkills)

        val disabled = bound.withSkillEnabled("alpha", false)
        assertEquals(setOf("alpha"), disabled.boundSkills)
        assertEquals(emptySet<String>(), disabled.enabledSkills)
        assertEquals(disabled, disabled.withSkillEnabled("unbound", true))
        assertEquals(setOf("alpha"), disabled.withSkillEnabled("alpha", true).enabledSkills)

        val unbound = disabled.withSkillBinding("alpha", false)
        assertEquals(emptySet<String>(), unbound.boundSkills)
        assertEquals(emptySet<String>(), unbound.enabledSkills)
    }

    @Test
    fun `compaction thresholds are normalized and invalid values stay unset`() {
        val oversizedModel = Model(
            id = id(50),
            modelId = "model-a",
            contextLength = 128_000,
            compactionThresholdTokens = 500_000,
        )
        val invalidModel = Model(
            id = id(51),
            modelId = "model-b",
            contextLength = 128_000,
            compactionThresholdTokens = -1,
        )
        val normalized = Settings(
            compactionThresholdTokens = -5,
            providers = listOf(
                ProviderSetting.OpenAI(
                    id = id(52),
                    name = "Provider",
                    models = listOf(oversizedModel, invalidModel),
                )
            ),
        ).normalized()

        assertNull(normalized.compactionThresholdTokens)
        val models = normalized.providers.flatMap { it.models }.associateBy { it.id }
        assertEquals(128_000, models.getValue(id(50)).compactionThresholdTokens)
        assertNull(models.getValue(id(51)).compactionThresholdTokens)
        val capped = Settings(compactionThresholdTokens = Int.MAX_VALUE).normalized()
        assertEquals(2_000_000, capped.compactionThresholdTokens)
        assertEquals(4096, Settings(compactionThresholdTokens = 4096).normalized().compactionThresholdTokens)
    }

    @Test
    fun `compaction threshold storage treats blank and invalid values as unset`() {
        val preferences = mutablePreferencesOf()

        preferences[SettingsStore.COMPACTION_THRESHOLD_TOKENS] = ""
        assertNull(preferences.toSettings().compactionThresholdTokens)
        preferences[SettingsStore.COMPACTION_THRESHOLD_TOKENS] = "not-a-number"
        assertNull(preferences.toSettings().compactionThresholdTokens)
        preferences[SettingsStore.COMPACTION_THRESHOLD_TOKENS] = "0"
        assertNull(preferences.toSettings().compactionThresholdTokens)
        preferences[SettingsStore.COMPACTION_THRESHOLD_TOKENS] = " 4096 "
        assertEquals(4096, preferences.toSettings().compactionThresholdTokens)

        preferences.putSettings(SAMPLE)
        preferences.putSettings(SAMPLE.copy(compactionThresholdTokens = null), persisted = SAMPLE)
        assertFalse(SettingsStore.COMPACTION_THRESHOLD_TOKENS in preferences)
        assertNull(preferences.toSettings().compactionThresholdTokens)
    }

    @Test
    fun `unsupported phone use is removed from built in assistant configuration`() {
        val settings = Settings(
            assistants = listOf(
                Assistant(
                    id = id(20),
                    name = "Built in",
                    isBuiltIn = true,
                    localTools = listOf(LocalToolOption.PhoneUse),
                )
            )
        )

        val normalized = settings.normalized(phoneUseSupported = false)

        assertFalse(normalized.assistants.single().localTools.contains(LocalToolOption.PhoneUse))
    }

    @Test
    fun `legacy rp enhanced tool is removed while rp tools are normalized`() {
        val settings = Settings(
            assistants = listOf(
                Assistant(
                    id = id(23),
                    name = "Existing role",
                    localTools = listOf(LocalToolOption.RpEnhanced, LocalToolOption.TimeInfo),
                )
            )
        )

        val tools = settings.normalized().assistants.single().localTools

        assertFalse(LocalToolOption.RpEnhanced in tools)
        assertTrue(LocalToolOption.TimeInfo in tools)
        assertTrue(LocalToolOption.RpGrep in tools)
        assertTrue(LocalToolOption.RpRandom in tools)
    }

    @Test
    fun `missing rp embedding model stays empty instead of silently picking another model`() {
        val embedding = me.rerere.ai.provider.Model(
            modelId = "embedding-available",
            type = me.rerere.ai.provider.ModelType.EMBEDDING,
        )
        val provider = ProviderSetting.OpenAI(models = listOf(embedding))

        val untouched = Settings(
            providers = listOf(provider),
            rpMemory = RpMemorySettings(enabled = true, embeddingModelId = null),
        ).normalized()
        assertEquals(null, untouched.rpMemory.embeddingModelId)

        val removed = Settings(
            providers = listOf(provider),
            rpMemory = RpMemorySettings(enabled = true, embeddingModelId = id(99)),
        ).normalized()
        assertEquals(null, removed.rpMemory.embeddingModelId)

        val kept = Settings(
            providers = listOf(provider),
            rpMemory = RpMemorySettings(enabled = true, embeddingModelId = embedding.id),
        ).normalized()
        assertEquals(embedding.id, kept.rpMemory.embeddingModelId)
    }

    @Test
    fun `bilibili video option round trips through settings`() {
        val settings = Settings(
            assistants = listOf(
                Assistant(
                    id = id(21),
                    name = "B station",
                    localTools = listOf(LocalToolOption.BilibiliVideo),
                )
            )
        )
        val preferences = mutablePreferencesOf().apply { putSettings(settings) }

        assertEquals(
            listOf(LocalToolOption.BilibiliVideo),
            preferences.toSettings().assistants.single().localTools,
        )
    }

    @Test
    fun `unknown reasoning level reads as auto`() {
        val preferences = mutablePreferencesOf(SettingsStore.FAST_MODEL_REASONING_LEVEL to "REMOVED_LEVEL")

        assertEquals(ReasoningLevel.AUTO, preferences.toSettings().fastModelReasoningLevel)
    }

    @Test
    fun `clearing the asr provider removes its key`() {
        val preferences = mutablePreferencesOf().apply { putSettings(SAMPLE) }

        preferences.putSettings(SAMPLE.copy(selectedASRProviderId = null), persisted = SAMPLE)

        assertFalse(SettingsStore.SELECTED_ASR_PROVIDER in preferences)
        assertEquals(null, preferences.toSettings().selectedASRProviderId)
    }

    @Test
    fun `only changed fields are written`() {
        val preferences = mutablePreferencesOf().apply { putSettings(SAMPLE) }
        // 盘上的值故意和已落盘的那份不一致：没变的字段如果也被重写，它就会变回去
        preferences[SettingsStore.TITLE_PROMPT] = "on disk"

        preferences.putSettings(SAMPLE.copy(themeId = "changed"), persisted = SAMPLE)

        assertEquals("changed", preferences[SettingsStore.THEME_ID])
        assertEquals("on disk", preferences[SettingsStore.TITLE_PROMPT])
    }
}

private fun id(n: Int) = Uuid.parse("00000000-0000-0000-0000-%012d".format(n))

// 每个字段都取了和默认值不同的值
private val SAMPLE = Settings(
    dynamicColor = true,
    themeId = "custom",
    customThemes = listOf(CustomTheme(id = "theme", name = "Theme")),
    themeRevisions = listOf(
        ThemeRevision(id = "theme-revision", themeId = "theme", theme = CustomTheme(id = "theme", name = "Theme"))
    ),
    developerMode = true,
    displaySetting = DisplaySetting(
        userNickname = "me",
        swipeToConversationMap = false,
        injectUserAvatar = true,
    ),
    networkSetting = NetworkSetting(userAgent = "agent"),
    favoriteModels = listOf(id(30)),
    chatModelId = id(1),
    fastModelId = id(2),
    fastModelReasoningLevel = ReasoningLevel.LOW,
    memoryModelId = id(6),
    memoryModelReasoningLevel = ReasoningLevel.HIGH,
    rpMemory = RpMemorySettings(
        enabled = false,
        mode = RpMemoryMode.CLASSIC,
        embeddingModelId = id(32),
        summaryKeepFloors = 30,
        classicConcurrency = 7,
    ),
    imageGenerationModelId = id(3),
    enableAutoTitle = false,
    titlePrompt = "title",
    translateModeId = id(4),
    translatePrompt = "translate",
    translateThinkingBudget = 1024,
    translateTargetLanguage = "ja",
    translateRenderHtml = false,
    enableSuggestion = false,
    suggestionPrompt = "suggestion",
    ocrModelId = id(5),
    ocrPrompt = "ocr",
    enableAutoCompress = false,
    autoCompressThreshold = 0.9f,
    compactionThresholdTokens = 200_000,
    assistantId = id(20),
    providers = listOf(
        ProviderSetting.OpenAI(
            id = id(31),
            name = "Provider",
            models = listOf(
                Model(
                    id = id(33),
                    modelId = "sample",
                    inputModalities = listOf(Modality.TEXT, Modality.IMAGE, Modality.AUDIO),
                    compactionThresholdTokens = 100_000,
                    priceConfig = ModelPriceConfig(
                        multiplier = 0.15,
                        tiers = listOf(
                            ModelPriceTier(
                                maxInputTokens = 200_000,
                                inputPerMillion = 1.2,
                                outputPerMillion = 6.0,
                                cacheReadPerMillion = 0.06,
                                cacheWritePrices = listOf(
                                    ModelCacheWritePrice(30, 1.5),
                                    ModelCacheWritePrice(720, 2.0),
                                ),
                            ),
                            ModelPriceTier(
                                maxInputTokens = null,
                                inputPerMillion = 0.0,
                                outputPerMillion = 0.0,
                            ),
                        ),
                    ),
                )
            ),
        )
    ),
    assistants = listOf(Assistant(id = id(20), name = "Assistant")),
    assistantTags = listOf(Tag(id = id(7), name = "tag")),
    archivedAssistants = listOf(
        AssistantArchive(
            id = "archive",
            kind = "disabled",
            archivedAt = 1L,
            assistant = Assistant(id = id(23), name = "Archived"),
        )
    ),
    assistantRevisions = listOf(
        AssistantRevision(
            id = "revision",
            assistantId = id(20),
            createdAt = 1L,
            assistant = Assistant(id = id(20), name = "Assistant"),
        )
    ),
    searchServices = listOf(
        SearchServiceOptions.BingLocalOptions(id = id(21)),
        SearchServiceOptions.BingLocalOptions(id = id(22)),
    ),
    searchCommonOptions = SearchCommonOptions(resultSize = 3),
    searchServiceSelected = 1,
    mcpServers = listOf(McpServerConfig.SseTransportServer(id = id(8), url = "https://example.com/sse")),
    webDavConfig = WebDavConfig(url = "https://dav.example.com"),
    s3Config = S3Config(bucket = "backup"),
    uploadS3Config = S3Config(bucket = "upload"),
    mediaGenerationProviders = listOf(MediaGenerationProviderSetting.OpenAI(id = id(9))),
    ttsProviders = DEFAULT_TTS_PROVIDERS.take(1),
    selectedTTSProviderId = id(10),
    defaultTTSPlaybackSpeed = 1.5f,
    asrProviders = listOf(ASRProviderSetting.OpenAIRealtime(id = id(11))),
    selectedASRProviderId = id(11),
    modeInjections = listOf(PromptInjection.ModeInjection(id = id(14), name = "mode")),
    lorebooks = listOf(Lorebook(id = id(12), name = "lorebook")),
    quickMessages = listOf(QuickMessage(id = id(13), title = "hi")),
    uiScripts = listOf(
        UiScript(
            id = id(15),
            name = "script",
            backgroundHtml = "<div>panel</div>",
            regexRules = listOf(
                UiScriptRegexRule(
                    id = id(16),
                    name = "rule",
                    type = UiScriptRegexType.EDIT_INPUT,
                    pattern = "a",
                    replacement = "b",
                )
            ),
        )
    ),
    uiScriptSettings = UiScriptSettings(
        enabled = false,
        variableMode = UiScriptVariableMode.ANALYSIS_MODEL,
        variableAnalysisModelId = id(17),
        maxAutoRetryCount = 3,
        enableInteractiveHtml = false,
    ),
    backupReminderConfig = BackupReminderConfig(enabled = true),
    requestLoggingEnabled = false,
    chatSendMode = ChatSendMode.INTERJECT,
    subAgentSettings = me.rerere.rikkahub.data.model.SubAgentSettings(
        maxDepth = 2,
        maxActiveSubagents = 4,
        defaultModel = me.rerere.rikkahub.data.model.SubAgentModelRoute(id(31), id(1)),
        modelSelectionEnabled = true,
        allowedModels = listOf(me.rerere.rikkahub.data.model.SubAgentModelRoute(id(31), id(1))),
    ),
    chatAntiTruncationEnabled = true,
    rpPresetVersion = 2,
)

private val STORED_KEYS = setOf(
    "dynamic_color",
    "theme_id",
    "custom_themes",
    "theme_revisions",
    "display_setting",
    "network_setting",
    "developer_mode",
    "favorite_models",
    "chat_model",
    "fast_model",
    "fast_model_reasoning_level",
    "memory_model",
    "memory_model_reasoning_level",
    "rp_memory",
    "translate_model",
    "enable_suggestion",
    "enable_auto_title",
    "image_generation_model",
    "title_prompt",
    "translation_prompt",
    "translate_thinking_budget",
    "translate_target_language",
    "translate_render_html",
    "suggestion_prompt",
    "ocr_model",
    "ocr_prompt",
    "enable_auto_compress",
    "auto_compress_threshold",
    "compaction_threshold_tokens",
    "providers",
    "select_assistant",
    "assistants",
    "assistant_tags",
    "archived_assistants",
    "assistant_revisions",
    "search_services",
    "search_common",
    "search_selected",
    "mcp_servers",
    "webdav_config",
    "s3_config",
    "upload_s3_config",
    "media_generation_providers",
    "tts_providers",
    "selected_tts_provider",
    "default_tts_playback_speed",
    "asr_providers",
    "selected_asr_provider",
    "mode_injections",
    "lorebooks",
    "quick_messages",
    "ui_scripts",
    "ui_script_settings",
    "backup_reminder_config",
    "chat_send_mode",
    "request_logging_enabled",
    "subagent_settings",
    "chat_anti_truncation_enabled",
    "rp_preset_version",
)
