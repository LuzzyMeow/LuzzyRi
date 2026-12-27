package me.rerere.rikkahub.ui.components.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.blur.material3.Material3
import dev.chrisbanes.haze.glass.GlassDefaults
import dev.chrisbanes.haze.glass.GlassStyle
import dev.chrisbanes.haze.glass.GlassStyleScope
import dev.chrisbanes.haze.glass.OpticalSizeValue
import dev.chrisbanes.haze.glass.hazeGlass
import dev.chrisbanes.haze.glass.material3.material3
import me.rerere.rikkahub.data.datastore.BackgroundEffectType
import me.rerere.rikkahub.data.datastore.DisplaySetting
import me.rerere.rikkahub.ui.theme.LocalDarkMode

/** Only the backdrop samples the source. Render text and controls as siblings above it. */
@Composable
internal fun Modifier.readingGlass(
    hazeState: HazeState,
    displaySetting: DisplaySetting,
    containerColor: Color,
    shape: RoundedCornerShape,
    diffuse: Boolean = false,
): Modifier {
    val dark = LocalDarkMode.current
    val view = LocalView.current
    if (!displaySetting.enableBlurEffect || !view.isHardwareAccelerated || Build.VERSION.SDK_INT < 31) {
        return background(containerColor, shape)
    }
    val input = remember(hazeState) { HazeInput.Sources(hazeState) }
    val frost = diffuse || displaySetting.backgroundEffectType == BackgroundEffectType.BLUR ||
        Build.VERSION.SDK_INT < 33
    val pane = if (frost) {
        hazeBlur(
            input = input,
            style = HazeBlurStyle.Material3 { blurRadius(if (diffuse) 28.dp else 20.dp) },
        ).background(containerColor.copy(alpha = if (diffuse) 0.76f else 0.58f), shape)
    } else {
        val base = GlassStyle.material3(
            containerColor = containerColor,
            tint = containerColor.copy(alpha = if (dark) 0.42f else 0.38f),
        )
        val style = remember(base, dark, shape) {
            base.then {
                appearanceResponse(dark)
                optics {
                    copy(
                        blurRadius = OpticalSizeValue.Fixed(17.dp),
                        depth = OpticalSizeValue.Fixed(0.72f),
                    )
                }
                shape(shape)
            }
        }
        hazeGlass(input = input, style = style)
    }
    if (diffuse) return pane
    val edge = remember(dark) {
        Brush.linearGradient(
            listOf(
                Color.White.copy(alpha = if (dark) 0.36f else 0.92f),
                Color.White.copy(alpha = 0.08f),
                Color.Black.copy(alpha = if (dark) 0.28f else 0.10f),
                Color.White.copy(alpha = if (dark) 0.20f else 0.68f),
            )
        )
    }
    return pane.border(1.dp, edge, shape)
}

// Haze 按系统夜间模式选玻璃的明暗预设，应用内单独设置主题时会选错（深色主题下被提亮发白），
// 所以按应用主题显式写入。深色数值对应库里 internal 的 GlassStyle.regularDark。
private fun GlassStyleScope.appearanceResponse(dark: Boolean) {
    if (dark) {
        specularIntensity(0.38f)
        edgeShadow(Color.Black.copy(alpha = 0.32f))
        ambientResponse(0.08f)
        contrast(0.08f)
        whitePoint(-0.22f)
        chromaMultiplier(1.1f)
    } else {
        specularIntensity(GlassDefaults.specularIntensity)
        edgeShadow(GlassDefaults.edgeShadow)
        ambientResponse(GlassDefaults.ambientResponse)
        contrast(GlassDefaults.contrast)
        whitePoint(GlassDefaults.whitePoint)
        chromaMultiplier(GlassDefaults.chromaMultiplier)
    }
}
