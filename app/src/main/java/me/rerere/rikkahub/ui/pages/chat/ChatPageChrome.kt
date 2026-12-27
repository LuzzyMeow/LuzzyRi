package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.Role
import me.rerere.rikkahub.data.datastore.DisplaySetting
import me.rerere.rikkahub.ui.components.ui.readingGlass
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.DrawerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.PermanentNavigationDrawer
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Menu03
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.ui.theme.ChatFontProvider
import me.rerere.rikkahub.utils.plus

/** A single optical surface shared by the conversation and the game. */
@Composable
fun ChatPageTopBar(
    settings: Settings,
    hazeState: HazeState,
    showCapsuleBackground: Boolean,
    bigScreen: Boolean,
    drawerState: DrawerState,
    title: String,
    subtitle: String?,
    onTitleClick: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    val palette = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(24.dp)
    val panel = palette.surfaceContainerLow
    Box(
        Modifier.fillMaxWidth()
            .background(if (showCapsuleBackground) palette.surface else Color.Transparent)
            .windowInsetsPadding(TopAppBarDefaults.windowInsets)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.widthIn(max = 760.dp).fillMaxWidth()) {
            // An HTML panel is a separate view. Keep the entire bar opaque as content passes under it.
            val back = Modifier.matchParentSize().clip(shape)
            Box(
                if (showCapsuleBackground) back.background(panel)
                else back.readingGlass(hazeState, settings.displaySetting, panel, shape)
            )
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!bigScreen) {
                    IconButton(onClick = { scope.launch { drawerState.open() } }) {
                        Icon(HugeIcons.Menu03, stringResource(R.string.studio_sidebar_open), tint = palette.primary)
                    }
                }
                val identity = if (onTitleClick == null) Modifier else Modifier
                    .clip(MaterialTheme.shapes.medium)
                    .clickable(role = Role.Button, onClick = onTitleClick)
                Column(
                    modifier = Modifier.weight(1f).then(identity).heightIn(min = 48.dp)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        title, style = MaterialTheme.typography.titleMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            subtitle, style = MaterialTheme.typography.labelMedium,
                            color = palette.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, content = actions)
            }
        }
    }
}

/**
 * 自适应抽屉壳层：大屏固定展开，手机端使用模态抽屉。
 */
@Composable
fun ChatAdaptiveDrawerScaffold(
    bigScreen: Boolean,
    drawerState: DrawerState,
    hazeState: HazeState,
    display: DisplaySetting,
    drawerContent: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    if (bigScreen) {
        PermanentNavigationDrawer(drawerContent = drawerContent, content = content)
    } else {
        ModalNavigationDrawer(
            drawerState = drawerState,
            drawerContent = {
                CompositionLocalProvider(LocalDrawerBackdrop provides DrawerBackdrop(hazeState, display)) {
                    drawerContent()
                }
            },
            content = content,
        )
    }
}

/**
 * Chat 页与 TRPG 游戏页共用的消息列表容器：同一套聊天字体、内边距、消息间距、顶部渐隐与 haze 源。
 */
@Composable
fun ChatMessageListContainer(
    settings: Settings,
    innerPadding: PaddingValues,
    listState: LazyListState,
    hazeState: HazeState,
    modifier: Modifier = Modifier,
    content: LazyListScope.() -> Unit,
) {
    ChatFontProvider(displaySetting = settings.displaySetting) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp) + PaddingValues(
                top = innerPadding.calculateTopPadding(),
                bottom = 24.dp + innerPadding.calculateBottomPadding(),
            ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp),
            modifier = modifier
                .fillMaxSize()
                .topFadingEdge(innerPadding.calculateTopPadding() + 24.dp)
                .hazeSource(state = hazeState),
            content = content,
        )
    }
}
