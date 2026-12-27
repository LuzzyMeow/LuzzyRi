package me.rerere.rikkahub.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import me.rerere.rikkahub.ui.theme.presets.LuzzyThemePreset
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingPaletteTest {
    private fun contrast(a: Color, b: Color): Float {
        val first = a.luminance()
        val second = b.luminance()
        return (maxOf(first, second) + 0.05f) / (minOf(first, second) + 0.05f)
    }

    @Test
    fun textAndActionsRemainReadableOnBothSolidFallbacks() {
        for (dark in listOf(false, true)) {
            val scheme = LuzzyThemePreset.getColorScheme(dark)
            val extended = LuzzyThemePreset.getExtendColors(dark)
            with(scheme) {
                val pairs = listOf(
                    onPrimary to primary, onPrimaryContainer to primaryContainer,
                    onSecondary to secondary, onSecondaryContainer to secondaryContainer,
                    onTertiary to tertiary, onTertiaryContainer to tertiaryContainer,
                    onError to error, onErrorContainer to errorContainer,
                )
                val ink = listOf(onSurface, onSurfaceVariant, primary, error, extended.success, extended.warning)
                val paper = listOf(surface, surfaceContainerLow, surfaceContainerLowest)
                for ((fg, bg) in pairs + paper.flatMap { bg -> ink.map { it to bg } }) {
                    assertTrue("dark=$dark foreground=$fg background=$bg", contrast(fg, bg) >= 4.5f)
                }
                assertTrue(contrast(outline, surface) >= 3f)
            }
        }
    }
}
