package me.rerere.rikkahub.ui.theme.presets

import me.rerere.rikkahub.ui.theme.ThemeComponentOptions
import me.rerere.rikkahub.ui.theme.ThemeShapeOptions
import me.rerere.rikkahub.ui.theme.lightExtendColors
import me.rerere.rikkahub.ui.theme.darkExtendColors
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import me.rerere.rikkahub.R
import me.rerere.rikkahub.ui.theme.PresetTheme

const val LUZZY_THEME_ID = "luzzy"

/**
 * LuzzyRi 默认主题：暖灰纸面、青绿操作色、陶土色强调与冷灰辅助色。
 * 字体仍由 Typography 提供，不在此处覆盖。
 */
val LuzzyThemePreset = PresetTheme(
    id = LUZZY_THEME_ID,
    name = { Text(stringResource(R.string.luzzy_theme)) },
    shapeOptions = ThemeShapeOptions(6f, 11f, 16f, 22f, 30f),
    componentOptions = ThemeComponentOptions(shadowElevationDp = 0f),
    extendLight = lightExtendColors().copy(
        success = Color(0xFF217346), warning = Color(0xFF875314), info = Color(0xFF27647C),
    ),
    extendDark = darkExtendColors().copy(
        success = Color(0xFF90DBA6), warning = Color(0xFFF2C283), info = Color(0xFF94CDE0),
    ),
    standardLight = lightColorScheme(
        primary = Color(0xFF006B62),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFCBEDE5),
        onPrimaryContainer = Color(0xFF103D37),
        inversePrimary = Color(0xFF76DCC9),
        secondary = Color(0xFF4A6169),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFDBE8ED),
        onSecondaryContainer = Color(0xFF1D3540),
        tertiary = Color(0xFF895037),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFFADFCF),
        onTertiaryContainer = Color(0xFF482611),
        background = Color(0xFFF6F5F0),
        onBackground = Color(0xFF191E21),
        surface = Color(0xFFF6F5F0),
        onSurface = Color(0xFF191E21),
        surfaceTint = Color(0xFF006B62),
        surfaceVariant = Color(0xFFE7EBE7),
        onSurfaceVariant = Color(0xFF545D62),
        surfaceDim = Color(0xFFDCDDD8),
        surfaceBright = Color(0xFFFFFEFA),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFFFFEFA),
        surfaceContainer = Color(0xFFEEEFEA),
        surfaceContainerHigh = Color(0xFFE7E9E4),
        surfaceContainerHighest = Color(0xFFDFE3DF),
        inverseSurface = Color(0xFF262F30),
        inverseOnSurface = Color(0xFFF6F5F0),
        outline = Color(0xFF6F7979),
        outlineVariant = Color(0xFFCCD3CE),
        error = Color(0xFFB4363F),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFDEDE),
        onErrorContainer = Color(0xFF641620),
    ),
    standardDark = darkColorScheme(
        primary = Color(0xFF76DCC9),
        onPrimary = Color(0xFF082A25),
        primaryContainer = Color(0xFF164A44),
        onPrimaryContainer = Color(0xFFC0F3E9),
        inversePrimary = Color(0xFF006B62),
        secondary = Color(0xFFB4CBD3),
        onSecondary = Color(0xFF162D35),
        secondaryContainer = Color(0xFF344951),
        onSecondaryContainer = Color(0xFFD7ECF4),
        tertiary = Color(0xFFEAB59B),
        onTertiary = Color(0xFF431F0D),
        tertiaryContainer = Color(0xFF613C29),
        onTertiaryContainer = Color(0xFFFFDFCB),
        background = Color(0xFF131719),
        onBackground = Color(0xFFEFF4EF),
        surface = Color(0xFF131719),
        onSurface = Color(0xFFEFF4EF),
        surfaceTint = Color(0xFF76DCC9),
        surfaceVariant = Color(0xFF303A3C),
        onSurfaceVariant = Color(0xFFADB8B8),
        surfaceDim = Color(0xFF101416),
        surfaceBright = Color(0xFF343B3F),
        surfaceContainerLowest = Color(0xFF101416),
        surfaceContainerLow = Color(0xFF20272A),
        surfaceContainer = Color(0xFF252D30),
        surfaceContainerHigh = Color(0xFF2D3639),
        surfaceContainerHighest = Color(0xFF364144),
        inverseSurface = Color(0xFFEFF4EF),
        inverseOnSurface = Color(0xFF20272A),
        outline = Color(0xFF919D9E),
        outlineVariant = Color(0xFF404C4D),
        error = Color(0xFFFF9696),
        onError = Color(0xFF48080F),
        errorContainer = Color(0xFF651E26),
        onErrorContainer = Color(0xFFFFDBDE),
    ),
)
