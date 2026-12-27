package me.rerere.rikkahub.ui.pages.setting

import me.rerere.rikkahub.ui.components.ui.StudioDestination
import androidx.compose.material3.HorizontalDivider
import me.rerere.rikkahub.ui.components.ui.ReadingHeader
import me.rerere.rikkahub.ui.components.ui.ReadingScaffold
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Internet
import me.rerere.hugeicons.stroke.Notification01
import me.rerere.hugeicons.stroke.PaintBoard
import me.rerere.hugeicons.stroke.Settings03
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.utils.plus

@Composable
fun SettingPreferencesPage() {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val navController = LocalNavController.current

    ReadingScaffold(
        topBar = {
            ReadingHeader(
                translucent = true,
                title = {
                    Text(stringResource(R.string.setting_page_preferences))
                },
                navigationIcon = {
                    BackButton()
                },
                scrollBehavior = scrollBehavior,
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.surface
    ) { contentPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding + PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            item("SettingPreferencesNotification") {
                StudioDestination(
                    HugeIcons.Notification01,
                    stringResource(R.string.setting_page_preferences_notification),
                    stringResource(R.string.setting_page_preferences_notification_desc),
                    onClick = { navController.navigate(Screen.SettingPreferencesNotification) },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            item("SettingPreferencesGeneral") {
                StudioDestination(
                    HugeIcons.Settings03,
                    stringResource(R.string.setting_page_preferences_general),
                    stringResource(R.string.setting_page_preferences_general_desc),
                    onClick = { navController.navigate(Screen.SettingPreferencesGeneral) },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            item("SettingPreferencesUI") {
                StudioDestination(
                    HugeIcons.PaintBoard,
                    stringResource(R.string.setting_page_preferences_ui),
                    stringResource(R.string.setting_page_preferences_ui_desc),
                    onClick = { navController.navigate(Screen.SettingPreferencesUI) },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            item("SettingPreferencesNetwork") {
                StudioDestination(
                    HugeIcons.Internet,
                    stringResource(R.string.setting_page_preferences_network),
                    stringResource(R.string.setting_page_preferences_network_desc),
                    onClick = { navController.navigate(Screen.SettingPreferencesNetwork) },
                )
            }
        }
    }
}
