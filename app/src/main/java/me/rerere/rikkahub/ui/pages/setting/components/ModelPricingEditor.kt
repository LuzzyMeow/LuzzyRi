package me.rerere.rikkahub.ui.pages.setting.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.ai.provider.ModelPriceConfig
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.rikkahub.R
import kotlin.uuid.Uuid

private val PricingTierColumnWidth = 148.dp
private val PricingPriceColumnWidth = 112.dp
private val PricingTtlColumnWidth = 156.dp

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
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = stringResource(R.string.model_pricing_title),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = stringResource(R.string.model_pricing_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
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

            if (currentDraft != null && errors != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    OutlinedTextField(
                        value = currentDraft.multiplier,
                        onValueChange = { value ->
                            applyDraft(currentDraft.copy(multiplier = value.take(16)))
                        },
                        modifier = Modifier.weight(1f),
                        label = { Text(stringResource(R.string.model_pricing_multiplier)) },
                        suffix = { Text("x") },
                        singleLine = true,
                        isError = errors.multiplier != null,
                        supportingText = errors.multiplier?.let { error ->
                            {
                                Text(
                                    text = multiplierErrorText(error),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    )
                    OutlinedTextField(
                        value = currentDraft.fallbackTtl,
                        onValueChange = { value ->
                            applyDraft(currentDraft.copy(fallbackTtl = value.take(10)))
                        },
                        modifier = Modifier.weight(1f),
                        label = { Text(stringResource(R.string.model_pricing_fallback_ttl)) },
                        suffix = { Text(stringResource(R.string.model_pricing_minutes_suffix)) },
                        singleLine = true,
                        isError = errors.fallbackTtl != null,
                        supportingText = errors.fallbackTtl?.let { error ->
                            {
                                Text(
                                    text = ttlErrorText(error),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                }

                Text(
                    text = stringResource(R.string.model_pricing_unit),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                    ),
                ) {
                    Column(
                        modifier = Modifier
                            .horizontalScroll(rememberScrollState())
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.model_pricing_tier),
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier
                                    .width(PricingTierColumnWidth)
                                    .padding(top = 4.dp),
                            )
                            BoxedHeader(
                                text = stringResource(R.string.model_pricing_input),
                                width = PricingPriceColumnWidth,
                            )
                            BoxedHeader(
                                text = stringResource(R.string.model_pricing_output),
                                width = PricingPriceColumnWidth,
                            )
                            BoxedHeader(
                                text = stringResource(R.string.model_pricing_cache_read),
                                width = PricingPriceColumnWidth,
                            )
                            currentDraft.ttlColumns.forEach { column ->
                                key(column.key) {
                                    Column(modifier = Modifier.width(PricingTtlColumnWidth)) {
                                        Text(
                                            text = stringResource(R.string.model_pricing_cache_write),
                                            style = MaterialTheme.typography.labelMedium,
                                        )
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Row(
                                            verticalAlignment = Alignment.Top,
                                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            OutlinedTextField(
                                                value = column.minutes,
                                                onValueChange = { value ->
                                                    val columns = currentDraft.ttlColumns.map {
                                                        if (it.key == column.key) {
                                                            it.copy(minutes = value.take(10))
                                                        } else {
                                                            it
                                                        }
                                                    }
                                                    applyDraft(currentDraft.copy(ttlColumns = columns))
                                                },
                                                modifier = Modifier.weight(1f),
                                                suffix = {
                                                    Text(stringResource(R.string.model_pricing_minutes_suffix))
                                                },
                                                singleLine = true,
                                                isError = errors.ttlColumns[column.key] != null,
                                                supportingText = errors.ttlColumns[column.key]?.let { error ->
                                                    {
                                                        Text(
                                                            text = ttlErrorText(error),
                                                            maxLines = 2,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                    }
                                                },
                                                textStyle = MaterialTheme.typography.bodySmall,
                                                keyboardOptions = KeyboardOptions(
                                                    keyboardType = KeyboardType.Number,
                                                ),
                                            )
                                            IconButton(
                                                onClick = {
                                                    applyDraft(
                                                        currentDraft.removeTtlColumn(column.key)
                                                    )
                                                },
                                                modifier = Modifier.size(32.dp),
                                            ) {
                                                Icon(
                                                    imageVector = HugeIcons.Delete01,
                                                    contentDescription = stringResource(
                                                        R.string.model_pricing_delete_ttl
                                                    ),
                                                    modifier = Modifier.size(16.dp),
                                                )
                                            }
                                        }
                                        Text(
                                            text = formatTtlColumn(column.minutes),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(top = 2.dp),
                                        )
                                    }
                                }
                            }
                        }

                        currentDraft.tiers.forEachIndexed { index, tier ->
                            key(tier.key) {
                                val tierErrors = errors.tiers.getOrNull(index) ?: PricingTierErrors()
                                Row(
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Column(modifier = Modifier.width(PricingTierColumnWidth)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = pricingTierLabelText(
                                                    index = index,
                                                    tiers = currentDraft.tiers,
                                                ),
                                                style = MaterialTheme.typography.labelMedium,
                                                modifier = Modifier.weight(1f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (currentDraft.tiers.size > 1) {
                                                IconButton(
                                                    onClick = { applyDraft(currentDraft.removeTier(index)) },
                                                    modifier = Modifier.size(28.dp),
                                                ) {
                                                    Icon(
                                                        imageVector = HugeIcons.Delete01,
                                                        contentDescription = stringResource(
                                                            R.string.model_pricing_delete_tier
                                                        ),
                                                        modifier = Modifier.size(15.dp),
                                                    )
                                                }
                                            }
                                        }
                                        OutlinedTextField(
                                            value = tier.maxInputTokens,
                                            onValueChange = { value ->
                                                applyDraft(
                                                    currentDraft.copy(
                                                        tiers = currentDraft.tiers.map {
                                                            if (it.key == tier.key) {
                                                                it.copy(maxInputTokens = value.take(12))
                                                            } else {
                                                                it
                                                            }
                                                        }
                                                    )
                                                )
                                            },
                                            modifier = Modifier.fillMaxWidth(),
                                            label = { Text(stringResource(R.string.model_pricing_input_limit)) },
                                            placeholder = {
                                                Text(stringResource(R.string.model_pricing_unlimited))
                                            },
                                            singleLine = true,
                                            isError = tierErrors.maxInputTokens != null,
                                            supportingText = tierErrors.maxInputTokens?.let { error ->
                                                {
                                                    Text(
                                                        text = tierLimitErrorText(error),
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            },
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        )
                                    }
                                    PricingPriceField(
                                        value = tier.inputPrice,
                                        error = tierErrors.inputPrice,
                                        width = PricingPriceColumnWidth,
                                        onValueChange = { value ->
                                            applyDraft(
                                                currentDraft.copy(
                                                    tiers = currentDraft.tiers.map {
                                                        if (it.key == tier.key) {
                                                            it.copy(inputPrice = value.take(24))
                                                        } else {
                                                            it
                                                        }
                                                    }
                                                )
                                            )
                                        },
                                    )
                                    PricingPriceField(
                                        value = tier.outputPrice,
                                        error = tierErrors.outputPrice,
                                        width = PricingPriceColumnWidth,
                                        onValueChange = { value ->
                                            applyDraft(
                                                currentDraft.copy(
                                                    tiers = currentDraft.tiers.map {
                                                        if (it.key == tier.key) {
                                                            it.copy(outputPrice = value.take(24))
                                                        } else {
                                                            it
                                                        }
                                                    }
                                                )
                                            )
                                        },
                                    )
                                    PricingPriceField(
                                        value = tier.cacheReadPrice,
                                        error = tierErrors.cacheReadPrice,
                                        width = PricingPriceColumnWidth,
                                        onValueChange = { value ->
                                            applyDraft(
                                                currentDraft.copy(
                                                    tiers = currentDraft.tiers.map {
                                                        if (it.key == tier.key) {
                                                            it.copy(cacheReadPrice = value.take(24))
                                                        } else {
                                                            it
                                                        }
                                                    }
                                                )
                                            )
                                        },
                                    )
                                    currentDraft.ttlColumns.forEach { column ->
                                        key(column.key) {
                                            PricingPriceField(
                                                value = tier.cacheWritePrices[column.key].orEmpty(),
                                                error = tierErrors.cacheWritePrices[column.key],
                                                width = PricingTtlColumnWidth,
                                                onValueChange = { value ->
                                                    applyDraft(
                                                        currentDraft.copy(
                                                            tiers = currentDraft.tiers.map {
                                                                if (it.key == tier.key) {
                                                                    it.copy(
                                                                        cacheWritePrices = it.cacheWritePrices +
                                                                            (column.key to value.take(24)),
                                                                    )
                                                                } else {
                                                                    it
                                                                }
                                                            }
                                                        )
                                                    )
                                                },
                                            )
                                        }
                                    }
                                }
                            }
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
private fun BoxedHeader(
    text: String,
    width: androidx.compose.ui.unit.Dp,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        modifier = Modifier
            .width(width)
            .padding(top = 4.dp),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun PricingPriceField(
    value: String,
    error: PriceInputError?,
    width: androidx.compose.ui.unit.Dp,
    onValueChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.width(width),
        placeholder = { Text("—") },
        singleLine = true,
        isError = error != null,
        supportingText = error?.let {
            {
                Text(
                    text = priceErrorText(it),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        textStyle = MaterialTheme.typography.bodySmall,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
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
