package me.rerere.rikkahub.data.model

import kotlinx.serialization.Serializable
import kotlin.uuid.Uuid

/** 一条可用于子代理的精确 provider/model 路由。 */
@Serializable
data class SubAgentModelRoute(
    val providerId: Uuid,
    val modelId: Uuid,
)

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
