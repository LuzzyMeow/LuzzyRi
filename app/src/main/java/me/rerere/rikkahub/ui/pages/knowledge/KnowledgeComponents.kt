package me.rerere.rikkahub.ui.pages.knowledge

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Book02
import me.rerere.hugeicons.stroke.FileEdit
import me.rerere.hugeicons.stroke.File01
import me.rerere.hugeicons.stroke.Folder01
import me.rerere.hugeicons.stroke.Link01

/**
 * 知识库的可复用小部件（`docs/knowledge-base-ui.md` §3.2 / §5）。
 *
 * 全部只用 `MaterialTheme.colorScheme.*`，不出现任何 `Color(0x...)`，也不写深色分支
 * （Luzzy 暖灰主题已给出 light/dark 两套 ColorScheme）。
 */

/** 状态徽标：颜色角色 → 主题色。状态与文案的映射在 [knowledgeStatusStyle]（纯函数，可单测）。 */
@Composable
fun KnowledgeStatusBadge(
    style: KnowledgeStatusStyle,
    modifier: Modifier = Modifier,
) {
    val (container, content) = when (style.role) {
        KnowledgeStatusRole.NEUTRAL ->
            MaterialTheme.colorScheme.surfaceContainerHighest to MaterialTheme.colorScheme.onSurfaceVariant

        KnowledgeStatusRole.ACTIVE ->
            MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer

        KnowledgeStatusRole.SUCCESS ->
            MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer

        KnowledgeStatusRole.ERROR ->
            MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
    }

    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = container,
        contentColor = content,
    ) {
        Text(
            text = stringResource(style.labelRes),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

/** 条目类型图标：`file → File01`、`note → FileEdit`、`url → Link01`、`directory → Folder01`。 */
fun knowledgeItemIcon(type: String?): ImageVector = when (type) {
    me.rerere.rikkahub.data.db.entity.KnowledgeItemEntity.TYPE_NOTE -> HugeIcons.FileEdit
    me.rerere.rikkahub.data.db.entity.KnowledgeItemEntity.TYPE_URL -> HugeIcons.Link01
    me.rerere.rikkahub.data.db.entity.KnowledgeItemEntity.TYPE_DIRECTORY -> HugeIcons.Folder01
    else -> HugeIcons.File01
}

/** 条目行的类型头像。 */
@Composable
fun KnowledgeItemAvatar(
    type: String?,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(36.dp)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = knowledgeItemIcon(type),
            contentDescription = stringResource(knowledgeItemTypeLabelRes(type)),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

/** 空态：库为空 / 目录为空 / 无搜索结果共用（§3.2）。 */
@Composable
fun KnowledgeEmptyState(
    title: String,
    description: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    ) {
        Icon(
            imageVector = HugeIcons.Book02,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(48.dp),
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        Text(
            text = description,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * 面包屑：库名 > 目录 A > 目录 B，点击任一项回退到该级。
 *
 * 超宽时横向滚动而不是换行（§6.3）——换行会挤压列表空间。
 */
@Composable
fun KnowledgeBreadcrumb(
    baseName: String,
    stack: List<KnowledgeDirRef>,
    onNavigate: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val crumbs = knowledgeBreadcrumb(baseName, stack)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        crumbs.forEachIndexed { index, label ->
            val isLast = index == crumbs.lastIndex
            Surface(
                onClick = { if (!isLast) onNavigate(index) },
                shape = MaterialTheme.shapes.small,
                color = if (isLast) {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow
                },
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isLast) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
            if (!isLast) {
                Text(
                    text = "/",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** 库级索引进度条上方的说明行：阶段名 + done/total + 取消。 */
@Composable
fun KnowledgeIndexProgressRow(
    phaseLabel: String,
    doneItems: Int,
    totalItems: Int,
    onCancel: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(
                me.rerere.rikkahub.R.string.knowledge_detail_index_running,
                phaseLabel,
                doneItems,
                totalItems,
            ),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (onCancel != null) {
            Surface(
                onClick = onCancel,
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Text(
                    text = stringResource(me.rerere.rikkahub.R.string.knowledge_detail_cancel_index),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
    }
}

/** 行内「第 i/n 块」这类轻量文字标签。 */
@Composable
fun KnowledgeInlineLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        modifier = modifier,
    )
}

/** 图标 + 文字的紧凑行，给参数摘要用。 */
@Composable
fun KnowledgeIconLabelRow(
    icon: ImageVector,
    text: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

/** 占位宽度，避免布局里到处写 `Spacer(Modifier.width(4.dp))` 时漏 import。 */
@Composable
fun KnowledgeGap(width: Int) {
    androidx.compose.foundation.layout.Spacer(Modifier.width(width.dp))
}
