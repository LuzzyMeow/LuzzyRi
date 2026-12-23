package me.rerere.rikkahub.ui.pages.setting.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.ai.provider.ModelPriceConfig
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.rikkahub.R
import kotlin.uuid.Uuid

private val PricingTwoColumnMinWidth = 260.dp

private data class PricingPriceFieldSpec(
    val key: String,
    val label: String,
    val value: String,
    val error: PriceInputError?,
    val onValueChange: (String) -> Unit,
)

@Composable
internal fun ModelPricingEditor(
    modelId: Uuid,
    priceConfig: ModelPriceConfig?,
    onPriceConfigChange: (ModelPriceConfig?) -> Unit,
    modifier: Modifier = Modifier,
) {
    var draft by remember(modelId) { mutableStateOf(priceConfig?.toPricingDraft()) }
    var persisted by remember(modelId) { mutableStateOf(priceConfig != null) }
    val currentDraft = draft
    val errors = currentDraft?.let(::validateModelPricingDraft)

    fun applyDraft(next: ModelPricingDraft) {
        draft = next
        val config = next.toPriceConfig() ?: return
        if (persisted || config.hasConfiguredPrice()) {
            persisted = true
            onPriceConfigChange(config)
        }
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.model_pricing_title),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f),
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.model_pricing_enabled),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                        Switch(
                            checked = currentDraft?.enabled == true,
                            onCheckedChange = { checked ->
                                if (checked) {
                                    applyDraft(
                                        currentDraft?.copy(enabled = true) ?: defaultModelPricingDraft()
                                    )
                                } else {
                                    currentDraft?.let { applyDraft(it.copy(enabled = false)) }
                                }
                            },
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.model_pricing_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (currentDraft != null && errors != null) {
                PricingBasicFields(
                    draft = currentDraft,
                    errors = errors,
                    onDraftChange = { next -> applyDraft(next) },
                )

                Text(
                    text = stringResource(R.string.model_pricing_unit),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (currentDraft.ttlColumns.isNotEmpty()) {
                    PricingTtlSection(
                        draft = currentDraft,
                        errors = errors,
                        onDraftChange = { next -> applyDraft(next) },
                    )
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.model_pricing_tier),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    currentDraft.tiers.forEachIndexed { index, tier ->
                        key(tier.key) {
                            PricingTierCard(
                                index = index,
                                draft = currentDraft,
                                tier = tier,
                                errors = errors,
                                onDraftChange = { next -> applyDraft(next) },
                            )
                        }
                    }
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.Start),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    TextButton(onClick = { applyDraft(currentDraft.addTier()) }) {
                        Icon(HugeIcons.Add01, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.model_pricing_add_tier))
                    }
                    TextButton(onClick = { applyDraft(currentDraft.addTtlColumn()) }) {
                        Icon(HugeIcons.Add01, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.model_pricing_add_ttl))
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        onClick = {
                            draft = null
                            persisted = false
                            onPriceConfigChange(null)
                        },
                    ) {
                        Text(stringResource(R.string.model_pricing_clear))
                    }
                }
            }
        }
    }
}

@Composable
private fun PricingBasicFields(
    draft: ModelPricingDraft,
    errors: ModelPricingErrors,
    onDraftChange: (ModelPricingDraft) -> Unit,
    modifier: Modifier = Modifier,
) {
    val multiplier = errors.multiplier
    val fallbackTtl = errors.fallbackTtl
    val multiplierError = if (multiplier != null) multiplierErrorText(multiplier) else null
    val fallbackTtlError = if (fallbackTtl != null) ttlErrorText(fallbackTtl) else null

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PricingTextField(
            value = draft.multiplier,
            onValueChange = { value ->
                onDraftChange(draft.copy(multiplier = value.take(16)))
            },
            label = stringResource(R.string.model_pricing_multiplier),
            errorText = multiplierError,
            suffix = "x",
            keyboardType = KeyboardType.Decimal,
            modifier = Modifier.fillMaxWidth(),
        )
        PricingTextField(
            value = draft.fallbackTtl,
            onValueChange = { value ->
                onDraftChange(draft.copy(fallbackTtl = value.take(10)))
            },
            label = stringResource(R.string.model_pricing_fallback_ttl),
            errorText = fallbackTtlError,
            suffix = stringResource(R.string.model_pricing_minutes_suffix),
            keyboardType = KeyboardType.Number,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun PricingTtlSection(
    draft: ModelPricingDraft,
    errors: ModelPricingErrors,
    onDraftChange: (ModelPricingDraft) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cacheWriteLabel = stringResource(R.string.model_pricing_cache_write)
    val minutesSuffix = stringResource(R.string.model_pricing_minutes_suffix)
    val deleteTtlDescription = stringResource(R.string.model_pricing_delete_ttl)

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = cacheWriteLabel,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            draft.ttlColumns.forEach { column ->
                key(column.key) {
                    val error = errors.ttlColumns[column.key]
                    val errorText = if (error != null) ttlErrorText(error) else null
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        PricingTextField(
                            value = column.minutes,
                            onValueChange = { value ->
                                val columns = draft.ttlColumns.map {
                                    if (it.key == column.key) {
                                        it.copy(minutes = value.take(10))
                                    } else {
                                        it
                                    }
                                }
                                onDraftChange(draft.copy(ttlColumns = columns))
                            },
                            label = formatTtlColumn(column.minutes),
                            errorText = errorText,
                            suffix = minutesSuffix,
                            keyboardType = KeyboardType.Number,
                            textStyle = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = { onDraftChange(draft.removeTtlColumn(column.key)) },
                        ) {
                            Icon(
                                imageVector = HugeIcons.Delete01,
                                contentDescription = deleteTtlDescription,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PricingTierCard(
    index: Int,
    draft: ModelPricingDraft,
    tier: PricingTierDraft,
    errors: ModelPricingErrors,
    onDraftChange: (ModelPricingDraft) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tierErrors = errors.tiers.getOrNull(index) ?: PricingTierErrors()
    val inputLimit = tierErrors.maxInputTokens
    val inputLimitError = if (inputLimit != null) tierLimitErrorText(inputLimit) else null
    val deleteTierDescription = stringResource(R.string.model_pricing_delete_tier)

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = pricingTierLabelText(index = index, tiers = draft.tiers),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (draft.tiers.size > 1) {
                    IconButton(
                        onClick = { onDraftChange(draft.removeTier(index)) },
                    ) {
                        Icon(
                            imageVector = HugeIcons.Delete01,
                            contentDescription = deleteTierDescription,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
            PricingTextField(
                value = tier.maxInputTokens,
                onValueChange = { value ->
                    onDraftChange(
                        draft.copy(
                            tiers = draft.tiers.map {
                                if (it.key == tier.key) {
                                    it.copy(maxInputTokens = value.take(12))
                                } else {
                                    it
                                }
                            }
                        )
                    )
                },
                label = stringResource(R.string.model_pricing_input_limit),
                errorText = inputLimitError,
                placeholder = stringResource(R.string.model_pricing_unlimited),
                keyboardType = KeyboardType.Number,
                modifier = Modifier.fillMaxWidth(),
            )
            PricingTierPriceFields(
                tier = tier,
                ttlColumns = draft.ttlColumns,
                tierErrors = tierErrors,
                onTierChange = { updatedTier ->
                    onDraftChange(
                        draft.copy(
                            tiers = draft.tiers.map {
                                if (it.key == tier.key) updatedTier else it
                            }
                        )
                    )
                },
            )
        }
    }
}

private fun pricingPriceFieldRows(fields: List<PricingPriceFieldSpec>): List<List<PricingPriceFieldSpec>> {
    val paired = fields.filterNot { it.key.startsWith("cache_write_") }
    val cacheWrite = fields.filter { it.key.startsWith("cache_write_") }
    return paired.chunked(2) + cacheWrite.map { listOf(it) }
}

@Composable
private fun PricingTierPriceFields(
    tier: PricingTierDraft,
    ttlColumns: List<PricingTtlDraft>,
    tierErrors: PricingTierErrors,
    onTierChange: (PricingTierDraft) -> Unit,
    modifier: Modifier = Modifier,
) {
    val inputLabel = stringResource(R.string.model_pricing_input)
    val outputLabel = stringResource(R.string.model_pricing_output)
    val cacheReadLabel = stringResource(R.string.model_pricing_cache_read)
    val cacheWriteLabel = stringResource(R.string.model_pricing_cache_write)

    val priceFields = buildList {
        add(
            PricingPriceFieldSpec(
                key = "input",
                label = inputLabel,
                value = tier.inputPrice,
                error = tierErrors.inputPrice,
                onValueChange = { value ->
                    onTierChange(tier.copy(inputPrice = value.take(24)))
                },
            )
        )
        add(
            PricingPriceFieldSpec(
                key = "output",
                label = outputLabel,
                value = tier.outputPrice,
                error = tierErrors.outputPrice,
                onValueChange = { value ->
                    onTierChange(tier.copy(outputPrice = value.take(24)))
                },
            )
        )
        add(
            PricingPriceFieldSpec(
                key = "cache_read",
                label = cacheReadLabel,
                value = tier.cacheReadPrice,
                error = tierErrors.cacheReadPrice,
                onValueChange = { value ->
                    onTierChange(tier.copy(cacheReadPrice = value.take(24)))
                },
            )
        )
        ttlColumns.forEach { column ->
            add(
                PricingPriceFieldSpec(
                    key = "cache_write_${column.key}",
                    label = "$cacheWriteLabel · ${formatTtlColumn(column.minutes)}",
                    value = tier.cacheWritePrices[column.key].orEmpty(),
                    error = tierErrors.cacheWritePrices[column.key],
                    onValueChange = { value ->
                        onTierChange(
                            tier.copy(
                                cacheWritePrices = tier.cacheWritePrices + (column.key to value.take(24))
                            )
                        )
                    },
                )
            )
        }
    }

    BoxWithConstraints(modifier.fillMaxWidth()) {
        val twoColumns = maxWidth >= PricingTwoColumnMinWidth
        if (twoColumns) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                pricingPriceFieldRows(priceFields).forEach { rowFields ->
                    key(rowFields.first().key) {
                        if (rowFields.size == 1) {
                            val field = rowFields.first()
                            PricingPriceField(
                                label = field.label,
                                value = field.value,
                                error = field.error,
                                onValueChange = field.onValueChange,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                rowFields.forEach { field ->
                                    key(field.key) {
                                        PricingPriceField(
                                            label = field.label,
                                            value = field.value,
                                            error = field.error,
                                            onValueChange = field.onValueChange,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                priceFields.forEach { field ->
                    key(field.key) {
                        PricingPriceField(
                            label = field.label,
                            value = field.value,
                            error = field.error,
                            onValueChange = field.onValueChange,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PricingTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    errorText: String?,
    keyboardType: KeyboardType,
    modifier: Modifier = Modifier,
    suffix: String? = null,
    placeholder: String? = null,
    textStyle: TextStyle? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        label = {
            Text(
                text = label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        placeholder = placeholder?.let { text -> { Text(text) } },
        suffix = suffix?.let { text -> { Text(text) } },
        singleLine = true,
        isError = errorText != null,
        supportingText = errorText?.let { error ->
            {
                Text(text = error)
            }
        },
        textStyle = textStyle ?: LocalTextStyle.current,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
    )
}

@Composable
private fun PricingPriceField(
    label: String,
    value: String,
    error: PriceInputError?,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val errorText = if (error != null) priceErrorText(error) else null
    PricingTextField(
        value = value,
        onValueChange = onValueChange,
        label = label,
        errorText = errorText,
        placeholder = "—",
        keyboardType = KeyboardType.Decimal,
        textStyle = MaterialTheme.typography.bodySmall,
        modifier = modifier,
    )
}

@Composable
private fun pricingTierLabelText(index: Int, tiers: List<PricingTierDraft>): String =
    when (pricingTierLabelKind(index, tiers)) {
        PricingTierLabelKind.STANDARD -> stringResource(R.string.model_pricing_tier_standard)
        PricingTierLabelKind.LONG_CONTEXT -> stringResource(R.string.model_pricing_tier_long_context)
        PricingTierLabelKind.NUMBERED -> stringResource(R.string.model_pricing_tier_number, index + 1)
    }

@Composable
private fun priceErrorText(error: PriceInputError): String = stringResource(
    when (error) {
        PriceInputError.NOT_A_NUMBER -> R.string.model_pricing_error_number
        PriceInputError.NEGATIVE -> R.string.model_pricing_error_negative
        PriceInputError.TOO_MANY_DECIMALS -> R.string.model_pricing_error_decimals
        PriceInputError.OUT_OF_RANGE -> R.string.model_pricing_error_price_max
    }
)

@Composable
private fun multiplierErrorText(error: MultiplierInputError): String = stringResource(
    when (error) {
        MultiplierInputError.BLANK,
        MultiplierInputError.NOT_A_NUMBER,
        -> R.string.model_pricing_error_number

        MultiplierInputError.MUST_BE_POSITIVE -> R.string.model_pricing_error_multiplier_positive
        MultiplierInputError.OUT_OF_RANGE -> R.string.model_pricing_error_multiplier_max
    }
)

@Composable
private fun ttlErrorText(error: TtlInputError): String = stringResource(
    when (error) {
        TtlInputError.BLANK -> R.string.model_pricing_error_ttl_blank
        TtlInputError.NOT_AN_INTEGER -> R.string.model_pricing_error_ttl_integer
        TtlInputError.MUST_BE_POSITIVE -> R.string.model_pricing_error_ttl_positive
        TtlInputError.OUT_OF_RANGE -> R.string.model_pricing_error_ttl_max
        TtlInputError.DUPLICATE -> R.string.model_pricing_error_ttl_duplicate
    }
)

@Composable
private fun tierLimitErrorText(error: TierLimitError): String = stringResource(
    when (error) {
        TierLimitError.REQUIRED -> R.string.model_pricing_error_limit_required
        TierLimitError.NOT_AN_INTEGER -> R.string.model_pricing_error_limit_integer
        TierLimitError.MUST_BE_POSITIVE -> R.string.model_pricing_error_limit_positive
        TierLimitError.OUT_OF_RANGE -> R.string.model_pricing_error_limit_range
        TierLimitError.MUST_INCREASE -> R.string.model_pricing_error_limit_increase
    }
)
