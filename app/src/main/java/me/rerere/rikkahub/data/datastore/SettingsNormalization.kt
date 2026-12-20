package me.rerere.rikkahub.data.datastore

import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderBackend
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.ai.tools.local.LocalToolOption
import me.rerere.rikkahub.data.groups.migrateLegacyGroupStorage
import me.rerere.rikkahub.data.model.AssistantMemoryMode
import me.rerere.rikkahub.data.model.Avatar
import me.rerere.rikkahub.data.model.DefaultAssistant
import me.rerere.rikkahub.data.model.effectiveLocalTools
import me.rerere.rikkahub.data.model.LuzzyExtraPresets
import me.rerere.rikkahub.data.model.LuzzyPresetRules
import me.rerere.rikkahub.data.model.LuzzyRpPresets
import me.rerere.rikkahub.data.model.NarrativePerspective
import me.rerere.rikkahub.data.model.normalized
import me.rerere.rikkahub.data.model.synchronizeTimeInfoSettings
import me.rerere.rikkahub.phoneuse.PhoneUseManager
import me.rerere.rikkahub.ui.theme.normalizeThemeRevisions
import me.rerere.search.SearchServiceOptions

/** 读盘后和每次修改后都要过一遍，保证内存里的设置始终是规整的。 */
internal fun Settings.normalized(phoneUseSupported: Boolean = PhoneUseManager.isSupported): Settings =
    withBuiltInDefaults(phoneUseSupported).withoutInvalidReferences().withValuesInRange()

// 补齐缺失的内置提供商/助手/TTS，内置提供商和推荐提供商的描述信息始终以代码里的为准
internal fun Settings.withBuiltInDefaults(phoneUseSupported: Boolean = PhoneUseManager.isSupported): Settings {
    var providers = this.providers.ifEmpty { DEFAULT_PROVIDERS }.toMutableList()
    val removedModelIds = providers.filter { it.isRetiredLocalProvider() }
        .flatMap { it.models }.mapTo(HashSet()) { it.id }
    providers.removeAll { it.isRetiredLocalProvider() }
    val retiredModelIds = removedModelIds - providers.flatMap { it.models }.map { it.id }.toSet()
    providers.removeAll { provider ->
        provider.id in LEGACY_DEFAULT_PROVIDER_IDS &&
            provider.models.isEmpty() &&
            (provider as? ProviderSetting.ApiKey)?.apiKey.isNullOrBlank() == true
    }
    DEFAULT_PROVIDERS.forEach { defaultProvider ->
        if (providers.none { it.id == defaultProvider.id }) {
            providers.add(defaultProvider.copyProvider())
        }
    }
    providers = providers.map { provider ->
        val defaultProvider = DEFAULT_PROVIDERS.find { it.id == provider.id }
        when {
            defaultProvider != null -> {
                val normalized = provider.copyProvider(
                    builtIn = defaultProvider.builtIn,
                    description = defaultProvider.description,
                    shortDescription = defaultProvider.shortDescription,
                )
                if (defaultProvider.id in MULTI_KEY_PROVIDER_IDS && defaultProvider is ProviderSetting.OpenAI) {
                    (normalized as ProviderSetting.ApiKey).withQuotaQuery(defaultProvider.quotaQuery)
                } else {
                    normalized
                }
            }

            else -> provider
        }
    }.map { provider ->
        val models = provider.models.map { model ->
            if (model.providerOverwrite?.isRetiredLocalProvider() == true) {
                model.copy(providerOverwrite = null)
            } else {
                model
            }
        }
        provider.copyProvider(models = models)
    }.toMutableList()
    val assistants = this.assistants.filterNot {
        it.id in LEGACY_DEFAULT_ASSISTANT_IDS && !it.isBuiltIn
    }
    val filteredModeInjections = this.modeInjections
        .filterNot(LuzzyPresetRules::isRemoved)
    val hasLuzzyPresets = filteredModeInjections.any {
        it.id in LuzzyRpPresets.allIds && it.id !in LuzzyPresetRules.hiddenInLists
    }
    val baseModeInjections = LuzzyPresetRules.ensurePerspectiveAwarePresets(filteredModeInjections)
    val modeInjections = if (hasLuzzyPresets) {
        LuzzyExtraPresets.merge(
            LuzzyRpPresets.applyPerspective(baseModeInjections, displaySetting.userNarrativePerspective)
        )
    } else {
        LuzzyExtraPresets.merge(
            baseModeInjections + LuzzyRpPresets.applyPerspective(
                LuzzyRpPresets.all,
                displaySetting.userNarrativePerspective,
            )
        )
    }
    val assistantsWithRoleDefaults = assistants.map { assistant ->
        if (assistant.rpToolsDefaultVersion < 1) {
            assistant.copy(
                localTools = (assistant.localTools + LocalToolOption.RpGrep + LocalToolOption.RpRandom).distinct(),
                rpToolsDefaultVersion = 1,
                useGlobalMemory = false,
            )
        } else {
            assistant.copy(useGlobalMemory = false)
        }
    }
    val defaultEmbeddingModelId = providers
        .flatMap { it.models }
        .firstOrNull { it.type == ModelType.EMBEDDING }
        ?.id
    val normalizedAssistants = assistantsWithRoleDefaults.map { assistant ->
        // 旧 knowledge_base 工具并入世界书知识工具；保留旧值仅用于读盘兼容
        assistant.copy(
            localTools = assistant.localTools.map {
                if (it == LocalToolOption.KnowledgeBase) LocalToolOption.Worldbook else it
            }.distinct(),
        )
    }.map { assistant ->
        assistant.migrateLegacyGroupStorage()
    }.map { assistant ->
        when {
            // 内置助手的工作区是固定的：资源还没就绪时也要绑上默认工作区，
            // 否则「+」面板会显示未绑定
            assistant.isBuiltIn ->
                (if (DefaultAssistant.assetsReady) {
                    DefaultAssistant.applyFixed(
                        assistant,
                        defaultEmbeddingModelId,
                        phoneUseSupported = phoneUseSupported,
                    )
                } else {
                    assistant
                }).copy(workspaceId = DefaultAssistant.workspaceUuid)

            !assistant.isBuiltIn && assistant.workspaceId?.toString() == DefaultAssistant.workspaceId ->
                assistant.copy(workspaceId = null)

            else -> assistant
        }
    }.map { assistant ->
        assistant.synchronizeTimeInfoSettings()
    }.map { assistant ->
        if (assistant.id == DefaultAssistant.id) {
            assistant.copy(localTools = assistant.effectiveLocalTools)
        } else {
            assistant
        }
    }.map { assistant ->
        if (assistant.isBuiltIn && !phoneUseSupported) {
            assistant.copy(localTools = assistant.localTools - LocalToolOption.PhoneUse)
        } else {
            assistant
        }
    }.map { assistant ->
        assistant.copy(
            chatModelId = assistant.chatModelId?.takeUnless { it in retiredModelIds },
            memoryEmbeddingModelId = assistant.memoryEmbeddingModelId?.takeUnless { it in retiredModelIds },
            rpDedup = assistant.rpDedup.normalized(),
        )
    }.sortedByDescending { it.isBuiltIn }
    val replaceLegacyBingDefault = this.searchServices.size == 1 &&
        this.searchServices.single() is SearchServiceOptions.BingLocalOptions
    val searchServices = if (replaceLegacyBingDefault) {
        listOf(SearchServiceOptions.AnysearchOptions()) + this.searchServices
    } else {
        this.searchServices
    }
    val ttsProviders = this.ttsProviders.ifEmpty { DEFAULT_TTS_PROVIDERS }.toMutableList()
    DEFAULT_TTS_PROVIDERS.forEach { defaultTTSProvider ->
        if (ttsProviders.none { provider -> provider.id == defaultTTSProvider.id }) {
            ttsProviders.add(defaultTTSProvider.copyProvider())
        }
    }
    // 升级前已经填过用户信息的，补上引导完成标记，不再弹首次设置
    val normalizedDisplaySetting = displaySetting.migratedFirstSetupFlag()
    return copy(
        displaySetting = normalizedDisplaySetting,
        providers = providers,
        chatModelId = if (chatModelId in retiredModelIds) {
            copy(providers = providers).firstAvailableChatModel?.id ?: chatModelId
        } else {
            chatModelId
        },
        fastModelId = fastModelId?.takeUnless { it in retiredModelIds },
        memoryModelId = memoryModelId?.takeUnless { it in retiredModelIds },
        translateModeId = translateModeId?.takeUnless { it in retiredModelIds },
        ocrModelId = ocrModelId?.takeUnless { it in retiredModelIds },
        assistants = normalizedAssistants,
        ttsProviders = ttsProviders,
        modeInjections = modeInjections,
        searchServices = searchServices,
        searchServiceSelected = if (replaceLegacyBingDefault) 0 else searchServiceSelected,
    )
}

// 旧设置没有引导标记；填过任一项用户信息就视为已完成，升级后不再重复弹出
private fun ProviderSetting.isRetiredLocalProvider(): Boolean =
    id == LEGACY_LOCAL_MODEL_PROVIDER_ID ||
        (this is ProviderSetting.OpenAI && backend == ProviderBackend.LOCAL_LLAMA_CPP)

private fun DisplaySetting.migratedFirstSetupFlag(): DisplaySetting {
    if (userSetupShown || !hasUserProfile()) return this
    return copy(userSetupShown = true)
}

private fun DisplaySetting.hasUserProfile(): Boolean =
    userNickname.isNotBlank() ||
        userAvatar != Avatar.Dummy ||
        userPreferences.isNotBlank() ||
        userDescription.isNotBlank() ||
        userNarrativePerspective != NarrativePerspective.SECOND_PERSON

// 去重并清理无效引用
internal fun Settings.withoutInvalidReferences(): Settings {
    val settings = this
    val validMcpServerIds = settings.mcpServers.map { it.id }.toSet()
    val validModeInjectionIds = settings.modeInjections.map { it.id }.toSet()
    val validLorebookIds = settings.lorebooks.map { it.id }.toSet()
    val validQuickMessageIds = settings.quickMessages.map { it.id }.toSet()
    val validUiScriptIds = settings.uiScripts.map { it.id }.toSet()
    val validModelIds by lazy { settings.providers.flatMap { it.models }.mapTo(HashSet()) { it.id } }
    val validEmbeddingModelIds by lazy {
        settings.providers.flatMap { it.models }
            .filter { it.type == ModelType.EMBEDDING }
            .mapTo(HashSet()) { it.id }
    }
    val asrProviders = settings.asrProviders.distinctBy { it.id }
    return settings.copy(
        // 选中的助手被删除后改选第一个，避免直接读 assistantId 的地方拿到失效的 ID
        assistantId = settings.assistantId
            .takeIf { id -> settings.assistants.any { it.id == id } }
            ?: settings.assistants.firstOrNull()?.id
            ?: settings.assistantId,
        providers = settings.providers.distinctBy { it.id }.map { provider ->
            provider.copyProvider(models = provider.models.distinctBy { model -> model.id })
        },
        assistants = settings.assistants.distinctBy { it.id }.map { assistant ->
            assistant.copy(
                // 过滤掉不存在的 MCP 服务器 ID
                mcpServers = assistant.mcpServers.filter { serverId ->
                    serverId in validMcpServerIds
                }.toSet(),
                // 过滤掉不存在的模式注入 ID
                modeInjectionIds = assistant.modeInjectionIds.filter { id ->
                    id in validModeInjectionIds
                }.toSet(),
                // 过滤掉不存在的 Lorebook ID
                lorebookIds = assistant.lorebookIds.filter { id ->
                    id in validLorebookIds
                }.toSet(),
                // 过滤掉不存在的快捷消息 ID
                quickMessageIds = assistant.quickMessageIds.filter { id ->
                    id in validQuickMessageIds
                }.toSet(),
                // 过滤掉不存在的 UI 脚本 ID
                uiScriptIds = assistant.uiScriptIds.filter { id ->
                    id in validUiScriptIds
                }.toSet(),
                // 记忆嵌入模型必须仍然存在且类型为 EMBEDDING；失效时清空，让设置页重新选择
                memoryEmbeddingModelId = assistant.memoryEmbeddingModelId
                    ?.takeIf { id -> id in validEmbeddingModelIds },
            )
        },
        ttsProviders = settings.ttsProviders.distinctBy { it.id },
        asrProviders = asrProviders,
        selectedASRProviderId = settings.selectedASRProviderId
            ?.takeIf { id -> asrProviders.any { provider -> provider.id == id } }
            ?: asrProviders.firstOrNull()?.id,
        favoriteModels = settings.favoriteModels.filter { it in validModelIds }.distinct(),
        modeInjections = settings.modeInjections.distinctBy { it.id },
        lorebooks = settings.lorebooks.distinctBy { it.id },
        quickMessages = settings.quickMessages.distinctBy { it.id },
        uiScripts = settings.uiScripts.distinctBy { it.id },
        uiScriptSettings = settings.uiScriptSettings.normalized(),
        archivedAssistants = settings.archivedAssistants.distinctBy { it.id }.takeLast(50),
        assistantRevisions = settings.assistantRevisions.distinctBy { it.id }.takeLast(200),
        themeRevisions = normalizeThemeRevisions(settings.themeRevisions),
    )
}

// 把取值收回合法范围，比如删掉搜索服务后选中的下标可能越界
private fun Settings.withValuesInRange(): Settings {
    val embeddingModels = providers.flatMap { it.models }.filter { it.type == ModelType.EMBEDDING }
    val embeddingModelId = rpMemory.embeddingModelId
        ?.takeIf { id -> embeddingModels.any { it.id == id } }
    return copy(
        searchServiceSelected = searchServiceSelected.coerceIn(0, (searchServices.size - 1).coerceAtLeast(0)),
        defaultTTSPlaybackSpeed = defaultTTSPlaybackSpeed.coerceIn(0.5f, 2.0f),
        autoCompressThreshold = autoCompressThreshold.coerceIn(AUTO_COMPRESS_THRESHOLD_RANGE),
        rpMemory = rpMemory.copy(embeddingModelId = embeddingModelId).normalized(),
        subAgentSettings = subAgentSettings.normalized(),
    )
}

/** 自动压缩触发比例的可选范围，设置页的滑块也用它 */
val AUTO_COMPRESS_THRESHOLD_RANGE = 0.5f..0.95f
