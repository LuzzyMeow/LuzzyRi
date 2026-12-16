package me.rerere.ai.provider

import kotlinx.serialization.Serializable
import kotlin.uuid.Uuid

/**
 * 单个密钥的模型发现结果。
 *
 * [label] 只包含密钥序号与末 4 位（形如 `密钥 2 · …ab12`），用于在界面上区分来源而不泄漏完整 Key；
 * [error] 非空表示该密钥请求失败，此时 [models] 为空，其他密钥的结果不受影响。
 */
@Serializable
data class ProviderKeyModelGroup(
    val keyId: Uuid,
    val label: String,
    val models: List<Model>,
    val error: String? = null,
)

/** 密钥在列表中的展示名：序号 + 末 4 位，不暴露完整 Key。 */
fun providerKeyLabel(index: Int, key: String): String {
    val trimmed = key.trim()
    // 过短的 Key 直接隐去，避免「末 4 位」恰好等于整串而泄漏全部内容
    val tail = when {
        trimmed.length <= 8 -> null
        else -> trimmed.takeLast(4)
    }
    return if (tail == null) "密钥 ${index + 1}" else "密钥 ${index + 1} · …$tail"
}

/** 错误文本进入 UI 前截断，避免把整段响应体塞进分组结果。 */
fun truncateProviderKeyError(message: String, maxLength: Int = PROVIDER_KEY_ERROR_MAX_LENGTH): String {
    val singleLine = message.replace('\n', ' ').replace('\r', ' ').trim()
    return if (singleLine.length <= maxLength) singleLine else singleLine.take(maxLength - 1) + "…"
}

/**
 * 合并逐密钥结果：只取成功分组的模型，按 [Model.modelId] 去重，保留首次出现的顺序。
 * 同一密钥内也按 modelId 去重，保证 `listModels()` 的扁平语义。
 */
fun List<ProviderKeyModelGroup>.mergeModels(): List<Model> {
    val seen = HashSet<String>()
    val merged = ArrayList<Model>()
    forEach { group ->
        if (group.error != null) return@forEach
        group.models.forEach { model ->
            if (seen.add(model.modelId)) merged += model
        }
    }
    return merged
}

/** 同一次发现结果里按 modelId 去重，保留首次出现的条目。 */
fun List<Model>.distinctByModelId(): List<Model> {
    val seen = HashSet<String>()
    return filter { seen.add(it.modelId) }
}

const val PROVIDER_KEY_ERROR_MAX_LENGTH = 200
