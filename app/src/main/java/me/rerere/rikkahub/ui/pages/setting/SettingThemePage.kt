package me.rerere.rikkahub.ui.pages.setting

import me.rerere.rikkahub.ui.theme.CustomTheme
import me.rerere.rikkahub.ui.theme.PresetTheme
import me.rerere.rikkahub.ui.theme.ThemeRevision
import me.rerere.rikkahub.ui.theme.normalizeThemeRevisions
import me.rerere.rikkahub.data.datastore.Settings
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import me.rerere.rikkahub.ui.components.ui.ReadingDialog
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import me.rerere.rikkahub.ui.components.ui.ReadingHeader
import me.rerere.rikkahub.ui.components.ui.ReadingScaffold
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.SmartPhone01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.hooks.rememberColorMode
import me.rerere.rikkahub.ui.theme.ColorMode
import me.rerere.rikkahub.ui.theme.presets.LuzzyThemePreset
import me.rerere.rikkahub.ui.theme.rememberSelectedTheme
import org.koin.androidx.compose.koinViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingThemePage(vm: SettingVM = koinViewModel()) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val active = rememberSelectedTheme(settings.themeId, settings.customThemes)
    val packages = remember(settings.customThemes) {
        settings.customThemes.filter { it.id.isNotBlank() && it.id != LuzzyThemePreset.id }.distinctBy { it.id }
    }
    var mode by rememberColorMode()
    val custom = packages.firstOrNull { it.id == active.id }
    var editing by remember { mutableStateOf<CustomTheme?>(null) }
    editing?.let { original ->
        ThemeAdjustments(
            original = original,
            current = custom,
            onDismiss = { editing = null },
            onSave = { name, scale ->
                vm.updateSettings { latest -> latest.editReadingTheme(original, name, scale) }
                editing = null
            },
        )
    }
    ReadingScaffold(
        topBar = {
            ReadingHeader(
                expanded = false,
                translucent = true,
                title = { Text(stringResource(R.string.setting_page_theme_setting)) },
                navigationIcon = { BackButton() },
            )
        },
        containerColor = MaterialTheme.colorScheme.surface,
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth(),
                contentPadding = PaddingValues(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text(
                            stringResource(R.string.reading_active_theme),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = custom?.name?.ifBlank { custom.id } ?: stringResource(R.string.luzzy_theme),
                                style = MaterialTheme.typography.headlineSmall,
                                modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                            if (custom != null) {
                                TextButton(onClick = { editing = custom }) {
                                    Text(stringResource(R.string.setting_theme_page_edit_theme))
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            for (option in listOf(ColorMode.LIGHT, ColorMode.DARK)) {
                                val dark = option == ColorMode.DARK
                                val selected = mode == option
                                Surface(
                                    selected = selected,
                                    onClick = { mode = option },
                                    modifier = Modifier.weight(1f).semantics { role = Role.RadioButton },
                                    shape = MaterialTheme.shapes.large,
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
                                        else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                ) {
                                    Column(Modifier.padding(8.dp)) {
                                        ThemePreview(active.getColorScheme(dark))
                                        Row(
                                            Modifier.padding(start = 6.dp, top = 12.dp, end = 6.dp, bottom = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                stringResource(if (dark) R.string.setting_page_color_mode_dark
                                                    else R.string.setting_page_color_mode_light),
                                                modifier = Modifier.weight(1f),
                                                style = MaterialTheme.typography.titleSmall,
                                            )
                                            RadioButton(selected = selected, onClick = null)
                                        }
                                    }
                                }
                            }
                        }
                        Surface(
                            selected = mode == ColorMode.SYSTEM,
                            onClick = { mode = ColorMode.SYSTEM },
                            modifier = Modifier.fillMaxWidth().semantics { role = Role.RadioButton },
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = MaterialTheme.shapes.large,
                        ) {
                            Row(
                                Modifier.padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(HugeIcons.SmartPhone01, null, tint = MaterialTheme.colorScheme.primary)
                                Text(stringResource(R.string.setting_page_color_mode_system), Modifier.weight(1f))
                                RadioButton(selected = mode == ColorMode.SYSTEM, onClick = null)
                            }
                        }
                    }
                }
                if (packages.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            text = stringResource(R.string.setting_page_theme_setting),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(top = 14.dp, start = 4.dp),
                        )
                    }
                    item {
                        ThemeChoice(
                            name = stringResource(R.string.luzzy_theme),
                            palette = LuzzyThemePreset,
                            selected = active.id == LuzzyThemePreset.id,
                            onClick = { vm.updateSettings { it.copy(themeId = LuzzyThemePreset.id) } },
                        )
                    }
                    items(packages, key = { it.id }) { theme ->
                        ThemeChoice(
                            name = theme.name.ifBlank { theme.id },
                            palette = rememberSelectedTheme(theme.id, packages),
                            selected = active.id == theme.id,
                            onClick = {
                                vm.updateSettings { latest ->
                                    if (latest.customThemes.any { it.id == theme.id }) latest.copy(themeId = theme.id)
                                    else latest
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ThemeChoice(name: String, palette: PresetTheme, selected: Boolean, onClick: () -> Unit) {
    Surface(
        selected = selected,
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = 88.dp).semantics { role = Role.RadioButton },
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.medium,
        border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
            else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                listOf(palette.standardLight, palette.standardDark).forEach { sample ->
                    Box(Modifier.size(28.dp).background(sample.surface, CircleShape), contentAlignment = Alignment.Center) {
                        Spacer(Modifier.size(16.dp).background(sample.primary, CircleShape))
                    }
                }
                Spacer(Modifier.weight(1f))
                RadioButton(selected = selected, onClick = null)
            }
            Text(
                text = name,
                modifier = Modifier.fillMaxWidth(),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall,
            )
        }
    }
}

@Composable
private fun ThemePreview(palette: ColorScheme) {
    Column(
        modifier = Modifier.fillMaxWidth().background(palette.background, MaterialTheme.shapes.medium)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Spacer(Modifier.size(17.dp).background(palette.secondary, CircleShape))
            Text("Aa", style = MaterialTheme.typography.titleMedium, color = palette.onSurface, maxLines = 1)
        }
        Spacer(Modifier.align(Alignment.End).fillMaxWidth(0.63f).height(22.dp)
            .background(palette.primaryContainer, RoundedCornerShape(10.dp, 10.dp, 2.dp, 10.dp)))
        Column(
            modifier = Modifier.fillMaxWidth(0.88f)
                .background(palette.surfaceContainerHigh, RoundedCornerShape(10.dp, 10.dp, 10.dp, 2.dp))
                .padding(9.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Spacer(Modifier.fillMaxWidth().height(3.dp).background(palette.onSurfaceVariant, CircleShape))
            Spacer(Modifier.fillMaxWidth(0.65f).height(3.dp).background(palette.onSurfaceVariant, CircleShape))
        }
        Box(Modifier.fillMaxWidth().background(palette.surfaceContainerLowest, CircleShape).padding(4.dp)) {
            Spacer(Modifier.align(Alignment.CenterEnd).size(16.dp).background(palette.primary, CircleShape))
        }
    }
}

internal fun Settings.editReadingTheme(original: CustomTheme, name: String, scale: Float): Settings {
    val clean = name.trim()
    if (original.id == LuzzyThemePreset.id || themeId != original.id ||
        customThemes.singleOrNull { it.id == original.id } != original ||
        clean.length !in 1..60 || scale !in 0.75f..1.5f
    ) return this
    if (clean == original.name && scale == original.typography.fontSizeScale) return this
    val edited = original.copy(
        name = clean, typography = original.typography.copy(fontSizeScale = scale),
        revision = original.revision + 1L, updatedAt = System.currentTimeMillis(),
    )
    val history = ThemeRevision(themeId = original.id, reason = "settings", theme = original)
    return copy(
        customThemes = customThemes.map { if (it.id == original.id) edited else it },
        themeRevisions = normalizeThemeRevisions(themeRevisions + history),
    )
}

@Composable
private fun ThemeAdjustments(
    original: CustomTheme,
    current: CustomTheme?,
    onDismiss: () -> Unit,
    onSave: (String, Float) -> Unit,
) {
    var name by remember(original) { mutableStateOf(original.name) }
    var scale by remember(original) { mutableStateOf(original.typography.fontSizeScale.coerceIn(.75f, 1.5f)) }
    val valid = name.trim().length in 1..60
    val typography = MaterialTheme.typography.bodyLarge
    ReadingDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.setting_theme_page_edit_theme)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it }, singleLine = true, isError = !valid,
                    label = { Text(stringResource(R.string.setting_theme_page_theme_name)) },
                    supportingText = { Text("${name.trim().length} / 60") },
                )
                Text(stringResource(R.string.setting_display_page_font_size_title) + " · ${(scale * 100).toInt()}%")
                Slider(value = scale, onValueChange = { scale = it }, valueRange = .75f..1.5f)
                val ratio = scale / original.typography.fontSizeScale.coerceIn(.75f, 1.5f)
                Text(stringResource(R.string.reading_sample), style = typography.copy(
                    fontSize = typography.fontSize * ratio, lineHeight = typography.lineHeight * ratio,
                ))
                if (current != original) Text(stringResource(R.string.reading_theme_stale), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(name, scale) }, enabled = valid && original == current) {
                Text(stringResource(R.string.common_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
