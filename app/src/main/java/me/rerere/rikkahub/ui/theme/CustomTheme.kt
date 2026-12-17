package me.rerere.rikkahub.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import dynamiccolor.ColorSpec
import dynamiccolor.ColorSpecs
import dynamiccolor.DynamicScheme
import dynamiccolor.Variant
import hct.Hct
import kotlinx.serialization.Serializable
import me.rerere.material3.toColorScheme
import palettes.TonalPalette
import kotlin.uuid.Uuid

@Serializable
data class ThemeShapeOptions(
    val extraSmallDp: Float = 5f,
    val smallDp: Float = 9f,
    val mediumDp: Float = 13f,
    val largeDp: Float = 17f,
    val extraLargeDp: Float = 23f,
) {
    fun toShapes(): Shapes = Shapes(
        extraSmall = RoundedCornerShape(extraSmallDp.coerceIn(0f, 64f).dp),
        small = RoundedCornerShape(smallDp.coerceIn(0f, 64f).dp),
        medium = RoundedCornerShape(mediumDp.coerceIn(0f, 64f).dp),
        large = RoundedCornerShape(largeDp.coerceIn(0f, 64f).dp),
        extraLarge = RoundedCornerShape(extraLargeDp.coerceIn(0f, 64f).dp),
    )
}

@Serializable
data class ThemeTypographyOptions(
    val fontFamily: String = "default",
    val fontSizeScale: Float = 1f,
    val lineHeightScale: Float = 1f,
)

@Serializable
data class ThemeComponentOptions(
    val spacingScale: Float = 1f,
    val shadowElevationDp: Float = 2f,
    val cardStyle: String = "elevated",
    val buttonStyle: String = "filled",
)

@Serializable
data class ThemeSystemOptions(
    val colorMode: String = "system",
    val pureBlackDark: Boolean = false,
    val highContrast: Boolean = false,
)

@Serializable
data class ThemeRevision(
    val id: String = Uuid.random().toString(),
    val themeId: String,
    val createdAt: Long = System.currentTimeMillis(),
    val reason: String = "",
    val theme: CustomTheme,
)

@Serializable
data class CustomTheme(
    val id: String = Uuid.random().toString(),
    val name: String = "",
    val primaryColorArgb: Long = 0xFF6750A4,
    val secondaryColorArgb: Long? = null,
    val tertiaryColorArgb: Long? = null,
    val lightColors: Map<String, Long> = emptyMap(),
    val darkColors: Map<String, Long> = emptyMap(),
    val typography: ThemeTypographyOptions = ThemeTypographyOptions(),
    val shapes: ThemeShapeOptions = ThemeShapeOptions(),
    val components: ThemeComponentOptions = ThemeComponentOptions(),
    val system: ThemeSystemOptions = ThemeSystemOptions(),
    val version: String = "1.0",
    val updatedAt: Long = 0L,
    val revision: Long = 0L,
) {
    fun generateColorScheme(dark: Boolean): ColorScheme {
        return generateDynamicColorScheme(dark)
    }

    /**
     * DynamicScheme's generated surface containers can change between successive calculations
     * even for an immutable theme. Keep the semantic primary/secondary/tertiary palettes dynamic
     * while making container colors deterministic for rendered themes and configuration previews.
     */
    private fun generateDynamicColorScheme(dark: Boolean): ColorScheme {
        val sourceHct = Hct.fromInt(primaryColorArgb.toInt())
        val specVersion = ColorSpec.SpecVersion.SPEC_2025
        val platform = DynamicScheme.DEFAULT_PLATFORM
        val contrastLevel = if (system.highContrast) 1.0 else 0.0
        val colorSpec = ColorSpecs.get(specVersion)

        val primaryPalette = colorSpec.getPrimaryPalette(
            Variant.TONAL_SPOT, sourceHct, dark, platform, contrastLevel,
        )
        val secondaryPalette = if (secondaryColorArgb != null) {
            TonalPalette.fromInt(secondaryColorArgb.toInt())
        } else {
            colorSpec.getSecondaryPalette(
                Variant.TONAL_SPOT, sourceHct, dark, platform, contrastLevel,
            )
        }
        val tertiaryPalette = if (tertiaryColorArgb != null) {
            TonalPalette.fromInt(tertiaryColorArgb.toInt())
        } else {
            colorSpec.getTertiaryPalette(
                Variant.TONAL_SPOT, sourceHct, dark, platform, contrastLevel,
            )
        }

        val scheme = DynamicScheme(
            sourceHct,
            Variant.TONAL_SPOT,
            dark,
            contrastLevel,
            platform,
            specVersion,
            primaryPalette,
            secondaryPalette,
            tertiaryPalette,
            colorSpec.getNeutralPalette(
                Variant.TONAL_SPOT, sourceHct, dark, platform, contrastLevel,
            ),
            colorSpec.getNeutralVariantPalette(
                Variant.TONAL_SPOT, sourceHct, dark, platform, contrastLevel,
            ),
            colorSpec.getErrorPalette(
                Variant.TONAL_SPOT, sourceHct, dark, platform, contrastLevel,
            ),
        ).toColorScheme()
        var resolved = applyColorOverrides(scheme, if (dark) darkColors else lightColors)
        if (dark && system.pureBlackDark) {
            resolved = resolved.copy(
                background = Color.Black,
                surface = Color.Black,
                surfaceDim = Color.Black,
                surfaceContainerLowest = Color.Black,
            )
        }
        return resolved.copy(
            surfaceBright = resolved.surfaceBright.quantized(),
            surfaceDim = resolved.surfaceDim.quantized(),
            surfaceContainer = resolved.surfaceContainer.quantized(),
            surfaceContainerHigh = resolved.surfaceContainerHigh.quantized(),
            surfaceContainerHighest = resolved.surfaceContainerHighest.quantized(),
            surfaceContainerLow = resolved.surfaceContainerLow.quantized(),
            surfaceContainerLowest = resolved.surfaceContainerLowest.quantized(),
        )
    }

    fun extendColors(dark: Boolean, base: ExtendColors): ExtendColors {
        val overrides = if (dark) darkColors else lightColors
        return base.copy(
            success = overrides["success"]?.let(::Color) ?: base.success,
            warning = overrides["warning"]?.let(::Color) ?: base.warning,
            info = overrides["info"]?.let(::Color) ?: base.info,
        )
    }
}

internal const val THEME_REVISION_PER_THEME_LIMIT = 100
internal const val THEME_REVISION_GLOBAL_LIMIT = 2000

internal fun normalizeThemeRevisions(revisions: List<ThemeRevision>): List<ThemeRevision> {
    val unique = revisions.asReversed().distinctBy { it.id }.asReversed()
    val retainedIds = unique
        .groupBy { it.themeId }
        .values
        .flatMap { group -> group.takeLast(THEME_REVISION_PER_THEME_LIMIT).map { it.id } }
        .toSet()
    return unique
        .filter { it.id in retainedIds }
        .takeLast(THEME_REVISION_GLOBAL_LIMIT)
}

private fun Color.quantized(): Color {
    fun channel(value: Float): Float =
        (kotlin.math.round(value.coerceIn(0f, 1f) * 255f) / 255f)
    return Color(
        red = channel(red),
        green = channel(green),
        blue = channel(blue),
        alpha = channel(alpha),
    )
}

internal enum class ThemeCardStyle {
    ELEVATED,
    OUTLINED,
    FILLED,
}

internal enum class ThemeButtonStyle {
    FILLED,
    TONAL,
    OUTLINED,
    TEXT,
}

internal data class ThemeButtonPalette(
    val container: Color,
    val content: Color,
    val border: Color?,
)

internal fun ThemeComponentOptions.resolvedCardStyle(): ThemeCardStyle = when (cardStyle) {
    "outlined" -> ThemeCardStyle.OUTLINED
    "filled" -> ThemeCardStyle.FILLED
    else -> ThemeCardStyle.ELEVATED
}

internal fun ThemeComponentOptions.resolvedButtonStyle(): ThemeButtonStyle = when (buttonStyle) {
    "tonal" -> ThemeButtonStyle.TONAL
    "outlined" -> ThemeButtonStyle.OUTLINED
    "text" -> ThemeButtonStyle.TEXT
    else -> ThemeButtonStyle.FILLED
}

private fun Float.safeScale(min: Float, max: Float, fallback: Float): Float =
    if (isFinite()) coerceIn(min, max) else fallback

internal fun ThemeComponentOptions.resolveSpacing(base: Dp): Dp =
    (base.value * spacingScale.safeScale(0.5f, 2f, 1f)).dp

internal fun ThemeComponentOptions.resolveSpacing(base: Float): Float =
    base * spacingScale.safeScale(0.5f, 2f, 1f)

internal fun ThemeComponentOptions.resolveShadowElevationDp(): Float =
    if (resolvedCardStyle() == ThemeCardStyle.ELEVATED) {
        shadowElevationDp.safeScale(0f, 24f, 0f)
    } else {
        0f
    }

internal fun ThemeComponentOptions.cardContainerColor(scheme: ColorScheme): Color = when (resolvedCardStyle()) {
    ThemeCardStyle.ELEVATED -> scheme.surfaceContainerLow
    ThemeCardStyle.OUTLINED -> scheme.surfaceContainerLowest
    ThemeCardStyle.FILLED -> scheme.surfaceContainerHigh
}

internal fun ThemeComponentOptions.cardBorderColor(scheme: ColorScheme): Color? =
    if (resolvedCardStyle() == ThemeCardStyle.OUTLINED) scheme.outlineVariant else null

internal fun ThemeComponentOptions.buttonPalette(scheme: ColorScheme): ThemeButtonPalette = when (resolvedButtonStyle()) {
    ThemeButtonStyle.FILLED -> ThemeButtonPalette(
        container = scheme.primary,
        content = scheme.onPrimary,
        border = null,
    )

    ThemeButtonStyle.TONAL -> ThemeButtonPalette(
        container = scheme.secondaryContainer,
        content = scheme.onSecondaryContainer,
        border = null,
    )

    ThemeButtonStyle.OUTLINED -> ThemeButtonPalette(
        container = Color.Transparent,
        content = scheme.primary,
        border = scheme.outline,
    )

    ThemeButtonStyle.TEXT -> ThemeButtonPalette(
        container = Color.Transparent,
        content = scheme.primary,
        border = null,
    )
}

internal val THEME_COLOR_KEYS: Set<String> = setOf(
    "primary", "onPrimary", "primaryContainer", "onPrimaryContainer", "inversePrimary",
    "secondary", "onSecondary", "secondaryContainer", "onSecondaryContainer",
    "tertiary", "onTertiary", "tertiaryContainer", "onTertiaryContainer",
    "background", "onBackground", "surface", "onSurface", "surfaceTint", "surfaceVariant",
    "onSurfaceVariant", "surfaceDim", "surfaceBright", "surfaceContainerLowest",
    "surfaceContainerLow", "surfaceContainer", "surfaceContainerHigh", "surfaceContainerHighest",
    "inverseSurface", "inverseOnSurface", "outline", "outlineVariant",
    "error", "onError", "errorContainer", "onErrorContainer", "scrim",
    "success", "warning", "info", "divider", "border",
)

private fun applyColorOverrides(
    initial: ColorScheme,
    overrides: Map<String, Long>,
): ColorScheme {
    var scheme = initial
    fun ColorScheme.apply(key: String, update: ColorScheme.(Color) -> ColorScheme): ColorScheme =
        overrides[key]?.let { value -> update(Color(value)) } ?: this
    scheme = scheme.apply("primary") { copy(primary = it) }
    scheme = scheme.apply("onPrimary") { copy(onPrimary = it) }
    scheme = scheme.apply("primaryContainer") { copy(primaryContainer = it) }
    scheme = scheme.apply("onPrimaryContainer") { copy(onPrimaryContainer = it) }
    scheme = scheme.apply("inversePrimary") { copy(inversePrimary = it) }
    scheme = scheme.apply("secondary") { copy(secondary = it) }
    scheme = scheme.apply("onSecondary") { copy(onSecondary = it) }
    scheme = scheme.apply("secondaryContainer") { copy(secondaryContainer = it) }
    scheme = scheme.apply("onSecondaryContainer") { copy(onSecondaryContainer = it) }
    scheme = scheme.apply("tertiary") { copy(tertiary = it) }
    scheme = scheme.apply("onTertiary") { copy(onTertiary = it) }
    scheme = scheme.apply("tertiaryContainer") { copy(tertiaryContainer = it) }
    scheme = scheme.apply("onTertiaryContainer") { copy(onTertiaryContainer = it) }
    scheme = scheme.apply("background") { copy(background = it) }
    scheme = scheme.apply("onBackground") { copy(onBackground = it) }
    scheme = scheme.apply("surface") { copy(surface = it) }
    scheme = scheme.apply("onSurface") { copy(onSurface = it) }
    scheme = scheme.apply("surfaceTint") { copy(surfaceTint = it) }
    scheme = scheme.apply("surfaceVariant") { copy(surfaceVariant = it) }
    scheme = scheme.apply("onSurfaceVariant") { copy(onSurfaceVariant = it) }
    scheme = scheme.apply("surfaceDim") { copy(surfaceDim = it) }
    scheme = scheme.apply("surfaceBright") { copy(surfaceBright = it) }
    scheme = scheme.apply("surfaceContainerLowest") { copy(surfaceContainerLowest = it) }
    scheme = scheme.apply("surfaceContainerLow") { copy(surfaceContainerLow = it) }
    scheme = scheme.apply("surfaceContainer") { copy(surfaceContainer = it) }
    scheme = scheme.apply("surfaceContainerHigh") { copy(surfaceContainerHigh = it) }
    scheme = scheme.apply("surfaceContainerHighest") { copy(surfaceContainerHighest = it) }
    scheme = scheme.apply("inverseSurface") { copy(inverseSurface = it) }
    scheme = scheme.apply("inverseOnSurface") { copy(inverseOnSurface = it) }
    scheme = scheme.apply("outline") { copy(outline = it) }
    scheme = scheme.apply("outlineVariant") { copy(outlineVariant = it) }
    scheme = scheme.apply("error") { copy(error = it) }
    scheme = scheme.apply("onError") { copy(onError = it) }
    scheme = scheme.apply("errorContainer") { copy(errorContainer = it) }
    scheme = scheme.apply("onErrorContainer") { copy(onErrorContainer = it) }
    scheme = scheme.apply("scrim") { copy(scrim = it) }
    scheme = scheme.apply("divider") { copy(outlineVariant = it) }
    scheme = scheme.apply("border") { copy(outline = it) }
    return scheme
}

internal fun buildThemeTypography(
    options: ThemeTypographyOptions,
    base: Typography = Typography,
): Typography {
    val family: FontFamily? = when (options.fontFamily.lowercase()) {
        "serif" -> FontFamily.Serif
        "monospace" -> FontFamily.Monospace
        "alibaba" -> AlibabaPuHuiTi
        "default" -> null
        else -> null
    }
    val fontScale = options.fontSizeScale.safeScale(0.75f, 1.5f, 1f)
    val lineScale = options.lineHeightScale.safeScale(0.75f, 1.75f, 1f)
    fun TextStyle.scaled(): TextStyle = copy(
        fontFamily = family ?: this.fontFamily,
        fontSize = if (fontSize.isSpecified) fontSize * fontScale else fontSize,
        lineHeight = if (lineHeight.isSpecified) lineHeight * lineScale else lineHeight,
    )
    return base.copy(
        displayLarge = base.displayLarge.scaled(),
        displayMedium = base.displayMedium.scaled(),
        displaySmall = base.displaySmall.scaled(),
        headlineLarge = base.headlineLarge.scaled(),
        headlineMedium = base.headlineMedium.scaled(),
        headlineSmall = base.headlineSmall.scaled(),
        titleLarge = base.titleLarge.scaled(),
        titleMedium = base.titleMedium.scaled(),
        titleSmall = base.titleSmall.scaled(),
        bodyLarge = base.bodyLarge.scaled(),
        bodyMedium = base.bodyMedium.scaled(),
        bodySmall = base.bodySmall.scaled(),
        labelLarge = base.labelLarge.scaled(),
        labelMedium = base.labelMedium.scaled(),
        labelSmall = base.labelSmall.scaled(),
    )
}
