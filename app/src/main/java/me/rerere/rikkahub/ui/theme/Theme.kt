package me.rerere.rikkahub.ui.theme

import androidx.compose.runtime.remember
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import kotlinx.serialization.Serializable
import me.rerere.rikkahub.ui.hooks.rememberCurrentColorMode
import me.rerere.rikkahub.ui.hooks.rememberUserSettingsState
import me.rerere.rikkahub.utils.getActivity

private val ExtendLightColors = lightExtendColors()
private val ExtendDarkColors = darkExtendColors()
val LocalExtendColors = compositionLocalOf { ExtendLightColors }

val LocalDarkMode = compositionLocalOf { false }

val LocalThemeComponentOptions = compositionLocalOf { ThemeComponentOptions() }

val LocalThemeShapeOptions = compositionLocalOf { ThemeShapeOptions() }

internal val StudioComposerShape = RoundedCornerShape(24.dp)
internal val StudioControlShape = RoundedCornerShape(18.dp)

@Serializable
enum class ColorMode {
    SYSTEM,
    LIGHT,
    DARK
}

internal fun resolveThemeDarkMode(
    systemOptions: ThemeSystemOptions?,
    colorMode: ColorMode,
    systemInDark: Boolean,
): Boolean = when (systemOptions?.colorMode) {
    "light" -> false
    "dark" -> true
    else -> when (colorMode) {
        ColorMode.SYSTEM -> systemInDark
        ColorMode.LIGHT -> false
        ColorMode.DARK -> true
    }
}

@Composable
fun RikkahubTheme(
    colorMode: ColorMode = rememberCurrentColorMode(),
    content: @Composable () -> Unit
) {
    val settings by rememberUserSettingsState()
    val theme = rememberSelectedTheme(settings.themeId, settings.customThemes)
    val systemOptions = theme.effectiveSystemOptions()
    val darkTheme = resolveThemeDarkMode(systemOptions, colorMode, isSystemInDarkTheme())
    val colorScheme = theme.getColorScheme(darkTheme)
    val extendColors = theme.getExtendColors(darkTheme)
    val typographyOptions = theme.effectiveTypographyOptions()
    val shapeOptions = theme.effectiveShapeOptions()
    val componentOptions = theme.effectiveComponentOptions()
    val typography = remember(typographyOptions) { buildThemeTypography(typographyOptions) }
    val shapes = remember(shapeOptions) { shapeOptions.toShapes() }

    // 更新状态栏图标颜色
    val view = LocalView.current
    val activity = view.context.getActivity()
    // 浮窗可能使用 Application Context，没有可更新系统栏的 Activity。
    if (!view.isInEditMode && activity != null) {
        DisposableEffect(view, activity, darkTheme) {
            val window = activity.window
            val controller = WindowCompat.getInsetsController(window, view)
            val previousLightStatusBars = controller.isAppearanceLightStatusBars
            val previousLightNavigationBars = controller.isAppearanceLightNavigationBars
            controller.apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
            onDispose {
                // 嵌套主题（如终端的深色主题）退出时恢复原有系统栏图标颜色。
                controller.isAppearanceLightStatusBars = previousLightStatusBars
                controller.isAppearanceLightNavigationBars = previousLightNavigationBars
            }
        }
    }

    CompositionLocalProvider(
        LocalDarkMode provides darkTheme,
        LocalExtendColors provides extendColors,
        LocalThemeComponentOptions provides componentOptions,
        LocalThemeShapeOptions provides shapeOptions,
        LocalOverscrollFactory provides null,
    ) {
        MaterialExpressiveTheme(
            colorScheme = colorScheme,
            typography = typography,
            shapes = shapes,
            content = content,
            motionScheme = MotionScheme.standard()
        )
    }
}

val MaterialTheme.extendColors
    @Composable
    @ReadOnlyComposable
    get() = LocalExtendColors.current

val MaterialTheme.themeComponents
    @Composable
    @ReadOnlyComposable
    get() = LocalThemeComponentOptions.current

@Composable
fun ThemeButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val palette = LocalThemeComponentOptions.current.buttonPalette(MaterialTheme.colorScheme)
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = MaterialTheme.shapes.medium,
        colors = ButtonDefaults.buttonColors(
            containerColor = palette.container,
            contentColor = palette.content,
        ),
        border = palette.border?.let { BorderStroke(1.dp, it) },
        content = content,
    )
}
