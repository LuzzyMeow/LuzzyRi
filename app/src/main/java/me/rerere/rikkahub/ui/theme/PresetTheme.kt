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
    val extendLight: ExtendColors = lightExtendColors(),
    val extendDark: ExtendColors = darkExtendColors(),
    val typographyOptions: ThemeTypographyOptions? = ThemeTypographyOptions(),
    val shapeOptions: ThemeShapeOptions? = ThemeShapeOptions(),
    val componentOptions: ThemeComponentOptions? = ThemeComponentOptions(),
    val systemOptions: ThemeSystemOptions? = ThemeSystemOptions(),
) {
    fun getColorScheme(dark: Boolean): ColorScheme {
        return if (dark) standardDark else standardLight
    }

    fun getExtendColors(dark: Boolean): ExtendColors =
        if (dark) extendDark else extendLight
}

internal fun PresetTheme.effectiveTypographyOptions(): ThemeTypographyOptions =
    typographyOptions ?: ThemeTypographyOptions()

internal fun PresetTheme.effectiveShapeOptions(): ThemeShapeOptions =
    shapeOptions ?: ThemeShapeOptions()

internal fun PresetTheme.effectiveComponentOptions(): ThemeComponentOptions =
    componentOptions ?: ThemeComponentOptions()

internal fun PresetTheme.effectiveSystemOptions(): ThemeSystemOptions =
    systemOptions ?: ThemeSystemOptions()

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
        extendLight = custom.extendColors(false, lightExtendColors()),
        extendDark = custom.extendColors(true, darkExtendColors()),
        typographyOptions = custom.typography,
        shapeOptions = custom.shapes,
        componentOptions = custom.components,
        systemOptions = custom.system,
    )
}

@Composable
fun rememberSelectedTheme(themeId: String, customThemes: List<CustomTheme>): PresetTheme {
    return remember(themeId, customThemes) {
        findThemeById(themeId, customThemes) ?: LuzzyThemePreset
    }
}
