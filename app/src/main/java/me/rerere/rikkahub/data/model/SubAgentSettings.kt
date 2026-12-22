package me.rerere.rikkahub.data.model

import kotlinx.serialization.Serializable
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderSetting
import kotlin.uuid.Uuid

/** 一条可用于子代理的精确 provider/model 路由。 */
@Serializable
data class SubAgentModelRoute(
    val providerId: Uuid,
    val modelId: Uuid,
)

/** 子代理设置页展示的一条已启用 CHAT 模型候选。 */
data class SubAgentModelOption(
    val route: SubAgentModelRoute,
    val providerName: String,
    val model: Model,
)

/** 按 providerId 分组的模型候选；label 在缺失或重名时仍保持可区分。 */
data class SubAgentProviderGroup(
    val providerId: Uuid,
    val providerName: String,
    val label: String,
    val options: List<SubAgentModelOption>,
)

/**
 * 子代理模型选择用的只读目录。筛选只作用于展示，不影响已保存路由或不可用路由的移除。
 */
data class SubAgentModelCatalog(
    val options: List<SubAgentModelOption> = emptyList(),
    val providers: List<SubAgentProviderGroup> = emptyList(),
) {
    fun optionsFor(providerId: Uuid?): List<SubAgentModelOption> =
        if (providerId == null) options else options.filter { it.route.providerId == providerId }

    fun unavailableRoutes(allowedModels: Collection<SubAgentModelRoute>): List<SubAgentModelRoute> {
        val availableRoutes = options.mapTo(HashSet()) { it.route }
        return allowedModels.filterNot { it in availableRoutes }
    }
}

/**
 * 只收集已启用 provider 的 CHAT 模型，并保留 provider/model 的当前顺序。
 * 供应商名缺失时使用可本地化的兜底名，重名时附加 providerId 前缀避免混淆。
 */
fun buildSubAgentModelCatalog(
    providers: List<ProviderSetting>,
    unnamedProviderLabel: String = "Unnamed provider",
): SubAgentModelCatalog {
    val fallbackLabel = unnamedProviderLabel.trim().ifEmpty { "Unnamed provider" }
    val grouped = providers
        .asSequence()
        .filter { it.enabled }
        .distinctBy { it.id }
        .mapNotNull { provider ->
            val providerName = provider.name.trim().ifEmpty { fallbackLabel }
            val options = provider.models
                .filter { it.type == ModelType.CHAT }
                .map { model ->
                    SubAgentModelOption(
                        route = SubAgentModelRoute(provider.id, model.id),
                        providerName = providerName,
                        model = model,
                    )
                }
            if (options.isEmpty()) null else Triple(provider.id, providerName, options)
        }
        .toList()
    val labels = uniqueProviderLabels(grouped.map { (providerId, providerName, _) -> providerId to providerName })
    val groups = grouped.mapIndexed { index, (providerId, providerName, options) ->
        SubAgentProviderGroup(
            providerId = providerId,
            providerName = providerName,
            label = labels[index],
            options = options,
        )
    }
    return SubAgentModelCatalog(
        options = groups.flatMap { it.options },
        providers = groups,
    )
}

private fun uniqueProviderLabels(providers: List<Pair<Uuid, String>>): List<String> {
    val baseCounts = providers.groupingBy { it.second }.eachCount()
    val usedLabels = mutableSetOf<String>()
    return providers.map { (providerId, providerName) ->
        val disambiguated = if ((baseCounts[providerName] ?: 0) > 1) {
            "$providerName · ${providerId.toString().take(8)}"
        } else {
            providerName
        }
        var label = disambiguated
        var duplicateIndex = 2
        while (!usedLabels.add(label)) {
            label = "$disambiguated ($duplicateIndex)"
            duplicateIndex++
        }
        label
    }
}

/**
 * DSH 风格子代理设置：
 * - maxDepth：最大递归深度，0 禁止创建子代理，1 仅主代理可创建一级子代理；
 * - maxActiveSubagents：同一主代理递归树内同时存活的子代理上限（不含主代理）；
 * - defaultModel：未显式传模型时使用；null 表示与父代理相同；
 * - modelSelectionEnabled / allowedModels：允许委派工具选择模型时的精确路由白名单。
 */
@Serializable
data class SubAgentSettings(
    val maxDepth: Int = 1,
    val maxActiveSubagents: Int = 8,
    val defaultModel: SubAgentModelRoute? = null,
    val modelSelectionEnabled: Boolean = false,
    val allowedModels: List<SubAgentModelRoute> = emptyList(),
) {
    fun normalized(): SubAgentSettings {
        val routes = allowedModels.distinct()
        return copy(
            maxDepth = maxDepth.coerceIn(0, 8),
            maxActiveSubagents = maxActiveSubagents.coerceIn(1, 64),
            allowedModels = routes,
            modelSelectionEnabled = modelSelectionEnabled && routes.isNotEmpty(),
        )
    }
}
