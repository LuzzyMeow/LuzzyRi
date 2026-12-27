package me.rerere.rikkahub.ui.components.ui

import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.graphics.graphicsLayer
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowRight01

@Composable
fun StudioPageSurface(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .widthIn(max = 760.dp)
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        content = content,
    )
}

@Composable
fun StudioSectionHeading(title: String, modifier: Modifier = Modifier) {
    Text(
        text = title,
        modifier = modifier.padding(start = 4.dp, top = 8.dp, bottom = 4.dp).semantics { heading() },
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.onSurface,
    )
}

@Composable
fun StudioStatusPanel(
    title: String,
    description: String? = null,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = containerColor,
        contentColor = contentColor,
        shape = MaterialTheme.shapes.large,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            if (description != null) {
                Text(description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            }
            content?.invoke(this)
        }
    }
}

@Composable
fun StudioHeading(title: String, description: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineLarge,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = description,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun StudioMark(modifier: Modifier = Modifier) {
    val ink = MaterialTheme.colorScheme.onPrimaryContainer
    Surface(
        modifier = modifier.size(52.dp),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(28.dp)) {
                val unit = size.minDimension / 24f
                drawArc(
                    color = ink,
                    startAngle = 22f,
                    sweepAngle = 268f,
                    useCenter = false,
                    topLeft = Offset(unit * 2, unit * 2),
                    size = Size(unit * 20, unit * 20),
                    style = Stroke(width = unit * 1.7f, cap = StrokeCap.Round),
                )
                drawLine(
                    color = ink,
                    start = Offset(unit * 7, unit * 16),
                    end = Offset(unit * 17, unit * 6),
                    strokeWidth = unit * 1.7f,
                    cap = StrokeCap.Round,
                )
                drawCircle(ink, radius = unit * 1.7f, center = Offset(unit * 21, unit * 5))
            }
        }
    }
}

@Composable
fun StudioDestination(
    icon: ImageVector,
    title: String,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    emphasized: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val detailColor = if (emphasized) colors.onPrimaryContainer else colors.onSurfaceVariant
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        color = if (emphasized) colors.primaryContainer else Color.Transparent,
        contentColor = if (emphasized) colors.onPrimaryContainer else colors.onSurface,
        shape = MaterialTheme.shapes.medium,
    ) {
        Row(
            modifier = Modifier.heightIn(min = 68.dp)
                .padding(horizontal = if (emphasized) 16.dp else 4.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = if (emphasized) detailColor else colors.primary, modifier = Modifier.size(22.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(description, style = MaterialTheme.typography.bodySmall, color = detailColor)
            }
            val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
            Icon(
                HugeIcons.ArrowRight01,
                contentDescription = null,
                tint = detailColor,
                modifier = Modifier.size(16.dp).graphicsLayer { scaleX = if (isRtl) -1f else 1f },
            )
        }
    }
}

/** Align the portrait with the name on phones. Allow a full line for the name at large font scales. */
@Composable
internal fun IdentityHeader(
    name: String,
    modifier: Modifier = Modifier,
    portrait: @Composable () -> Unit,
    summary: String = "",
    tags: @Composable () -> Unit = {},
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val stacked = maxWidth < 292.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        val details: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    name, style = MaterialTheme.typography.headlineMedium, maxLines = 3,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() },
                )
                if (summary.isNotBlank()) {
                    Text(
                        summary, style = MaterialTheme.typography.bodyMedium, maxLines = 3,
                        overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                tags()
            }
        }
        if (stacked) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                portrait()
                details()
            }
        } else {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                portrait()
                Box(Modifier.weight(1f)) { details() }
            }
        }
    }
}

/** Two open arcs echo the launch artwork without painting behind any text. */
@Composable
internal fun PortraitFrame(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val stroke = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round)
            drawCircle(colors.primaryContainer.copy(alpha = 0.52f), radius = size.minDimension * 0.44f)
            drawArc(colors.primary.copy(alpha = 0.64f), 208f, 100f, false, style = stroke)
            drawArc(colors.tertiary.copy(alpha = 0.50f), 29f, 63f, false, style = stroke)
        }
        content()
    }
}

/** One hit area for the record. Nested buttons retain their own semantics and callbacks. */
@Composable
internal fun DirectoryItem(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(modifier.fillMaxWidth()) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shape = MaterialTheme.shapes.medium,
            onClick = onClick,
            content = content,
        )
        HorizontalDivider(
            Modifier.padding(start = 68.dp, end = 4.dp),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.62f),
        )
    }
}
