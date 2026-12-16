package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import me.rerere.ai.provider.providers.local.LocalSamplingSettings
import me.rerere.rikkahub.R

/**
 * 本地模型采样参数编辑区（需求 9 的 UI 入口）。
 *
 * 为什么放在本地模型详情而不是供应商页：`SettingProviderDetailPage` 对 LOCAL_LLAMA_CPP 直接
 * `popBackStack()`（本地供应商没有模型编辑表单），而这里才是用户点进某个本地模型的地方。
 *
 * 每个字段**留空 = 跟随下一层**（角色设置 → 内置默认）。只有输入合法时才调用 [onSamplingChange]
 * 落盘到 settings 的 `Model.localSampling`；非法输入只标红，不会把坏值写进去。
 */
@Composable
internal fun LocalModelSamplingSection(
    entryId: String,
    sampling: LocalSamplingSettings,
    onSamplingChange: (LocalSamplingSettings) -> Unit,
    modifier: Modifier = Modifier,
    /** 自动识别来源提示（如「已从模型元数据识别」）；null/空表示无推荐，不显示额外行。 */
    sourceHint: String? = null,
) {
    // 文本状态按 entryId 重置：切换模型时回到该模型当前存储的值。
    var temperatureText by remember(entryId) { mutableStateOf(formatSamplingNumber(sampling.temperature)) }
    var topPText by remember(entryId) { mutableStateOf(formatSamplingNumber(sampling.topP)) }
    var topKText by remember(entryId) { mutableStateOf(sampling.topK?.toString().orEmpty()) }
    var repeatPenaltyText by remember(entryId) { mutableStateOf(formatSamplingNumber(sampling.repeatPenalty)) }
    var maxTokensText by remember(entryId) { mutableStateOf(sampling.maxTokens?.toString().orEmpty()) }

    // 异步自动识别会在首次组合之后把 sampling 从空更新为推荐值；文本框需要跟随外部变化。
    // 用户正在输入时 sampling 只有在合法提交后才变，且此时文本解析值已等于新值，不会被格式化覆盖（保留 "1.0"、"0." 等输入中间态）。
    LaunchedEffect(sampling.temperature) {
        syncFloatFieldText(temperatureText, sampling.temperature)?.let { temperatureText = it }
    }
    LaunchedEffect(sampling.topP) {
        syncFloatFieldText(topPText, sampling.topP)?.let { topPText = it }
    }
    LaunchedEffect(sampling.topK) {
        syncIntFieldText(topKText, sampling.topK)?.let { topKText = it }
    }
    LaunchedEffect(sampling.repeatPenalty) {
        syncFloatFieldText(repeatPenaltyText, sampling.repeatPenalty)?.let { repeatPenaltyText = it }
    }
    LaunchedEffect(sampling.maxTokens) {
        syncIntFieldText(maxTokensText, sampling.maxTokens)?.let { maxTokensText = it }
    }

    fun commit(field: LocalSamplingField, text: String): Boolean {
        val next = applyLocalSamplingInput(sampling, field, text) ?: return false
        onSamplingChange(next)
        return true
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.model_sampling_title),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = stringResource(R.string.model_sampling_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!sourceHint.isNullOrBlank()) {
                Text(
                    text = sourceHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SamplingNumberField(
                    label = stringResource(R.string.model_sampling_temperature),
                    value = temperatureText,
                    placeholder = "0.8",
                    invalid = isLocalSamplingInputInvalid(LocalSamplingField.TEMPERATURE, temperatureText),
                    errorText = stringResource(R.string.model_sampling_invalid, "0 – 2"),
                    onValueChange = { temperatureText = it; commit(LocalSamplingField.TEMPERATURE, it) },
                    modifier = Modifier.weight(1f),
                )
                SamplingNumberField(
                    label = stringResource(R.string.model_sampling_top_p),
                    value = topPText,
                    placeholder = "0.95",
                    invalid = isLocalSamplingInputInvalid(LocalSamplingField.TOP_P, topPText),
                    errorText = stringResource(R.string.model_sampling_invalid, "0 – 1"),
                    onValueChange = { topPText = it; commit(LocalSamplingField.TOP_P, it) },
                    modifier = Modifier.weight(1f),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SamplingNumberField(
                    label = stringResource(R.string.model_sampling_top_k),
                    value = topKText,
                    placeholder = "40",
                    invalid = isLocalSamplingInputInvalid(LocalSamplingField.TOP_K, topKText),
                    errorText = stringResource(R.string.model_sampling_invalid, "1 – 256"),
                    onValueChange = { topKText = it; commit(LocalSamplingField.TOP_K, it) },
                    modifier = Modifier.weight(1f),
                )
                SamplingNumberField(
                    label = stringResource(R.string.model_sampling_repeat_penalty),
                    value = repeatPenaltyText,
                    placeholder = "1.0",
                    invalid = isLocalSamplingInputInvalid(LocalSamplingField.REPEAT_PENALTY, repeatPenaltyText),
                    errorText = stringResource(R.string.model_sampling_invalid, "0.5 – 2"),
                    onValueChange = { repeatPenaltyText = it; commit(LocalSamplingField.REPEAT_PENALTY, it) },
                    modifier = Modifier.weight(1f),
                )
            }
            SamplingNumberField(
                label = stringResource(R.string.model_sampling_max_tokens),
                value = maxTokensText,
                placeholder = "4096",
                invalid = isLocalSamplingInputInvalid(LocalSamplingField.MAX_TOKENS, maxTokensText),
                errorText = stringResource(R.string.model_sampling_invalid, "1 – 32768"),
                onValueChange = { maxTokensText = it; commit(LocalSamplingField.MAX_TOKENS, it) },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(
                    onClick = {
                        temperatureText = ""
                        topPText = ""
                        topKText = ""
                        repeatPenaltyText = ""
                        maxTokensText = ""
                        onSamplingChange(LocalSamplingSettings(autoFillSuppressed = true))
                    },
                ) {
                    Text(stringResource(R.string.model_sampling_reset))
                }
            }
        }
    }
}

@Composable
private fun SamplingNumberField(
    label: String,
    value: String,
    placeholder: String,
    invalid: Boolean,
    errorText: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        singleLine = true,
        isError = invalid,
        label = { Text(label, maxLines = 1) },
        placeholder = { Text(placeholder) },
        supportingText = if (invalid) {
            { Text(errorText) }
        } else {
            null
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    )
}

/** 可编辑的采样字段。 */
internal enum class LocalSamplingField { TEMPERATURE, TOP_P, TOP_K, REPEAT_PENALTY, MAX_TOKENS }

/**
 * 把输入框文本应用到采样设置：
 * - 空白 → 该字段置空（跟随角色设置 / 内置默认）；
 * - 合法数字（且有限、在范围内）→ 写入该字段；
 * - 非法文本 / 越界 / NaN → 返回 null，调用方不得提交（UI 标红，不落盘）。
 *
 * 纯函数，单测覆盖边界（见 `LocalModelSamplingTest`）。
 */
internal fun applyLocalSamplingInput(
    current: LocalSamplingSettings,
    field: LocalSamplingField,
    raw: String,
): LocalSamplingSettings? {
    val text = raw.trim()
    val updated = when (field) {
        LocalSamplingField.TEMPERATURE -> when (val parsed = parseDecimal(text, 0f..2f)) {
            DecimalInput.Empty -> current.copy(temperature = null)
            is DecimalInput.Number -> current.copy(temperature = parsed.value)
            DecimalInput.Invalid -> null
        }
        LocalSamplingField.TOP_P -> when (val parsed = parseDecimal(text, 0f..1f)) {
            DecimalInput.Empty -> current.copy(topP = null)
            is DecimalInput.Number -> current.copy(topP = parsed.value)
            DecimalInput.Invalid -> null
        }
        LocalSamplingField.TOP_K -> when (val parsed = parseInteger(text, 1..256)) {
            IntInput.Empty -> current.copy(topK = null)
            is IntInput.Number -> current.copy(topK = parsed.value)
            IntInput.Invalid -> null
        }
        LocalSamplingField.REPEAT_PENALTY -> when (val parsed = parseDecimal(text, 0.5f..2f)) {
            DecimalInput.Empty -> current.copy(repeatPenalty = null)
            is DecimalInput.Number -> current.copy(repeatPenalty = parsed.value)
            DecimalInput.Invalid -> null
        }
        LocalSamplingField.MAX_TOKENS -> when (val parsed = parseInteger(text, 1..32_768)) {
            IntInput.Empty -> current.copy(maxTokens = null)
            is IntInput.Number -> current.copy(maxTokens = parsed.value)
            IntInput.Invalid -> null
        }
    }
    // 任何手动输入（包括清空某一项）都让这组值脱离「自动填入」状态，之后不再被自动推荐覆盖。
    return updated?.copy(autoFilled = false, autoFillSuppressed = true)
}

/** 输入框当前是否应显示为错误（非法非空输入）。 */
internal fun isLocalSamplingInputInvalid(field: LocalSamplingField, raw: String): Boolean =
    applyLocalSamplingInput(LocalSamplingSettings(), field, raw) == null

private sealed interface DecimalInput {
    data object Empty : DecimalInput
    data class Number(val value: Float) : DecimalInput
    data object Invalid : DecimalInput
}

private fun parseDecimal(text: String, range: ClosedFloatingPointRange<Float>): DecimalInput {
    if (text.isEmpty()) return DecimalInput.Empty
    val value = text.toFloatOrNull() ?: return DecimalInput.Invalid
    if (!value.isFinite() || value < range.start || value > range.endInclusive) return DecimalInput.Invalid
    return DecimalInput.Number(value)
}

private sealed interface IntInput {
    data object Empty : IntInput
    data class Number(val value: Int) : IntInput
    data object Invalid : IntInput
}

private fun parseInteger(text: String, range: IntRange): IntInput {
    if (text.isEmpty()) return IntInput.Empty
    val value = text.toIntOrNull() ?: return IntInput.Invalid
    if (value < range.first || value > range.last) return IntInput.Invalid
    return IntInput.Number(value)
}

private fun formatSamplingNumber(value: Float?): String = when {
    value == null -> ""
    value == value.toLong().toFloat() -> value.toLong().toString()
    else -> formatDecimal(value)
}

/** 外部 sampling 值变化时决定是否刷新输入框文本；null 表示保持用户当前文本不变。 */
private fun syncFloatFieldText(currentText: String, value: Float?): String? {
    if (value == null) return if (currentText.isBlank()) null else ""
    val parsed = currentText.trim().toFloatOrNull()
    return if (parsed != null && parsed == value) null else formatSamplingNumber(value)
}

private fun syncIntFieldText(currentText: String, value: Int?): String? {
    if (value == null) return if (currentText.isBlank()) null else ""
    val parsed = currentText.trim().toIntOrNull()
    return if (parsed != null && parsed == value) null else value.toString()
}

/** 不含指数记法的十进制文本（避免 0.0001f 显示成 1.0E-4）。 */
private fun formatDecimal(value: Float): String {
    val text = value.toString()
    if (!text.contains('E') && !text.contains('e')) return text
    return java.math.BigDecimal(value.toString()).stripTrailingZeros().toPlainString()
}
