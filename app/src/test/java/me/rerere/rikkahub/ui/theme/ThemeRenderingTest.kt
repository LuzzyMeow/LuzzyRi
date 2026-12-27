package me.rerere.rikkahub.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.components.ui.resolveCardGroupThemeTokens
import me.rerere.rikkahub.ui.theme.presets.LuzzyThemePreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeRenderingTest {
    @Test
    fun `custom theme resolves color scheme pure black high contrast and status colors`() {
        val theme = CustomTheme(
            id = "render",
            name = "Render",
            primaryColorArgb = 0xFF405C70L,
            secondaryColorArgb = 0xFF895663L,
            tertiaryColorArgb = 0xFF346B61L,
            lightColors = mapOf(
                "surface" to 0xFFF7F6F3L,
                "onSurface" to 0xFF242628L,
                "success" to 0xFF112233L,
                "warning" to 0xFF445566L,
                "info" to 0xFF778899L,
            ),
            darkColors = mapOf(
                "surface" to 0xFF101010L,
                "onSurface" to 0xFFF0F0F0L,
                "success" to 0xFFAABBCCL,
            ),
            system = ThemeSystemOptions(
                colorMode = "dark",
                pureBlackDark = true,
                highContrast = true,
            ),
        )

        val light = theme.generateColorScheme(dark = false)
        val dark = theme.generateColorScheme(dark = true)

        assertEquals(Color(0xFFF7F6F3), light.surface)
        assertEquals(Color(0xFF242628), light.onSurface)
        assertEquals(Color.Black, dark.background)
        assertEquals(Color.Black, dark.surface)
        assertEquals(Color.Black, dark.surfaceDim)
        assertEquals(Color.Black, dark.surfaceContainerLowest)

        val withoutHighContrast = theme.copy(system = theme.system.copy(highContrast = false))
        val normalLight = withoutHighContrast.generateColorScheme(dark = false)
        val highContrastLight = theme.generateColorScheme(dark = false)
        assertNotEquals(
            "high_contrast must reach DynamicScheme contrast level",
            normalLight,
            highContrastLight,
        )

        val lightExtend = theme.extendColors(dark = false, base = lightExtendColors())
        assertEquals(Color(0xFF112233), lightExtend.success)
        assertEquals(Color(0xFF445566), lightExtend.warning)
        assertEquals(Color(0xFF778899), lightExtend.info)
        val darkExtend = theme.extendColors(dark = true, base = darkExtendColors())
        assertEquals(Color(0xFFAABBCC), darkExtend.success)

        val preset = requireNotNull(findThemeById(theme.id, listOf(theme)))
        assertEquals(theme.system, preset.effectiveSystemOptions())
        assertEquals(theme.components, preset.effectiveComponentOptions())
        assertEquals(theme.typography, preset.typographyOptions)
        assertEquals(theme.shapes, preset.shapeOptions)
        assertEquals(
            theme.generateColorScheme(false).primary,
            preset.standardLight.primary,
        )
        assertEquals(
            theme.generateColorScheme(true).primary,
            preset.standardDark.primary,
        )
        assertEquals(Color(0xFF112233), preset.getExtendColors(false).success)
        assertEquals(Color(0xFFAABBCC), preset.getExtendColors(true).success)
    }

    @Test
    fun `shape options produce actual rounded corners`() {
        val shapes = ThemeShapeOptions(
            extraSmallDp = 1f,
            smallDp = 2f,
            mediumDp = 3f,
            largeDp = 18f,
            extraLargeDp = 24f,
        ).toShapes()

        val density = Density(density = 1f)
        val size = Size(100f, 100f)
        val large = shapes.large.createOutline(size, LayoutDirection.Ltr, density) as Outline.Rounded
        val small = shapes.small.createOutline(size, LayoutDirection.Ltr, density) as Outline.Rounded

        assertEquals(18f, large.roundRect.topLeftCornerRadius.x, 0.01f)
        assertEquals(18f, large.roundRect.bottomRightCornerRadius.x, 0.01f)
        assertEquals(2f, small.roundRect.topLeftCornerRadius.y, 0.01f)
    }

    @Test
    fun `typography options scale font family size and line height`() {
        val base = Typography
        val built = buildThemeTypography(
            ThemeTypographyOptions(
                fontFamily = "serif",
                fontSizeScale = 1.25f,
                lineHeightScale = 1.5f,
            ),
            base = base,
        )

        assertEquals(FontFamily.Serif, built.bodyMedium.fontFamily)
        assertEquals(base.bodyMedium.fontSize.value * 1.25f, built.bodyMedium.fontSize.value, 0.01f)
        assertEquals(base.bodyMedium.lineHeight.value * 1.5f, built.bodyMedium.lineHeight.value, 0.01f)
        assertEquals(base.titleLarge.fontSize.value * 1.25f, built.titleLarge.fontSize.value, 0.01f)

        val default = buildThemeTypography(ThemeTypographyOptions(), base = base)
        assertEquals(
            "default keeps the app typography font family instead of resetting to system default",
            base.bodyMedium.fontFamily,
            default.bodyMedium.fontFamily,
        )
        val mono = buildThemeTypography(ThemeTypographyOptions(fontFamily = "monospace"), base = base)
        assertEquals(FontFamily.Monospace, mono.labelLarge.fontFamily)
        val alibaba = buildThemeTypography(ThemeTypographyOptions(fontFamily = "alibaba"), base = base)
        assertEquals(AlibabaPuHuiTi, alibaba.bodyLarge.fontFamily)
    }

    @Test
    fun `component options reach CardGroup theme tokens and button palette`() {
        val scheme = lightColorScheme()

        val elevated = ThemeComponentOptions(
            spacingScale = 1.5f,
            shadowElevationDp = 6f,
            cardStyle = "elevated",
            buttonStyle = "filled",
        )
        val elevatedTokens = resolveCardGroupThemeTokens(
            components = elevated,
            shapes = ThemeShapeOptions(largeDp = 21f),
            scheme = scheme,
        )
        assertEquals(scheme.surfaceContainerLow, elevatedTokens.cardColor)
        assertEquals(6f, elevatedTokens.shadowElevation.value, 0.001f)
        assertNull(elevatedTokens.cardBorder)
        assertEquals(1.5f, elevatedTokens.spacingScale, 0.001f)
        assertEquals(21f, elevatedTokens.corner.value, 0.001f)
        assertEquals(scheme.primary, elevatedTokens.buttonPalette.container)
        assertEquals(scheme.onPrimary, elevatedTokens.buttonPalette.content)
        assertEquals(ThemeCardStyle.ELEVATED, elevated.resolvedCardStyle())
        assertEquals(ThemeButtonStyle.FILLED, elevated.resolvedButtonStyle())
        assertEquals(18f, elevated.resolveSpacing(12f), 0.001f)

        val outlined = ThemeComponentOptions(
            shadowElevationDp = 12f,
            cardStyle = "outlined",
            buttonStyle = "outlined",
        )
        val outlinedTokens = resolveCardGroupThemeTokens(
            components = outlined,
            shapes = ThemeShapeOptions(),
            scheme = scheme,
        )
        assertEquals(scheme.surfaceContainerLowest, outlinedTokens.cardColor)
        assertEquals(0f, outlinedTokens.shadowElevation.value, 0.001f)
        assertNotNull(outlinedTokens.cardBorder)
        assertEquals(Color.Transparent, outlinedTokens.buttonPalette.container)
        assertEquals(scheme.primary, outlinedTokens.buttonPalette.content)
        assertEquals(scheme.outline, outlinedTokens.buttonPalette.border)
        assertEquals(ThemeCardStyle.OUTLINED, outlined.resolvedCardStyle())
        assertEquals(ThemeButtonStyle.OUTLINED, outlined.resolvedButtonStyle())

        val filled = ThemeComponentOptions(
            cardStyle = "filled",
            buttonStyle = "tonal",
        )
        val filledTokens = resolveCardGroupThemeTokens(
            components = filled,
            shapes = ThemeShapeOptions(),
            scheme = darkColorScheme(),
        )
        assertEquals(darkColorScheme().surfaceContainerHigh, filledTokens.cardColor)
        assertEquals(0f, filledTokens.shadowElevation.value, 0.001f)
        assertNull(filledTokens.cardBorder)
        assertEquals(darkColorScheme().secondaryContainer, filledTokens.buttonPalette.container)
        assertEquals(darkColorScheme().onSecondaryContainer, filledTokens.buttonPalette.content)

        val text = ThemeComponentOptions(buttonStyle = "text")
        val textPalette = text.buttonPalette(scheme)
        assertEquals(Color.Transparent, textPalette.container)
        assertEquals(scheme.primary, textPalette.content)
        assertNull(textPalette.border)
    }

    @Test
    fun `theme system color mode and dark mode resolution reach RikkahubTheme input`() {
        assertFalse(
            resolveThemeDarkMode(
                ThemeSystemOptions(colorMode = "light"),
                colorMode = ColorMode.DARK,
                systemInDark = true,
            )
        )
        assertTrue(
            resolveThemeDarkMode(
                ThemeSystemOptions(colorMode = "dark"),
                colorMode = ColorMode.LIGHT,
                systemInDark = false,
            )
        )
        assertTrue(
            resolveThemeDarkMode(
                ThemeSystemOptions(colorMode = "system"),
                colorMode = ColorMode.SYSTEM,
                systemInDark = true,
            )
        )
        assertFalse(
            resolveThemeDarkMode(
                ThemeSystemOptions(colorMode = "system"),
                colorMode = ColorMode.LIGHT,
                systemInDark = true,
            )
        )
        assertTrue(
            resolveThemeDarkMode(
                ThemeSystemOptions(colorMode = "system"),
                colorMode = ColorMode.DARK,
                systemInDark = false,
            )
        )

        // Keep serialized custom-theme defaults separate from the built-in reading theme.
        assertEquals(2f, ThemeComponentOptions().shadowElevationDp, 0.001f)
        assertEquals(17f, ThemeShapeOptions().largeDp, 0.001f)
        assertEquals(ThemeComponentOptions(shadowElevationDp = 0f), LuzzyThemePreset.effectiveComponentOptions())
        assertEquals(ThemeShapeOptions(6f, 11f, 16f, 22f, 30f), LuzzyThemePreset.effectiveShapeOptions())
        assertEquals(ThemeSystemOptions(), LuzzyThemePreset.effectiveSystemOptions())
        assertEquals(ThemeTypographyOptions(), LuzzyThemePreset.effectiveTypographyOptions())
        assertEquals(22f, LuzzyThemePreset.effectiveShapeOptions().toShapes().large.let { shape ->
            val outline = shape.createOutline(
                Size(100f, 100f),
                LayoutDirection.Ltr,
                Density(density = 1f),
            ) as Outline.Rounded
            outline.roundRect.topLeftCornerRadius.x
        }, 0.01f)
        assertEquals(22.dp.value, LuzzyThemePreset.effectiveShapeOptions().largeDp, 0.001f)
    }
}
