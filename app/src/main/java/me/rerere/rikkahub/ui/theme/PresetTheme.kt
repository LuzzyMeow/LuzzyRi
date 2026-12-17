package me.rerere.rikkahub.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import me.rerere.rikkahub.ui.theme.presets.LuzzyThemePreset

data class PresetTheme(
    val id: String,
    val name: @Composable () -> Unit,
    val standardLight: ColorScheme,
    val standardDark: ColorScheme,
) {
    fun getColorScheme(dark: Boolean): ColorScheme {
        return if (dark) standardDark else standardLight
    }
}

val PresetThemes by lazy { listOf(LuzzyThemePreset) }

fun findPresetTheme(id: String): PresetTheme {
    return PresetThemes.find { it.id == id } ?: LuzzyThemePreset
}

fun findThemeById(id: String, customThemes: List<CustomTheme>): PresetTheme? {
    PresetThemes.find { it.id == id }?.let { return it }
    val custom = customThemes.find { it.id == id && it.id.isNotBlank() } ?: return null
    return PresetTheme(
        id = custom.id,
        name = { androidx.compose.material3.Text(custom.name.ifBlank { custom.id }) },
        standardLight = custom.generateColorScheme(dark = false),
        standardDark = custom.generateColorScheme(dark = true),
    )
}

@Composable
fun rememberSelectedTheme(themeId: String, customThemes: List<CustomTheme>): PresetTheme {
    return remember(themeId, customThemes) {
        findThemeById(themeId, customThemes) ?: LuzzyThemePreset
    }
}
