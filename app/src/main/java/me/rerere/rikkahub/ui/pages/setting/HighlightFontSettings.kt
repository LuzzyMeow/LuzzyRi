package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.DisplaySetting
import me.rerere.rikkahub.ui.components.richtext.resolveBracketHighlightColor
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.switchItem

@Composable
internal fun HighlightFontSettingsContent(
    displaySetting: DisplaySetting,
    onUpdate: (DisplaySetting) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        CardGroup {
            switchItem(
                checked = displaySetting.enableQuoteHighlight,
                onCheckedChange = { onUpdate(displaySetting.copy(enableQuoteHighlight = it)) },
                supportingContent = {
                    Text(stringResource(R.string.setting_display_page_enable_quote_highlight_desc))
                },
                headlineContent = {
                    Text(stringResource(R.string.setting_display_page_enable_quote_highlight_title))
                },
            )
        }
        BracketHighlightSettingsCard(displaySetting, onUpdate)
    }
}

@Composable
internal fun BracketHighlightSettingsCard(
    displaySetting: DisplaySetting,
    onUpdate: (DisplaySetting) -> Unit,
) {
    CardGroup(title = { Text(stringResource(R.string.luzzy_bracket_highlight_title)) }) {
        switchItem(
            checked = displaySetting.enableBracketHighlight,
            onCheckedChange = { onUpdate(displaySetting.copy(enableBracketHighlight = it)) },
            supportingContent = { Text(stringResource(R.string.luzzy_bracket_highlight_desc)) },
            headlineContent = { Text(stringResource(R.string.luzzy_bracket_highlight_enable)) },
        )
        if (displaySetting.enableBracketHighlight) {
            formItem(
                headlineContent = { Text(stringResource(R.string.luzzy_bracket_highlight_color_title)) },
                supportingContent = { Text(stringResource(R.string.luzzy_bracket_highlight_color_desc)) },
            ) {
                BracketColorSwatches(
                    selected = displaySetting.bracketHighlightColor?.let(::Color),
                    onSelect = { color ->
                        onUpdate(
                            displaySetting.copy(
                                bracketHighlightColor = color.toArgb().toLong() and 0xFFFFFFFFL,
                            ),
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun BracketColorSwatches(
    selected: Color?,
    onSelect: (Color) -> Unit,
) {
    val selectedArgb = selected?.toArgb()
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BRACKET_PRESET_COLORS.forEach { preset ->
                val isSelected = selectedArgb == preset.toArgb()
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clickable { onSelect(preset) },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(if (isSelected) 44.dp else 36.dp)
                            .clip(CircleShape)
                            .border(
                                width = if (isSelected) 2.dp else 1.dp,
                                color = if (isSelected) MaterialTheme.colorScheme.onSurface
                                else MaterialTheme.colorScheme.outlineVariant,
                                shape = CircleShape,
                            )
                            .padding(if (isSelected) 4.dp else 2.dp)
                            .clip(CircleShape)
                            .background(preset),
                    )
                }
            }
        }
        Text(
            text = "#%06X".format(resolveBracketHighlightColor(selected).toArgb() and 0xFFFFFF),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private val BRACKET_PRESET_COLORS = listOf(
    Color(0xFFF59E0B),
    Color(0xFFEF4444),
    Color(0xFFC084FC),
    Color(0xFF3B82F6),
    Color(0xFF34D399),
)
