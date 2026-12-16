package me.rerere.ai.provider.providers.local

import kotlinx.serialization.Serializable

/**
 * 本地 llama.cpp 模型的采样参数。
 *
 * 设计原则（需求 9 的根因修复）：
 * - **每个字段都可空**，null = 「跟随下一层」。查找顺序是
 *   模型级（本类） → 请求级（[me.rerere.ai.provider.TextGenerationParams]，来自角色设置） → 内置默认。
 *   这样用户只调一项时，其余项仍走原来的默认，不会因为「模型参数表单被打开过」就改变既有行为。
 * - 挂在 [me.rerere.ai.provider.Model] 上随 settings 持久化，所以参数跟模型走，换角色不会丢。
 * - 只由 [LocalModelProvider] 读取；远端供应商忽略本类，避免出现「设了但没生效」的假控件。
 *
 * [repeatPenalty] 的语义与 llama.cpp 一致：**1.0 = 关闭惩罚**。默认就是 1.0，
 * 因此未显式开启时原生采样链里不会插入 penalties 采样器，输出与改动前完全一致。
 *
 * [autoFilled] 标记这组值是否由本地模型详情页根据 GGUF 元数据 / 模型族官方推荐自动填入的：
 * - 自动填入的值不算「用户自定义」，可以在推荐来源变化时刷新，但绝不能覆盖用户手动输入的值；
 * - 用户在本页编辑任意字段或点「恢复默认」后会清掉该标记，之后自动识别不再覆盖。
 */
@Serializable
data class LocalSamplingSettings(
    val temperature: Float? = null,
    val topP: Float? = null,
    val topK: Int? = null,
    val repeatPenalty: Float? = null,
    /** 单次生成的最大 token 数；null 时跟随请求（角色设置），再回落内置默认。 */
    val maxTokens: Int? = null,
    /** true 表示当前值由自动识别填入；旧设置没有此字段，默认 false = 用户手工配置或未设置。 */
    val autoFilled: Boolean = false,
    /** User explicitly chose to keep the model defaults empty. */
    val autoFillSuppressed: Boolean = false,
) {
    /** 是否至少有一项实际生效的采样值。 */
    val hasAnyValue: Boolean
        get() = temperature != null || topP != null || topK != null ||
            repeatPenalty != null || maxTokens != null

    /** 当前这组值是否是自动识别填入的（必须确实带有值，避免空值被误判为已填）。 */
    val isAutoFilled: Boolean
        get() = autoFilled && hasAnyValue

    /** 用户是否手动调过任何一项；自动填入的值不算用户自定义。 */
    val isCustomized: Boolean
        get() = !autoFilled && hasAnyValue

    /**
     * 夹到合法范围，并把坏值（NaN / 无穷 / 越界）当作「未设置」而不是写进 native。
     *
     * 越界值直接丢弃而不是夹紧，是为了让「用户手滑输了 9」回落到默认行为，
     * 而不是悄悄变成 2.0 这种用户没选过的值。
     */
    fun normalized(): LocalSamplingSettings {
        val next = copy(
            temperature = temperature?.takeIf { it.isFinite() && it in MIN_TEMPERATURE..MAX_TEMPERATURE },
            topP = topP?.takeIf { it.isFinite() && it in 0f..1f },
            topK = topK?.takeIf { it in MIN_TOP_K..MAX_TOP_K },
            repeatPenalty = repeatPenalty?.takeIf { it.isFinite() && it in MIN_REPEAT_PENALTY..MAX_REPEAT_PENALTY },
            maxTokens = maxTokens?.takeIf { it in MIN_MAX_TOKENS..MAX_MAX_TOKENS },
        )
        // 所有值都被判为非法时退回「空 + 非自动」，不能让残留的 autoFilled 让空设置显得已填过。
        return if (next.hasAnyValue) next else next.copy(autoFilled = false)
    }

    companion object {
        const val MIN_TEMPERATURE: Float = 0f
        const val MAX_TEMPERATURE: Float = 2f
        const val MIN_TOP_K: Int = 1
        const val MAX_TOP_K: Int = 256
        const val MIN_REPEAT_PENALTY: Float = 0.5f
        const val MAX_REPEAT_PENALTY: Float = 2f
        const val MIN_MAX_TOKENS: Int = 1
        const val MAX_MAX_TOKENS: Int = 32_768

        /** 开启重复惩罚时 UI 预填的值；默认不开启（1.0）。 */
        const val SUGGESTED_REPEAT_PENALTY: Float = 1.1f
    }
}
