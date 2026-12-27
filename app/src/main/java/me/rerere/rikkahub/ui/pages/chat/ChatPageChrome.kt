package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.animation.animateColorAsState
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
import androidx.compose.material3.TopAppBar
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
import me.rerere.rikkahub.ui.components.ai.ChatTopBarCapsule
import me.rerere.rikkahub.ui.theme.ChatFontProvider
import me.rerere.rikkahub.utils.plus

/**
 * Chat 页与 TRPG 游戏页共用的聊天顶栏：左侧抽屉按钮、标题/副标题、右侧浮动胶囊操作区。
 * 背景随列表滚动出现，保证两处的顶栏视觉和交互一致。
 */
@OptIn(ExperimentalMaterial3Api::class)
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
    val topBarContainerColor by animateColorAsState(
        targetValue = if (showCapsuleBackground) MaterialTheme.colorScheme.surface else Color.Transparent,
        label = "ChatTopBarContainerColor",
    )

    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(containerColor = topBarContainerColor),
        navigationIcon = {
            if (!bigScreen) {
                ChatTopBarCapsule(
                    hazeState = hazeState,
                    displaySetting = settings.displaySetting,
                    showBackground = showCapsuleBackground,
                    modifier = Modifier.padding(start = 8.dp, end = 4.dp),
                ) {
                    IconButton(onClick = { scope.launch { drawerState.open() } }) {
                        Icon(HugeIcons.Menu03, stringResource(R.string.studio_sidebar_open))
                    }
                }
            }
        },
        title = {
            val titleContent: @Composable () -> Unit = {
                Column {
                    Text(
                        text = title,
                        maxLines = 1,
                        style = MaterialTheme.typography.titleMedium,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            overflow = TextOverflow.Ellipsis,
                            maxLines = 1,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
            if (onTitleClick != null) {
                Surface(onClick = onTitleClick, color = Color.Transparent) {
                    titleContent()
                }
            } else {
                titleContent()
            }
        },
        actions = {
            ChatTopBarCapsule(
                hazeState = hazeState,
                displaySetting = settings.displaySetting,
                showBackground = showCapsuleBackground,
                modifier = Modifier.padding(start = 4.dp, end = 8.dp),
            ) {
                actions()
            }
        },
    )
}

/**
 * 自适应抽屉壳层：大屏固定展开，手机端使用模态抽屉。
 */
@Composable
fun ChatAdaptiveDrawerScaffold(
    bigScreen: Boolean,
    drawerState: DrawerState,
    drawerContent: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    if (bigScreen) {
        PermanentNavigationDrawer(drawerContent = drawerContent, content = content)
    } else {
        ModalNavigationDrawer(
            drawerState = drawerState,
            drawerContent = drawerContent,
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
            contentPadding = PaddingValues(16.dp) + PaddingValues(
                top = innerPadding.calculateTopPadding(),
                bottom = 32.dp + innerPadding.calculateBottomPadding(),
            ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = modifier
                .fillMaxSize()
                .topFadingEdge(innerPadding.calculateTopPadding() + 24.dp)
                .hazeSource(state = hazeState),
            content = content,
        )
    }
}
