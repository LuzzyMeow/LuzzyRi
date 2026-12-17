package me.rerere.rikkahub.ui.theme.presets

import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import me.rerere.rikkahub.R
import me.rerere.rikkahub.ui.theme.PresetTheme

const val LUZZY_THEME_ID = "luzzy"

/**
 * LuzzyRi 默认主题：暖灰底色、蓝灰主色，豆沙与青绿作点缀。
 * 字体仍由 Typography 提供，不在此处覆盖。
 */
val LuzzyThemePreset = PresetTheme(
    id = LUZZY_THEME_ID,
    name = { Text(stringResource(R.string.luzzy_theme)) },
    standardLight = lightColorScheme(
        primary = Color(0xFF405C70),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFDAE7EF),
        onPrimaryContainer = Color(0xFF183446),
        inversePrimary = Color(0xFFB6CFDF),
        secondary = Color(0xFF895663),
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFF4DFE2),
        onSecondaryContainer = Color(0xFF482530),
        tertiary = Color(0xFF346B61),
        onTertiary = Color.White,
        tertiaryContainer = Color(0xFFD5EDE5),
        onTertiaryContainer = Color(0xFF133B33),
        background = Color(0xFFF7F6F3),
        onBackground = Color(0xFF242628),
        surface = Color(0xFFF7F6F3),
        onSurface = Color(0xFF242628),
        surfaceTint = Color(0xFF405C70),
        surfaceVariant = Color(0xFFEAE8E3),
        onSurfaceVariant = Color(0xFF585953),
        surfaceDim = Color(0xFFDCDAD4),
        surfaceBright = Color(0xFFFFFEF9),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFFFFDF9),
        surfaceContainer = Color(0xFFF0EEE9),
        surfaceContainerHigh = Color(0xFFE9E7E1),
        surfaceContainerHighest = Color(0xFFE2E0DA),
        inverseSurface = Color(0xFF303234),
        inverseOnSurface = Color(0xFFF6F4EF),
        outline = Color(0xFF797A75),
        outlineVariant = Color(0xFFD7D4CC),
    ),
    standardDark = darkColorScheme(
        primary = Color(0xFFB1CFE2),
        onPrimary = Color(0xFF102F41),
        primaryContainer = Color(0xFF304D60),
        onPrimaryContainer = Color(0xFFD6EAF8),
        inversePrimary = Color(0xFF405C70),
        secondary = Color(0xFFEAB6C0),
        onSecondary = Color(0xFF4B232E),
        secondaryContainer = Color(0xFF673B47),
        onSecondaryContainer = Color(0xFFFFDBE2),
        tertiary = Color(0xFFA0D4C5),
        onTertiary = Color(0xFF05392F),
        tertiaryContainer = Color(0xFF224F44),
        onTertiaryContainer = Color(0xFFC0F1E2),
        background = Color(0xFF17191E),
        onBackground = Color(0xFFEEEBE5),
        surface = Color(0xFF1B1C1E),
        onSurface = Color(0xFFEEEBE5),
        surfaceTint = Color(0xFFB1CFE2),
        surfaceVariant = Color(0xFF313234),
        onSurfaceVariant = Color(0xFFC7C5BE),
        surfaceDim = Color(0xFF151619),
        surfaceBright = Color(0xFF38393A),
        surfaceContainerLowest = Color(0xFF131417),
        surfaceContainerLow = Color(0xFF202123),
        surfaceContainer = Color(0xFF27282A),
        surfaceContainerHigh = Color(0xFF303133),
        surfaceContainerHighest = Color(0xFF393A3C),
        inverseSurface = Color(0xFFEEEBE5),
        inverseOnSurface = Color(0xFF2D2E30),
        outline = Color(0xFF95948F),
        outlineVariant = Color(0xFF474845),
    ),
)
