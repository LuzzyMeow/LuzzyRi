package me.rerere.rikkahub.data.datastore

import me.rerere.ai.provider.ModelCacheWritePrice
import me.rerere.ai.provider.ModelPriceConfig
import me.rerere.ai.provider.ModelPricingCalculator
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.Modality
import me.rerere.ai.provider.ProviderBackend
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.ai.tools.local.LocalToolOption
import me.rerere.rikkahub.data.groups.migrateLegacyGroupStorage
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantMemoryMode
import me.rerere.rikkahub.data.model.Avatar
import me.rerere.rikkahub.data.model.DefaultAssistant
import me.rerere.rikkahub.data.model.effectiveLocalTools
import me.rerere.rikkahub.data.model.LuzzyPresetRules
import me.rerere.rikkahub.data.model.LuzzyRpPresets
import me.rerere.rikkahub.data.model.NarrativePerspective
import me.rerere.rikkahub.data.model.RP_HUB_PRESET_VERSION
import me.rerere.rikkahub.data.model.normalized
import me.rerere.rikkahub.data.model.synchronizeTimeInfoSettings
import me.rerere.rikkahub.phoneuse.PhoneUseManager
import me.rerere.rikkahub.ui.theme.normalizeThemeRevisions
import me.rerere.search.SearchServiceOptions
import java.math.BigDecimal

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
            val normalizedOverwrite = model.providerOverwrite.takeUnless { it?.isRetiredLocalProvider() == true }
            val normalizedThreshold = normalizeCompactionThresholdTokens(
                tokens = model.compactionThresholdTokens,
                contextLength = model.contextLength,
            )
            val normalizedOutputModalities = model.outputModalities.filter { it != Modality.AUDIO }
            val normalizedPriceConfig = normalizeModelPriceConfig(model.priceConfig)
            if (normalizedOverwrite == model.providerOverwrite &&
                normalizedThreshold == model.compactionThresholdTokens &&
                normalizedOutputModalities == model.outputModalities &&
                normalizedPriceConfig == model.priceConfig
            ) {
                model
            } else {
                model.copy(
                    providerOverwrite = normalizedOverwrite,
                    compactionThresholdTokens = normalizedThreshold,
                    outputModalities = normalizedOutputModalities.ifEmpty { listOf(Modality.TEXT) },
                    priceConfig = normalizedPriceConfig,
                )
            }
        }
        provider.copyProvider(models = models)
    }.toMutableList()
    val assistants = this.assistants.filterNot {
        it.id in LEGACY_DEFAULT_ASSISTANT_IDS && !it.isBuiltIn
    }
    val migrateRpPresets = rpPresetVersion < RP_HUB_PRESET_VERSION
    val modeInjections = if (migrateRpPresets) {
        LuzzyRpPresets.applyPerspective(
            LuzzyRpPresets.all,
            displaySetting.userNarrativePerspective,
        )
    } else {
        val kept = LuzzyPresetRules.ensurePerspectiveAwarePresets(
            this.modeInjections.filterNot(LuzzyPresetRules::isRemoved)
        )
        val missing = LuzzyRpPresets.all.filter { preset -> kept.none { it.id == preset.id } }
        LuzzyRpPresets.applyPerspective(
            if (missing.isEmpty()) kept else kept + missing,
            displaySetting.userNarrativePerspective,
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
    }.map { assistant ->
        val migrateAssistantPresets = migrateRpPresets ||
            assistant.luzzyPresetVersion < RP_HUB_PRESET_VERSION
        when {
            assistant.isBuiltIn -> assistant
            assistant.memoryMode == AssistantMemoryMode.RP && migrateAssistantPresets -> assistant.copy(
                modeInjectionIds = LuzzyRpPresets.allIds,
                luzzyPresetVersion = RP_HUB_PRESET_VERSION,
            )
            assistant.memoryMode == AssistantMemoryMode.RP -> assistant.copy(
                modeInjectionIds = assistant.modeInjectionIds
                    .filterNot { it in (LuzzyPresetRules.legacyPresetIds - LuzzyRpPresets.allIds) }
                    .toSet(),
                luzzyPresetVersion = assistant.luzzyPresetVersion.coerceAtLeast(RP_HUB_PRESET_VERSION),
            )
            else -> assistant.copy(
                modeInjectionIds = assistant.modeInjectionIds
                    .filterNot { it in LuzzyPresetRules.legacyPresetIds }
                    .toSet(),
                luzzyPresetVersion = assistant.luzzyPresetVersion.coerceAtLeast(RP_HUB_PRESET_VERSION),
            )
        }
    }
    val defaultEmbeddingModelId = providers
        .flatMap { it.models }
        .firstOrNull { it.type == ModelType.EMBEDDING }
        ?.id
    val normalizedAssistants = assistantsWithRoleDefaults.map { assistant ->
        // 旧 knowledge_base 并入世界书；已删除的 rp_enhanced 直接移除。
        assistant.copy(
            localTools = assistant.localTools.mapNotNull { tool ->
                when (tool) {
                    LocalToolOption.KnowledgeBase -> LocalToolOption.Worldbook
                    LocalToolOption.RpEnhanced -> null
                    else -> tool
                }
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
        ).normalizedSkillBindings()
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
        rpPresetVersion = maxOf(rpPresetVersion, RP_HUB_PRESET_VERSION),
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

private fun Assistant.normalizedSkillBindings(): Assistant {
    val enabledBuiltInDefaults: Set<String> =
        if (isBuiltIn && id == DefaultAssistant.id && DefaultAssistant.defaultEnabledBuiltinSkillNames.isNotEmpty()) {
            enabledSkills.filterTo(LinkedHashSet()) { it in DefaultAssistant.defaultEnabledBuiltinSkillNames }
        } else {
            emptySet()
        }
    val nextBound = when {
        boundSkills.isEmpty() && enabledSkills.isNotEmpty() -> enabledSkills
        enabledBuiltInDefaults.isNotEmpty() -> boundSkills + enabledBuiltInDefaults
        else -> boundSkills
    }
    val nextEnabled = enabledSkills.intersect(nextBound)
    return if (nextBound == boundSkills && nextEnabled == enabledSkills) {
        this
    } else {
        copy(boundSkills = nextBound, enabledSkills = nextEnabled)
    }
}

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
        compactionThresholdTokens = normalizeCompactionThresholdTokens(compactionThresholdTokens),
        rpMemory = rpMemory.copy(embeddingModelId = embeddingModelId).normalized(),
        subAgentSettings = subAgentSettings.normalized(),
    )
}

private const val MAX_COMPACTION_THRESHOLD_TOKENS = 2_000_000
private const val MAX_MODEL_PRICE_PER_MILLION = 1_000_000.0
private const val MAX_MODEL_PRICE_MULTIPLIER = 1_000.0
private const val MAX_MODEL_PRICE_DECIMALS = 6
private const val MAX_CACHE_WRITE_TTL_MINUTES = 525_600

private fun normalizeModelPriceConfig(config: ModelPriceConfig?): ModelPriceConfig? {
    if (config == null) return null
    if (!config.currency.equals("CNY", ignoreCase = true)) return null
    if (!config.multiplier.isFinite() || config.multiplier <= 0.0 || config.multiplier > MAX_MODEL_PRICE_MULTIPLIER) {
        return null
    }

    val sanitized = config.copy(
        currency = "CNY",
        cacheWriteTtlsMinutes = config.cacheWriteTtlsMinutes
            .filter { it in 1..MAX_CACHE_WRITE_TTL_MINUTES }
            .distinct(),
        fallbackCacheWriteTtlMinutes = config.fallbackCacheWriteTtlMinutes
            ?.takeIf { it in 1..MAX_CACHE_WRITE_TTL_MINUTES },
        tiers = config.tiers
            .filter {
                val maxInputTokens = it.maxInputTokens
                maxInputTokens == null || maxInputTokens > 0
            }
            .map { tier ->
                tier.copy(
                    inputPerMillion = tier.inputPerMillion.cleanModelPrice(),
                    outputPerMillion = tier.outputPerMillion.cleanModelPrice(),
                    cacheReadPerMillion = tier.cacheReadPerMillion.cleanModelPrice(),
                    cacheWritePrices = tier.cacheWritePrices
                        .filter { it.ttlMinutes in 1..MAX_CACHE_WRITE_TTL_MINUTES }
                        .mapNotNull { price ->
                            price.pricePerMillion.cleanModelPrice()?.let { cleanPrice ->
                                ModelCacheWritePrice(
                                    ttlMinutes = price.ttlMinutes,
                                    pricePerMillion = cleanPrice,
                                )
                            }
                        }
                        .distinctBy { it.ttlMinutes },
                )
            },
    )
    return runCatching { ModelPricingCalculator.normalize(sanitized) }.getOrNull()
}

private fun Double?.cleanModelPrice(): Double? {
    val price = this ?: return null
    if (!price.isFinite() || price < 0.0 || price > MAX_MODEL_PRICE_PER_MILLION) return null
    if (BigDecimal.valueOf(price).stripTrailingZeros().scale() > MAX_MODEL_PRICE_DECIMALS) return null
    return price
}

private fun normalizeCompactionThresholdTokens(tokens: Int?, contextLength: Int? = null): Int? {
    if (tokens == null || tokens <= 0) return null
    val maxTokens = contextLength
        ?.takeIf { it > 0 }
        ?.coerceAtMost(MAX_COMPACTION_THRESHOLD_TOKENS)
        ?: MAX_COMPACTION_THRESHOLD_TOKENS
    return tokens.coerceAtMost(maxTokens)
}

/** 自动压缩触发比例的可选范围，设置页的滑块也用它 */
val AUTO_COMPRESS_THRESHOLD_RANGE = 0.5f..0.95f
