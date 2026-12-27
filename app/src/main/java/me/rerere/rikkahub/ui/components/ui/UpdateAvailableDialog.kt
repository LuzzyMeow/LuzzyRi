package me.rerere.rikkahub.ui.components.ui

import androidx.compose.foundation.layout.FlowRow
import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.ui.components.richtext.MarkdownBlock
import me.rerere.rikkahub.utils.update.ReleaseNoteImage
import me.rerere.rikkahub.utils.update.ReleaseNoteImageLoader
import me.rerere.rikkahub.utils.update.ReleaseNotesFormatter
import me.rerere.rikkahub.utils.update.UpdateFormatters
import okhttp3.OkHttpClient
import org.koin.compose.koinInject

/**
 * 启动检测到更高版本时提示一次。
 *
 * Release body 转成 Markdown 后按原顺序渲染文字与图片段：文字使用应用完整 Markdown 管线，
 * 图片走与文本/APK 相同的镜像轮换与 GitHub 兜底，避免更新弹窗与已发布 Release 图文不一致。
 * 长说明默认展示开头内容，可展开查看完整图文。
 */
@Composable
fun UpdateAvailableDialog(
    version: String,
    changelog: String,
    onDownload: () -> Unit,
    onIgnore: () -> Unit,
    onDismissRequest: () -> Unit,
    sizeText: String = "",
    publishedAt: String = "",
    source: String = "",
) {
    val markdown = remember(changelog) {
        ReleaseNotesFormatter.toMarkdown(changelog)
    }
    val segments = remember(markdown) {
        ReleaseNotesFormatter.splitSegments(markdown)
    }
    val collapsible = remember(segments) {
        segments.size > 2 || segments.sumOf {
            when (it) {
                is ReleaseNotesFormatter.Segment.Markdown -> it.content.length
                is ReleaseNotesFormatter.Segment.Image -> 0
            }
        } > COLLAPSE_CHAR_LIMIT
    }
    val published = remember(publishedAt) {
        UpdateFormatters.publishedAt(publishedAt)
    }
    var expanded by remember(changelog) { mutableStateOf(false) }
    val visibleSegments = remember(segments, expanded, collapsible) {
        if (!collapsible || expanded) segments else collapsedSegments(segments)
    }
    val client: OkHttpClient = koinInject()
    val imageLoader = remember(client) { ReleaseNoteImageLoader(client) }

    ReadingDialog(
        onDismissRequest = onDismissRequest,
        title = {
            Text(
                text = stringResource(R.string.luzzy_update_dialog_title, version),
                style = MaterialTheme.typography.headlineSmall,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 400.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (sizeText.isNotBlank()) {
                    Text(
                        text = stringResource(R.string.luzzy_update_dialog_size, sizeText),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (published.isNotBlank()) {
                    Text(
                        text = stringResource(R.string.luzzy_update_dialog_published, published),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (source.isNotBlank()) {
                    Text(
                        text = stringResource(R.string.luzzy_update_dialog_source, source),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = stringResource(R.string.luzzy_update_dialog_changelog),
                    style = MaterialTheme.typography.labelLarge,
                )
                if (segments.isEmpty()) {
                    Text(
                        text = stringResource(R.string.luzzy_update_dialog_empty_changelog),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    visibleSegments.forEach { segment ->
                        when (segment) {
                            is ReleaseNotesFormatter.Segment.Markdown -> MarkdownBlock(
                                content = segment.content,
                                modifier = Modifier.fillMaxWidth(),
                                style = MaterialTheme.typography.bodyMedium,
                            )

                            is ReleaseNotesFormatter.Segment.Image -> ReleaseNoteImageBlock(
                                url = segment.url,
                                alt = segment.alt,
                                version = version,
                                loader = imageLoader,
                            )
                        }
                    }
                    if (collapsible) {
                        TextButton(onClick = { expanded = !expanded }) {
                            Text(
                                text = stringResource(
                                    if (expanded) R.string.luzzy_update_dialog_collapse
                                    else R.string.luzzy_update_dialog_expand
                                )
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDownload) {
                Text(stringResource(R.string.luzzy_update_dialog_update_now))
            }
        },
        dismissButton = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                TextButton(onClick = onIgnore) {
                    Text(stringResource(R.string.luzzy_update_dialog_ignore_version))
                }
                TextButton(onClick = onDismissRequest) {
                    Text(stringResource(R.string.luzzy_update_dialog_later))
                }
            }
        },
    )
}

private const val COLLAPSE_CHAR_LIMIT = 1200
private const val PREVIEW_CHAR_LIMIT = 780

private fun collapsedSegments(
    segments: List<ReleaseNotesFormatter.Segment>,
): List<ReleaseNotesFormatter.Segment> {
    val result = ArrayList<ReleaseNotesFormatter.Segment>()
    var remaining = PREVIEW_CHAR_LIMIT
    for (segment in segments) {
        if (result.size >= 2 || remaining <= 0) break
        when (segment) {
            is ReleaseNotesFormatter.Segment.Image -> result += segment
            is ReleaseNotesFormatter.Segment.Markdown -> {
                if (segment.content.length <= remaining) {
                    result += segment
                    remaining -= segment.content.length
                } else {
                    val preview = ReleaseNotesFormatter.preview(
                        text = segment.content,
                        maxLines = 12,
                        maxChars = remaining,
                    )
                    if (preview.text.isNotBlank()) {
                        result += ReleaseNotesFormatter.Segment.Markdown(preview.text)
                    }
                    remaining = 0
                }
            }
        }
    }
    return result.ifEmpty { segments.take(1) }
}

private sealed interface NoteImageState {
    data object Loading : NoteImageState
    data object Failed : NoteImageState
    data class Loaded(val image: ReleaseNoteImage) : NoteImageState
}

@Composable
private fun ReleaseNoteImageBlock(
    url: String,
    alt: String,
    version: String,
    loader: ReleaseNoteImageLoader,
) {
    val fallbackAlt = stringResource(R.string.luzzy_update_dialog_image_alt, version)
    val description = alt.ifBlank { fallbackAlt }
    var retryKey by remember(url) { mutableIntStateOf(0) }
    val state by produceState<NoteImageState>(
        initialValue = NoteImageState.Loading,
        url,
        retryKey,
    ) {
        value = NoteImageState.Loading
        value = loader.load(url).fold(
            onSuccess = { NoteImageState.Loaded(it) },
            onFailure = { NoteImageState.Failed },
        )
    }
    var showFullscreen by remember(url) { mutableStateOf(false) }

    when (val current = state) {
        NoteImageState.Loading -> NoteImagePlaceholder {
            Row(
                modifier = Modifier.padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Text(
                    text = stringResource(R.string.luzzy_update_dialog_image_loading),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        NoteImageState.Failed -> NoteImagePlaceholder {
            Column(
                modifier = Modifier.padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.luzzy_update_dialog_image_failed),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = { retryKey++ }) {
                    Text(stringResource(R.string.luzzy_update_dialog_image_retry))
                }
            }
        }

        is NoteImageState.Loaded -> {
            var coilFailed by remember(current.image.bytes) { mutableStateOf(false) }
            if (coilFailed) {
                NoteImagePlaceholder {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = stringResource(R.string.luzzy_update_dialog_image_failed),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(onClick = { retryKey++ }) {
                            Text(stringResource(R.string.luzzy_update_dialog_image_retry))
                        }
                    }
                }
            } else {
                val context = LocalContext.current
                val ratio = remember(current.image.bytes) {
                    decodeImageAspectRatio(current.image.bytes)
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(ratio.coerceIn(0.65f, 3.5f))
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .clickable { showFullscreen = true },
                    contentAlignment = Alignment.Center,
                ) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(current.image.bytes)
                            .crossfade(false)
                            .build(),
                        contentDescription = description,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit,
                        onError = { coilFailed = true },
                    )
                }
                TextButton(onClick = { showFullscreen = true }) {
                    Text(stringResource(R.string.luzzy_update_dialog_image_open))
                }
            }
            if (showFullscreen) {
                ReleaseNoteImageViewer(
                    image = current.image,
                    description = description,
                    onDismissRequest = { showFullscreen = false },
                )
            }
        }
    }
}

@Composable
private fun NoteImagePlaceholder(content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 96.dp),
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            content()
        }
    }
}

@Composable
private fun ReleaseNoteImageViewer(
    image: ReleaseNoteImage,
    description: String,
    onDismissRequest: () -> Unit,
) {
    val context = LocalContext.current
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(image.bytes)
                    .crossfade(false)
                    .build(),
                contentDescription = description,
                modifier = Modifier.fillMaxSize().padding(16.dp),
                contentScale = ContentScale.Fit,
            )
            IconButton(
                onClick = onDismissRequest,
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
            ) {
                Icon(
                    imageVector = HugeIcons.Cancel01,
                    contentDescription = stringResource(R.string.luzzy_update_dialog_image_close),
                    tint = Color.White,
                )
            }
        }
    }
}

private fun decodeImageAspectRatio(bytes: ByteArray): Float {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) }
    val width = options.outWidth
    val height = options.outHeight
    if (width <= 0 || height <= 0) return 16f / 9f
    return width.toFloat() / height.toFloat()
}
