package me.rerere.rikkahub.ui.components.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.TwoRowsTopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import me.rerere.rikkahub.ui.hooks.rememberUserSettingsState

/** Opt in only on library screens. Editors, password fields and external views use solid chrome. */
@Composable
internal fun ReadingScaffold(
    modifier: Modifier = Modifier,
    topBar: @Composable () -> Unit,
    bottomBar: @Composable () -> Unit = {},
    snackbarHost: @Composable () -> Unit = {},
    floatingActionButton: @Composable () -> Unit = {},
    containerColor: Color = MaterialTheme.colorScheme.surface,
    content: @Composable (PaddingValues) -> Unit,
) {
    val settings by rememberUserSettingsState()
    val display = settings.displaySetting
    val haze = rememberHazeState()
    val sample = display.enableBlurEffect && Build.VERSION.SDK_INT >= 31 && LocalView.current.isHardwareAccelerated
    Scaffold(
        modifier = modifier,
        topBar = {
            Box(Modifier.fillMaxWidth()) {
                val pane = Modifier.matchParentSize()
                Box(
                    if (sample) pane.readingGlass(haze, display, containerColor, RoundedCornerShape(0.dp), diffuse = true)
                    else pane.background(containerColor)
                )
                topBar()
            }
        },
        bottomBar = bottomBar,
        floatingActionButton = floatingActionButton,
        snackbarHost = snackbarHost,
        containerColor = containerColor,
    ) { padding ->
        Box(Modifier.fillMaxSize().then(if (sample) Modifier.hazeSource(haze) else Modifier)) {
            content(padding)
        }
    }
}

/** Library titles collapse into a single navigation line. Editors keep the action bar pinned. */
@Composable
internal fun ReadingHeader(
    title: @Composable () -> Unit,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    subtitle: (@Composable () -> Unit)? = null,
    scrollBehavior: TopAppBarScrollBehavior? = null,
    expanded: Boolean = true,
    translucent: Boolean = false,
) {
    val base = if (translucent) Color.Transparent else MaterialTheme.colorScheme.surface
    val colors = TopAppBarDefaults.topAppBarColors(
        containerColor = base,
        scrolledContainerColor = base,
        navigationIconContentColor = MaterialTheme.colorScheme.primary,
        actionIconContentColor = MaterialTheme.colorScheme.primary,
    )
    Column(Modifier.fillMaxWidth().background(base)) {
        if (expanded) {
            TwoRowsTopAppBar(
                title = { open ->
                    Column(Modifier.semantics { heading() }) {
                        if (open) {
                            Box(
                                Modifier.padding(bottom = 7.dp).width(28.dp).height(3.dp)
                                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp))
                            )
                        }
                        ProvideTextStyle(
                            if (open) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleMedium,
                            title,
                        )
                    }
                },
                subtitle = if (subtitle == null) null else { _ -> subtitle() },
                navigationIcon = navigationIcon,
                actions = actions,
                colors = colors,
                scrollBehavior = scrollBehavior,
                expandedHeight = if (subtitle == null) 138.dp else 162.dp,
            )
        } else {
            CenterAlignedTopAppBar(
                title = {
                    Box(Modifier.semantics { heading() }, contentAlignment = Alignment.Center) {
                        ProvideTextStyle(MaterialTheme.typography.titleMedium, title)
                    }
                },
                navigationIcon = navigationIcon,
                actions = actions,
                colors = colors,
                scrollBehavior = scrollBehavior,
            )
        }
        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 20.dp),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.64f),
        )
    }
}
