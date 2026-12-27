package me.rerere.rikkahub.ui.pages.chat

import me.rerere.rikkahub.ui.components.ui.PortraitFrame
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Brain02
import me.rerere.hugeicons.stroke.FolderCode
import me.rerere.hugeicons.stroke.TransactionHistory
import me.rerere.hugeicons.stroke.UserCircle
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantMemoryMode
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import me.rerere.rikkahub.ui.components.ui.UIAvatar
import me.rerere.rikkahub.ui.context.Navigator

@Composable
internal fun ChatStudioHome(
    navController: Navigator,
    assistant: Assistant,
    workspaceRepository: WorkspaceRepository,
    needsModelSetup: Boolean,
    onSwitchAssistant: () -> Unit,
    modifier: Modifier = Modifier,
    conversationOptions: @Composable () -> Unit = {},
) {
    val workspaces by remember(workspaceRepository) { workspaceRepository.listFlow() }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val boundWorkspace = workspaces.find { it.id == assistant.workspaceId?.toString() }
    val characterName = assistant.name.ifBlank { stringResource(R.string.assistant_page_default_assistant) }
    val switchLabel = stringResource(R.string.safe_mode_switch_assistant)
    val mode = stringResource(
        if (assistant.memoryMode == AssistantMemoryMode.RP) R.string.luzzy_memory_mode_rp
        else R.string.luzzy_memory_mode_normal,
    )
    val workspace = boundWorkspace?.name
        ?: pluralStringResource(R.plurals.studio_workspace_count, workspaces.size, workspaces.size)
    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val compact = maxHeight < 380.dp
        Column(
            modifier = Modifier
                .widthIn(max = 500.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Column(
                modifier = Modifier
                    .clip(MaterialTheme.shapes.large)
                    .clickable(role = Role.Button, onClickLabel = switchLabel, onClick = onSwitchAssistant)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                PortraitFrame(Modifier.size(if (compact) 76.dp else 116.dp)) {
                    UIAvatar(
                        name = characterName,
                        value = assistant.avatar,
                        modifier = Modifier.size(if (compact) 56.dp else 86.dp),
                        shape = RoundedCornerShape(36),
                    )
                }
                Spacer(Modifier.height(if (compact) 8.dp else 16.dp))
                Text(
                    text = characterName,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = switchLabel,
                    modifier = Modifier.padding(top = 4.dp),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (needsModelSetup) {
                Button(
                    onClick = { navController.navigate(Screen.SettingModels) },
                    modifier = Modifier.padding(top = 8.dp).heightIn(min = 48.dp),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Icon(HugeIcons.Brain02, null, modifier = Modifier.size(20.dp))
                    Text(stringResource(R.string.studio_model_setup), Modifier.padding(start = 8.dp))
                }
            }
            Spacer(Modifier.height(if (compact) 12.dp else 32.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HomeShortcut(HugeIcons.TransactionHistory, stringResource(R.string.history_page_title), Modifier.weight(1f)) {
                    navController.navigate(Screen.History)
                }
                HomeShortcut(HugeIcons.UserCircle, stringResource(R.string.studio_roles_library), Modifier.weight(1f)) {
                    navController.navigate(Screen.Assistant)
                }
                HomeShortcut(HugeIcons.FolderCode, stringResource(R.string.studio_work), Modifier.weight(1f)) {
                    navController.navigate(Screen.Workspaces)
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text(
                text = stringResource(R.string.studio_workspace_mode, mode, workspace),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                textAlign = TextAlign.Center,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(vertical = 12.dp),
            )
            conversationOptions()
        }
    }
}

@Composable
private fun HomeShortcut(icon: ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier = modifier
            .clip(MaterialTheme.shapes.medium)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}
