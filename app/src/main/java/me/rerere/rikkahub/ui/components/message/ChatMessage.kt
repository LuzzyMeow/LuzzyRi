package me.rerere.rikkahub.ui.components.message

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.contentColorFor
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.util.fastAll
import androidx.compose.ui.util.fastForEach
import androidx.compose.ui.util.fastForEachIndexed
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.isEmptyUIMessage
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.File02
import me.rerere.hugeicons.stroke.MusicNote03
import me.rerere.hugeicons.stroke.Video01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantAffectScope
import me.rerere.rikkahub.data.model.Avatar
import me.rerere.rikkahub.ui.components.ui.UIAvatar
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.data.model.RP_DEDUP_TITLE
import me.rerere.rikkahub.data.model.RpMemoryEntry
import me.rerere.rikkahub.data.model.isUiOnlyMemoryEmbedding
import me.rerere.rikkahub.data.model.replaceRegexes
import me.rerere.rikkahub.data.ai.translation.buildTranslationSourceText
import me.rerere.rikkahub.data.ai.tools.PRESENT_FILE_TOOL_NAME
import me.rerere.rikkahub.data.ai.tools.SHOW_IMAGE_TOOL_NAME
import me.rerere.rikkahub.data.ai.tools.local.DRAW_IMAGE_TOOL
import me.rerere.rikkahub.data.ai.tools.local.DRAW_IMAGE_SHOW_TOOL
import me.rerere.rikkahub.data.ai.RP_ANALYSIS_TITLE
import me.rerere.rikkahub.data.ai.tools.WorkspaceFileWriteToolNames
import me.rerere.rikkahub.ui.components.message.tools.FileEditSummaryCard
import me.rerere.rikkahub.ui.components.message.tools.ChatMessageDocumentCard
import me.rerere.rikkahub.ui.components.message.tools.DeliveredFilesCard
import me.rerere.rikkahub.ui.components.message.tools.buildDeliveredFileEntries
import me.rerere.rikkahub.ui.components.richtext.LocalUiScriptRevision
import me.rerere.rikkahub.ui.components.richtext.LocalUiScriptTransform
import me.rerere.rikkahub.ui.components.richtext.MarkdownBlock
import me.rerere.rikkahub.ui.components.richtext.RichTextContent
import me.rerere.rikkahub.ui.components.richtext.SelectableContent
import me.rerere.rikkahub.ui.components.richtext.ZoomableAsyncImage
import me.rerere.rikkahub.ui.components.richtext.buildMarkdownPreviewHtml
import me.rerere.rikkahub.ui.components.richtext.containsHtmlPanel
import me.rerere.rikkahub.ui.components.richtext.splitRichSegments
import me.rerere.rikkahub.ui.components.ui.ChainOfThought
import me.rerere.rikkahub.ui.components.ui.Favicon
import me.rerere.rikkahub.ui.components.ui.FaviconRow
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.modifier.shimmer
import me.rerere.rikkahub.ui.pages.preview.PreviewRepository
import me.rerere.rikkahub.ui.pages.preview.openChatPreview
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import org.koin.compose.koinInject
import kotlinx.coroutines.launch
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.context.LocalWorkspaceId
import me.rerere.rikkahub.ui.theme.LocalChatFontFamily
import me.rerere.rikkahub.ui.theme.rememberChatFontFamily
import me.rerere.rikkahub.utils.JsonInstant
import me.rerere.rikkahub.utils.CharacterCardImageAssets
import me.rerere.rikkahub.utils.openUrl
import me.rerere.rikkahub.utils.urlDecode
import me.rerere.ui.charts.ChartCard
import me.rerere.ui.charts.ChartSpec
import me.rerere.ui.webview.WebViewContentCache
import java.util.Locale
import kotlin.time.Duration.Companion.milliseconds

private val USER_PLACEHOLDER_REGEX = Regex("""\{\{\s*user\s*\}\}""", RegexOption.IGNORE_CASE)
private val CHAR_PLACEHOLDER_REGEX = Regex("""\{\{\s*char\s*\}\}""", RegexOption.IGNORE_CASE)

internal fun String.replaceDisplayPlaceholders(userName: String, charName: String): String =
    replace(USER_PLACEHOLDER_REGEX, userName).replace(CHAR_PLACEHOLDER_REGEX, charName)

private val CARD_IMAGE_PLACEHOLDER_REGEX =
    Regex("""<img\s*=\s*"([^"]+)"\s*/?>""", RegexOption.IGNORE_CASE)

internal fun String.cardImagePlaceholderNames(): Set<String> =
    CARD_IMAGE_PLACEHOLDER_REGEX.findAll(this)
        .mapTo(linkedSetOf()) { it.groupValues[1] }

internal fun String.replaceCardImagePlaceholders(
    imageAssets: Map<String, String>,
    fallbackImage: String?,
): String {
    if (!contains("<img", ignoreCase = true)) return this
    return replace(CARD_IMAGE_PLACEHOLDER_REGEX) { match ->
        val name = match.groupValues[1]
        val url = imageAssets[name] ?: fallbackImage
        if (url.isNullOrBlank()) {
            match.value
        } else {
            "![${name.replace("]", "")}](${url.replace(" ", "%20")})"
        }
    }
}

internal fun String.replaceCardImagePlaceholders(assistant: Assistant?): String {
    val fallback = assistant?.background
        ?: (assistant?.avatar as? Avatar.Image)?.url
    return replaceCardImagePlaceholders(assistant?.imageAssets.orEmpty(), fallback)
}

/**
 * HTML 面板里的 `<img="名称">` 由面板资源解析器处理，只有面板外的 Markdown
 * 才需要换成 Markdown 图片；否则 HTML 里会残留 Markdown 语法或丢图。
 */
internal fun String.replaceCardImagesOutsideHtml(
    imageAssets: Map<String, String>,
    fallbackImage: String?,
): String {
    val segments = splitRichSegments(this)
    if (segments.none { it.html != null }) {
        return replaceCardImagePlaceholders(imageAssets, fallbackImage)
    }
    return buildString {
        segments.forEachIndexed { index, segment ->
            if (index > 0) append("\n\n")
            if (segment.html != null) {
                append(segment.html)
            } else {
                append(segment.markdown.orEmpty().replaceCardImagePlaceholders(imageAssets, fallbackImage))
            }
        }
    }
}

internal fun splitCardImageParts(
    text: String,
    imageAssets: Map<String, String>,
    fallbackImage: String?,
): List<UIMessagePart>? {
    if (!text.contains("<img", ignoreCase = true)) return null
    val matches = CARD_IMAGE_PLACEHOLDER_REGEX.findAll(text).toList()
    if (matches.isEmpty()) return null

    val parts = buildList {
        var cursor = 0
        matches.forEach { match ->
            val before = text.substring(cursor, match.range.first)
            if (before.isNotBlank()) add(UIMessagePart.Text(before))
            val name = match.groupValues[1]
            val url = imageAssets[name] ?: fallbackImage
            if (url.isNullOrBlank()) {
                add(UIMessagePart.Text(match.value))
            } else {
                add(UIMessagePart.Image(url, cardImageNameMetadata(name)))
            }
            cursor = match.range.last + 1
        }
        val tail = text.substring(cursor)
        if (tail.isNotBlank()) add(UIMessagePart.Text(tail))
    }
    return parts.ifEmpty { null }
}

private const val CARD_IMAGE_NAME_KEY = "cardImageName"

/** 拆成 Image part 后仍要能还原原文的占位符名，UI 脚本按整条消息处理时缺了它就丢图片 */
internal fun cardImageNameMetadata(name: String): JsonObject =
    buildJsonObject { put(CARD_IMAGE_NAME_KEY, name) }

internal fun cardImageNameOf(part: UIMessagePart.Image, imageAssets: Map<String, String>): String? =
    (part.metadata?.get(CARD_IMAGE_NAME_KEY) as? JsonPrimitive)?.contentOrNull
        ?.takeIf { it.isNotBlank() }
        ?: imageAssets.entries.firstOrNull { it.value == part.url }?.key

internal fun splitCardImagePartsAcrossHtml(
    text: String,
    imageAssets: Map<String, String>,
    fallbackImage: String?,
): List<UIMessagePart>? {
    if (!text.contains("<img", ignoreCase = true)) return null
    val segments = splitRichSegments(text)
    if (segments.none { it.html != null }) {
        return splitCardImageParts(text, imageAssets, fallbackImage)
    }

    val parts = buildList {
        segments.forEach { segment ->
            if (segment.html != null) {
                add(UIMessagePart.Text(segment.html))
            } else {
                val markdown = segment.markdown.orEmpty()
                val split = splitCardImageParts(markdown, imageAssets, fallbackImage)
                if (split != null) {
                    addAll(split)
                } else if (markdown.isNotBlank()) {
                    add(UIMessagePart.Text(markdown))
                }
            }
        }
    }
    return parts.ifEmpty { null }
}

private val SCRIPT_IMAGE_TOKEN_REGEX =
    Regex("<img\\s*=\\s*\"([^\"]+)\"\\s*/?>|\u0000(\\d+)\u0000", RegexOption.IGNORE_CASE)

/** 整条消息合并后再拆回 parts：命名图片按 imageAssets 还原，未命名的按下标原位放回原 part */
internal fun splitUiScriptParts(
    text: String,
    images: List<UIMessagePart.Image>,
    imageAssets: Map<String, String>,
    fallbackImage: String?,
): List<UIMessagePart> {
    val parts = buildList {
        splitRichSegments(text).forEach { segment ->
            val html = segment.html
            if (html != null) {
                add(UIMessagePart.Text(html))
                return@forEach
            }
            val markdown = segment.markdown.orEmpty()
            var cursor = 0
            SCRIPT_IMAGE_TOKEN_REGEX.findAll(markdown).forEach { match ->
                val before = markdown.substring(cursor, match.range.first)
                if (before.isNotEmpty()) add(UIMessagePart.Text(before))
                val name = match.groups[1]?.value
                if (name != null) {
                    val url = imageAssets[name] ?: fallbackImage
                    if (url.isNullOrBlank()) {
                        add(UIMessagePart.Text(match.value))
                    } else {
                        add(UIMessagePart.Image(url, cardImageNameMetadata(name)))
                    }
                } else {
                    val image = match.groups[2]?.value?.toIntOrNull()?.let(images::getOrNull)
                    if (image != null) add(image) else add(UIMessagePart.Text(match.value))
                }
                cursor = match.range.last + 1
            }
            val tail = markdown.substring(cursor)
            if (tail.isNotEmpty()) add(UIMessagePart.Text(tail))
        }
    }
    return parts.ifEmpty { listOf(UIMessagePart.Text(text)) }
}

private fun Assistant?.cardImageFallback(): String? =
    this?.background ?: (this?.avatar as? Avatar.Image)?.url

private fun Assistant?.cardImageSources(): List<String> =
    listOfNotNull(this?.background, (this?.avatar as? Avatar.Image)?.url)
        .filter { it.isNotBlank() }
        .distinct()

@Composable
private fun rememberCardImageAssets(
    assistant: Assistant?,
    requestedNames: Set<String>,
): Map<String, String> {
    val context = LocalContext.current
    val explicit = assistant?.imageAssets.orEmpty()
    val sources = assistant.cardImageSources()
    val missingNames = requestedNames - explicit.keys
    val resolved by produceState(
        initialValue = explicit,
        explicit,
        sources,
        requestedNames,
    ) {
        if (missingNames.isEmpty() || sources.isEmpty()) {
            value = explicit
            return@produceState
        }
        var merged = explicit
        var remaining = missingNames
        for (source in sources) {
            if (remaining.isEmpty()) break
            val resolved = CharacterCardImageAssets.resolve(context, source, remaining)
            if (resolved.isNotEmpty()) {
                merged = merged + resolved
                remaining = remaining - resolved.keys
            }
        }
        value = merged
    }
    return resolved
}

@Composable
fun ChatMessage(
    node: MessageNode,
    modifier: Modifier = Modifier,
    loading: Boolean = false,
    model: Model? = null,
    assistant: Assistant? = null,
    lastMessage: Boolean = false,
    onFork: () -> Unit,
    onRegenerate: () -> Unit,
    onEdit: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    onUpdate: (MessageNode) -> Unit,
    isFavorite: Boolean = false,
    onToggleFavorite: (() -> Unit)? = null,
    onTranslate: ((UIMessage, Locale) -> Unit)? = null,
    onClearTranslation: (UIMessage) -> Unit = {},
    onToolApproval: ((toolCallId: String, approved: Boolean, reason: String) -> Unit)? = null,
    onToolAnswer: ((toolCallId: String, answer: String) -> Unit)? = null,
    memoryEntries: List<RpMemoryEntry> = emptyList(),
    memoryMessages: Map<String, UIMessage> = emptyMap(),
) {
    val message = node.messages[node.selectIndex]
    if (message.isContextCheckpoint) {
        ChatMessageContextCheckpoint(
            message = message,
            onEdit = onEdit,
            onDelete = onDelete,
            modifier = modifier,
        )
        return
    }
    // 助手消息在第一个 token 之前也可能只有 Notice，那时要走下面的流程才有加载状态和操作栏
    if (message.role == MessageRole.USER && message.isNoticeOnly) {
        ChatMessageNotices(
            message = message,
            // 回复失败时这是最后一个节点，没有助手消息可以点重新生成
            onRetry = onRegenerate.takeIf { lastMessage && !loading },
            onDelete = onDelete,
            modifier = modifier,
        )
        return
    }
    val appSettings = LocalSettings.current
    val settings = appSettings.displaySetting
    val cardImageNames = remember(message.parts, message.translation) {
        buildSet {
            message.translation?.let { addAll(it.cardImagePlaceholderNames()) }
            message.parts.filterIsInstance<UIMessagePart.Text>()
                .forEach { addAll(it.text.cardImagePlaceholderNames()) }
        }
    }
    // 翻译请求使用同样的纯文本拼接；译文结构校验要拿这份原文做对比。
    val cardImageAssets = rememberCardImageAssets(assistant, cardImageNames)
    val cardImageFallback = assistant.cardImageFallback()
    val translationSource = remember(message.parts, message.translation, cardImageAssets) {
        buildTranslationSourceText(message.parts, cardImageAssets).trim()
    }
    val memoryEntriesByNo = remember(memoryEntries) {
        memoryEntries.associateBy { it.memoryNo }
    }
    val memoryLabels = remember(memoryEntriesByNo) {
        memoryEntriesByNo.mapValues { (_, entry) ->
            if (entry.turnStart == entry.turnEnd) {
                entry.turnStart.toString()
            } else {
                "${entry.turnStart}-${entry.turnEnd}"
            }
        }
    }
    val chatFontFamily = LocalChatFontFamily.current ?: rememberChatFontFamily(settings)
    val readingStyle = MaterialTheme.typography.bodyLarge
    val textStyle = readingStyle.copy(
        fontSize = readingStyle.fontSize * settings.fontSizeRatio,
        lineHeight = readingStyle.lineHeight * settings.fontSizeRatio,
        fontFamily = chatFontFamily
    )
    var showActionsSheet by remember { mutableStateOf(false) }
    var showSelectCopySheet by remember { mutableStateOf(false) }
    var memoryCitationNumbers by remember { mutableStateOf<List<Int>?>(null) }
    val navController = LocalNavController.current
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val colorScheme = MaterialTheme.colorScheme
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = if (message.role == MessageRole.USER) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        val speakerSnapshot = message.authorAssistantId
        if (!message.parts.isEmptyUIMessage()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                if (speakerSnapshot != null && message.role == MessageRole.ASSISTANT) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        UIAvatar(
                            name = message.authorName.orEmpty(),
                            value = message.authorAvatarUrl?.takeIf { it.isNotBlank() }
                                ?.let { Avatar.Image(it) }
                                ?: Avatar.Dummy,
                            modifier = Modifier.size(28.dp),
                        )
                        Text(
                            text = message.authorName.orEmpty().ifBlank { stringResource(R.string.assistant_page_default_assistant) },
                            style = MaterialTheme.typography.labelLargeEmphasized,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    ChatMessageAssistantAvatar(
                        message = message,
                        model = model,
                        assistant = assistant,
                        loading = loading,
                        modifier = Modifier.weight(1f)
                    )
                }
                ChatMessageUserAvatar(
                    message = message,
                    avatar = settings.userAvatar,
                    nickname = settings.userNickname,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        CompositionLocalProvider(
            LocalTextStyle provides textStyle,
            LocalWorkspaceId provides assistant?.workspaceId?.toString(),
        ) {
            MessagePartsBlock(
                assistant = assistant,
                role = message.role,
                model = model,
                messageId = node.id.toString(),
                parts = message.parts,
                annotations = message.annotations,
                loading = loading,
                onToolApproval = onToolApproval,
                onToolAnswer = onToolAnswer,
                onUserMessageClick = if (message.role == MessageRole.USER) onEdit else null,
                cardImageAssets = cardImageAssets,
                cardImageFallback = cardImageFallback,
                memoryLabels = memoryLabels,
                memoryCitationsEnabled = message.role == MessageRole.ASSISTANT &&
                    (memoryEntries.isNotEmpty() || appSettings.rpMemory.enabled),
                onClickMemory = {
                    focusManager.clearFocus(force = true)
                    keyboardController?.hide()
                    memoryCitationNumbers = it
                },
            )

            message.translation?.let { translation ->
                CollapsibleTranslationText(
                    content = translation,
                    originalContent = translationSource,
                    onClickCitation = {},
                    imageAssets = cardImageAssets,
                    imageFallback = cardImageFallback,
                    renderHtmlPanels = assistant?.translateRenderHtml ?: appSettings.translateRenderHtml,
                    assistant = assistant,
                    role = message.role,
                    messageId = node.id.toString(),
                    userName = settings.userNickname.ifBlank { "user" },
                    charName = assistant?.name?.ifBlank { "assistant" } ?: "assistant",
                )
            }
        }

        val showActions = if (lastMessage) {
            !loading
        } else {
            message.parts.isEmptyUIMessage().not()
        }

        val motionScheme = MaterialTheme.motionScheme
        AnimatedVisibility(
            visible = showActions,
            enter = slideInVertically(motionScheme.defaultSpatialSpec()) { it / 2 } +
                fadeIn(motionScheme.defaultEffectsSpec()),
            exit = slideOutVertically(motionScheme.fastSpatialSpec()) { it / 2 } +
                fadeOut(motionScheme.fastEffectsSpec())
        ) {
            Column(
                modifier = Modifier.animateContentSize()
            ) {
                ChatMessageActionButtons(
                    message = message,
                    onRegenerate = onRegenerate,
                    node = node,
                    onUpdate = onUpdate,
                    onOpenActionSheet = {
                        showActionsSheet = true
                    },
                    onTranslate = onTranslate,
                    onClearTranslation = onClearTranslation
                )
            }
        }

        ProvideTextStyle(textStyle) {
            ChatMessageNerdLine(message = message)
        }

    }
    if (showActionsSheet) {
        ChatMessageActionsSheet(
            message = message,
            onEdit = onEdit,
            onDelete = onDelete,
            onShare = onShare,
            onFork = onFork,
            model = model,
            onSelectAndCopy = {
                showSelectCopySheet = true
            },
            isFavorite = isFavorite,
            onToggleFavorite = onToggleFavorite,
            onWebViewPreview = {
                val textContent = message.parts
                    .filterIsInstance<UIMessagePart.Text>()
                    .joinToString("\n\n") { it.text }
                    .trim()
                if (textContent.isNotBlank()) {
                    val htmlContent = buildMarkdownPreviewHtml(
                        context = context,
                        markdown = textContent,
                        colorScheme = colorScheme
                    )
                    val contentId = WebViewContentCache.store(context.cacheDir, htmlContent)
                    navController.navigate(Screen.WebView(contentId = contentId))
                }
            },
            onDismissRequest = {
                showActionsSheet = false
            }
        )
    }

    if (showSelectCopySheet) {
        ChatMessageCopySheet(
            message = message,
            onDismissRequest = {
                showSelectCopySheet = false
            }
        )
    }
    memoryCitationNumbers?.let { numbers ->
        MemoryCitationDialog(
            numbers = numbers,
            entries = memoryEntries,
            messagesById = memoryMessages,
            onDismissRequest = {
                memoryCitationNumbers = null
                focusManager.clearFocus(force = true)
            },
        )
    }
}

// 思考链折叠时默认保留的尾部步骤数
private const val COLLAPSED_VISIBLE_STEPS = 2

@OptIn(FlowPreview::class)
@Composable
private fun MessagePartsBlock(
    assistant: Assistant?,
    role: MessageRole,
    model: Model?,
    messageId: String,
    parts: List<UIMessagePart>,
    annotations: List<UIMessageAnnotation>,
    loading: Boolean,
    onToolApproval: ((toolCallId: String, approved: Boolean, reason: String) -> Unit)? = null,
    onToolAnswer: ((toolCallId: String, answer: String) -> Unit)? = null,
    onUserMessageClick: (() -> Unit)? = null,
    cardImageAssets: Map<String, String> = emptyMap(),
    cardImageFallback: String? = null,
    memoryLabels: Map<Int, String> = emptyMap(),
    memoryCitationsEnabled: Boolean = false,
    onClickMemory: (List<Int>) -> Unit = {},
) {
    val context = LocalContext.current
    val navController = LocalNavController.current
    val workspaceRepository = koinInject<WorkspaceRepository>()
    val previewRepository = remember(context, workspaceRepository) { PreviewRepository(context, workspaceRepository) }
    val previewScope = rememberCoroutineScope()
    fun openPreview(url: String, name: String, mime: String) {
        previewScope.launch { context.openChatPreview(navController, previewRepository, url, name, mime) }
    }
    // 消息输出HapticFeedback
    val hapticFeedback = LocalHapticFeedback.current
    val settings = LocalSettings.current
    val partsState by rememberUpdatedState(parts)
    val displayUserName = settings.displaySetting.userNickname.ifBlank { "user" }
    val displayCharName = assistant?.name?.ifBlank { "assistant" } ?: "assistant"
    val screenWidthDp = LocalConfiguration.current.screenWidthDp

    val handleClickCitation: (String) -> Unit = remember {
        handler@{ citationId ->
            partsState.forEach { part ->
                if (part is UIMessagePart.Tool && part.toolName == "search_web" && part.isExecuted) {
                    val outputText = part.output.filterIsInstance<UIMessagePart.Text>().joinToString("\n") { it.text }
                    val items =
                        runCatching { JsonInstant.parseToJsonElement(outputText).jsonObject["items"]?.jsonArray }.getOrNull()
                            ?: return@forEach
                    items.forEach { item ->
                        val id = item.jsonObject["id"]?.jsonPrimitive?.content ?: return@forEach
                        val url = item.jsonObject["url"]?.jsonPrimitive?.content ?: return@forEach
                        if (citationId == id) {
                            context.openUrl(url)
                            return@handler
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(settings.displaySetting) {
        snapshotFlow { partsState }
            .debounce(50.milliseconds)
            .collect { parts ->
                if (parts.isNotEmpty() && loading && settings.displaySetting.enableMessageGenerationHapticEffect) {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.KeyboardTap)
                }
            }
    }

    // Legacy RP-Hub imports kept <cot> inside the text and appended reasoning after it.
    val normalizedParts = remember(parts, cardImageAssets, cardImageFallback) {
        normalizeCotMessageParts(parts).flatMap { part ->
            val expanded = if (part is UIMessagePart.Text) {
                splitCardImagePartsAcrossHtml(part.text, cardImageAssets, cardImageFallback)
                    ?.map { split ->
                        if (split is UIMessagePart.Text) {
                            split.copy(metadata = part.metadata)
                        } else {
                            split
                        }
                    }
                    ?: listOf(part)
            } else {
                listOf(part)
            }
            expanded
        }
    }
    val displayParts = remember(normalizedParts) {
        normalizedParts.flatMap { item ->
            if (item is UIMessagePart.Tool && item.isUiOnlyMemoryEmbedding()) {
                emptyList()
            } else if (item is UIMessagePart.Tool && item.isExecuted) {
                when (item.toolName) {
                    // 旧消息里的 draw_image 仍保留自动内嵌；新流程由 draw_image_show 显式展示生成的图片。
                    SHOW_IMAGE_TOOL_NAME, DRAW_IMAGE_TOOL, DRAW_IMAGE_SHOW_TOOL ->
                        listOf(item) + item.output.filterIsInstance<UIMessagePart.Image>()
                    PRESENT_FILE_TOOL_NAME -> emptyList()
                    else -> listOf(item)
                }
            } else {
                listOf(item)
            }
        }
    }
    // UI 脚本的 editdisplay（正则 + Lua）：RisuAI 按整条消息文本处理，跨 <img> 拆分的宏块必须合起来再跑
    val uiScriptTransform = LocalUiScriptTransform.current
    val uiScriptRevision = LocalUiScriptRevision.current
    var scriptParts by remember(messageId) { mutableStateOf<List<UIMessagePart>?>(null) }
    LaunchedEffect(displayParts, uiScriptRevision, uiScriptTransform) {
        val transform = uiScriptTransform ?: run {
            scriptParts = null
            return@LaunchedEffect
        }
        val scriptImages = displayParts.filterIsInstance<UIMessagePart.Image>()
        if (displayParts.any { it !is UIMessagePart.Text && it !is UIMessagePart.Image }) {
            // 带工具/音视频等 part 时无法安全合并，逐段处理
            scriptParts = displayParts.map { item ->
                if (item is UIMessagePart.Text) {
                    UIMessagePart.Text(transform(messageId, item.text), item.metadata)
                } else {
                    item
                }
            }
            return@LaunchedEffect
        }
        var imageIndex = 0
        val merged = buildString {
            displayParts.forEach { item ->
                when (item) {
                    is UIMessagePart.Text -> append(item.text)
                    is UIMessagePart.Image -> {
                        val name = cardImageNameOf(item, cardImageAssets)
                        if (name != null) {
                            append("<img=\"" + name + "\">")
                        } else {
                            append('\u0000').append(imageIndex).append('\u0000')
                        }
                        imageIndex++
                    }
                    else -> Unit
                }
            }
        }
        val transformed = transform(messageId, merged)
        scriptParts = if (transformed == merged) {
            null
        } else {
            splitUiScriptParts(transformed, scriptImages, cardImageAssets, cardImageFallback)
        }
    }
    val renderParts = scriptParts ?: displayParts
    val groupedParts = remember(renderParts) { renderParts.groupMessageParts() }
    // present_file 的工具部件本身不显示，但它的文档输出要进入交付卡片；因此从归一化部件里聚合。
    val deliveredFiles = remember(normalizedParts) { buildDeliveredFileEntries(normalizedParts) }
    // 同一条助手消息内的写入/编辑文件调用聚合成一张卡片, 不再逐条显示默认工具行
    val fileEditTools = remember(renderParts) {
        renderParts.filterIsInstance<UIMessagePart.Tool>()
            .filter { it.toolName in WorkspaceFileWriteToolNames && it.isExecuted }
    }
    val fileEditCardAnchor = remember(groupedParts, fileEditTools) {
        if (fileEditTools.isEmpty()) {
            -1
        } else {
            groupedParts.indexOfFirst { block ->
                block is MessagePartBlock.ThinkingBlock && block.steps.any { step ->
                    step is ThinkingStep.ToolStep &&
                        step.tool.toolName in WorkspaceFileWriteToolNames &&
                        step.tool.isExecuted
                }
            }
        }
    }
    groupedParts.fastForEachIndexed { blockIndex, block ->
        when (block) {
            is MessagePartBlock.ThinkingBlock -> {
                // 已聚合进文件卡片的工具步骤不再在思考链里重复显示
                val visibleSteps = remember(block.steps) {
                    block.steps.filterNot { step ->
                        step is ThinkingStep.ToolStep &&
                            step.tool.toolName in WorkspaceFileWriteToolNames &&
                            step.tool.isExecuted
                    }
                }
                if (visibleSteps.isNotEmpty()) {
                    val isReasoningOnlyBlock = visibleSteps.fastAll { it is ThinkingStep.ReasoningStep }
                    // 等待审批的工具不能折叠起来，否则用户看不到审批按钮，这一轮会一直卡在等待审批
                    val firstPendingIndex = visibleSteps.indexOfFirst { it is ThinkingStep.ToolStep && it.tool.isPending }
                    // RP去重节点始终保留在折叠视图中，否则旧会话长思考链会把它藏起来，用户无法确认是否启用。
                    val rpDedupIndex = visibleSteps.indexOfFirst {
                        it is ThinkingStep.NoticeStep && it.notice.title == RP_DEDUP_TITLE
                    }
                    val anchorIndex = listOf(firstPendingIndex, rpDedupIndex)
                        .filter { it >= 0 }
                        .minOrNull()
                        ?: -1
                    val collapsedVisibleCount = if (anchorIndex == -1) {
                        COLLAPSED_VISIBLE_STEPS
                    } else {
                        maxOf(COLLAPSED_VISIBLE_STEPS, visibleSteps.size - anchorIndex)
                    }
                    ChainOfThought(
                        modifier = Modifier.animateContentSize(),
                        steps = visibleSteps,
                        collapsedVisibleCount = collapsedVisibleCount,
                        collapsedAdaptiveWidth = isReasoningOnlyBlock,
                        cardColors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = settings.displaySetting.bubbleOpacity),
                        ),
                    ) { step ->
                        when (step) {
                            is ThinkingStep.ReasoningStep -> {
                                key(step.reasoning.createdAt) {
                                    ChatMessageReasoningStep(
                                        reasoning = step.reasoning,
                                        model = model,
                                        assistant = assistant,
                                        collapsedAdaptiveWidth = isReasoningOnlyBlock,
                                    )
                                }
                            }

                            is ThinkingStep.ToolStep -> {
                                key(step.tool.toolCallId.ifBlank { step.hashCode().toString() }) {
                                    ChatMessageToolStep(
                                        tool = step.tool,
                                        loading = loading && !step.tool.isExecuted,
                                        assistant = assistant,
                                        onToolApproval = onToolApproval,
                                        onToolAnswer = onToolAnswer,
                                    )
                                }
                            }

                            is ThinkingStep.ServerToolStep -> {
                                key(step.tool.toolCallId.ifBlank { step.hashCode().toString() }) {
                                    ChatMessageServerToolStep(tool = step.tool)
                                }
                            }

                            is ThinkingStep.NoticeStep -> ChatMessageNoticeStep(
                                notice = step.notice,
                                streaming = loading && step === visibleSteps.lastOrNull() && step.notice.title == RP_ANALYSIS_TITLE,
                            )
                        }
                    }
                }
            }

            is MessagePartBlock.ChartBlock -> key(block.index) {
                val spec = remember(block.tool.input) { ChartSpec.fromJson(block.tool.inputAsJson()) }
                spec?.let { ChartCard(spec = it) }
            }

            is MessagePartBlock.ImageGroupBlock -> key(block.index) {
                val defaultImageDescription = stringResource(R.string.chat_image_default_description)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    block.images.forEach { image ->
                        val isImageLoading =
                            image.url.isBlank() || image.url.matches(Regex("^data:image/[^;]*;base64,\\s*$"))
                        if (isImageLoading) {
                            Box(
                                modifier = Modifier
                                    .size(72.dp)
                                    .clip(MaterialTheme.shapes.large)
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .shimmer(isLoading = true)
                            )
                        } else {
                            val imageDescription = image.metadata?.get("alt")?.jsonPrimitive?.contentOrNull
                                ?.takeIf { it.isNotBlank() }
                                ?: image.metadata?.get("caption")?.jsonPrimitive?.contentOrNull
                                    ?.takeIf { it.isNotBlank() }
                                ?: defaultImageDescription
                            ZoomableAsyncImage(
                                model = image.url,
                                contentDescription = imageDescription,
                                modifier = Modifier
                                    .clip(MaterialTheme.shapes.large)
                                    .height(if (role == MessageRole.ASSISTANT) 220.dp else 72.dp),
                            )
                        }
                    }
                }
            }

            is MessagePartBlock.ContentBlock -> key(block.index) {
                when (val part = block.part) {
                    is UIMessagePart.Text -> {
                        // 只有正在生成的最后一段文字可能停在没写完的语法上
                        val streamingText = loading && block.index == parts.lastIndex
                        val textContent = @Composable {
                            if (role == MessageRole.USER) {
                                ChatMessageBubble(
                                    role = role,
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = settings.displaySetting.bubbleOpacity),
                                    onClick = { onUserMessageClick?.invoke() },
                                    // 用户气泡不占满整行，和助手的回复错开
                                    modifier = Modifier
                                        // 上限先算，宽度不含这 24dp 偏移，避免气泡整体超出屏幕
                                        .widthIn(max = (screenWidthDp * 0.82f).dp)
                                        .wrapContentWidth(Alignment.Start)
                                        .padding(start = 24.dp)
                                        .animateContentSize(),
                                ) {
                                    RichTextContent(
                                        content = part.text
                                            .replaceDisplayPlaceholders(displayUserName, displayCharName)
                                            .replaceCardImagesOutsideHtml(cardImageAssets, cardImageFallback)
                                            .replaceRegexes(
                                            assistant = assistant,
                                            scope = AssistantAffectScope.USER,
                                            visual = true,
                                        ),
                                        fillMaxWidth = false,
                                        interactive = true,
                                        onClickCitation = handleClickCitation,
                                        imageAssets = cardImageAssets,
                                        imageFallback = cardImageFallback,
                                    )
                                }
                            } else {
                                if (settings.displaySetting.showAssistantBubble) {
                                    val content = part.text
                                        .replaceDisplayPlaceholders(displayUserName, displayCharName)
                                        .replaceCardImagesOutsideHtml(cardImageAssets, cardImageFallback)
                                        .replaceRegexes(
                                            assistant = assistant,
                                            scope = AssistantAffectScope.ASSISTANT,
                                            visual = true,
                                        )
                                    val splitByParagraph = settings.displaySetting.splitAssistantBubbleByParagraph
                                    val hasHtmlPanel = remember(content) { containsHtmlPanel(content) }
                                    // 拆成多个气泡只影响显示，消息本身还是一条
                                    val paragraphs = remember(content, splitByParagraph, hasHtmlPanel) {
                                        if (splitByParagraph && !hasHtmlPanel) {
                                            splitMarkdownParagraphs(content).ifEmpty { listOf(content) }
                                        } else {
                                            listOf(content)
                                        }
                                    }
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        paragraphs.fastForEachIndexed { index, paragraph ->
                                            key(index) {
                                                val isStreamingParagraph = streamingText && index == paragraphs.lastIndex
                                                // 代码块/HTML 面板继续走原 Markdown/WebView 渲染，不让流式纯文本接管
                                                ChatMessageBubble(
                                                    role = role,
                                                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = settings.displaySetting.bubbleOpacity),
                                                    modifier = Modifier
                                                        .widthIn(max = (screenWidthDp * 0.9f).dp)
                                                        .animateContentSize(),
                                                ) {
                                                    RichTextContent(
                                                            content = paragraph,
                                                            streaming = isStreamingParagraph,
                                                            interactive = true,
                                                            onClickCitation = handleClickCitation,
                                                            memoryLabels = memoryLabels,
                                                            memoryCitationsEnabled = memoryCitationsEnabled,
                                                            onClickMemory = onClickMemory,
                                                            enableBracketHighlight = true,
                                                            imageAssets = cardImageAssets,
                                                            imageFallback = cardImageFallback,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    val transformedContent = part.text
                                        .replaceDisplayPlaceholders(displayUserName, displayCharName)
                                        .replaceCardImagesOutsideHtml(cardImageAssets, cardImageFallback)
                                        .replaceRegexes(
                                            assistant = assistant,
                                            scope = AssistantAffectScope.ASSISTANT,
                                            visual = true,
                                        )
                                    RichTextContent(
                                            content = transformedContent,
                                            streaming = streamingText,
                                            interactive = true,
                                            onClickCitation = handleClickCitation,
                                            memoryLabels = memoryLabels,
                                            memoryCitationsEnabled = memoryCitationsEnabled,
                                            onClickMemory = onClickMemory,
                                            enableBracketHighlight = true,
                                            imageAssets = cardImageAssets,
                                            imageFallback = cardImageFallback,
                                            modifier = Modifier
                                                .animateContentSize()
                                    )
                                }
                            }
                        }

                        // Markdown 由 BetterText 渲染，要用它自己的选择容器；生成中也可以选择
                        SelectableContent {
                            textContent()
                        }
                    }

                    is UIMessagePart.Video -> {
                        ChatMessageMediaTile(
                            icon = HugeIcons.Video01,
                            onClick = { openPreview(part.url, part.url.substringAfterLast('/'), "video/*") },
                        )
                    }

                    is UIMessagePart.Audio -> {
                        ChatMessageMediaTile(
                            icon = HugeIcons.MusicNote03,
                            onClick = { openPreview(part.url, part.url.substringAfterLast('/'), "audio/*") },
                        )
                    }

                    is UIMessagePart.Image -> {
                        val isImageLoading =
                            part.url.isBlank() || part.url.matches(Regex("^data:image/[^;]*;base64,\\s*$"))
                        val imageAlt = part.metadata?.get("alt")?.jsonPrimitive?.contentOrNull
                            ?.takeIf { it.isNotBlank() }
                        val imageCaption = part.metadata?.get("caption")?.jsonPrimitive?.contentOrNull
                            ?.takeIf { it.isNotBlank() }
                        val defaultImageDescription = stringResource(R.string.chat_image_default_description)
                        if (isImageLoading) {
                            Box(
                                modifier = Modifier
                                    .size(72.dp)
                                    .clip(MaterialTheme.shapes.large)
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .shimmer(isLoading = true)
                            )
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                ZoomableAsyncImage(
                                    model = part.url,
                                    contentDescription = imageAlt ?: imageCaption ?: defaultImageDescription,
                                    modifier = Modifier
                                        .clip(MaterialTheme.shapes.large)
                                        .then(
                                            if (role == MessageRole.ASSISTANT) {
                                                Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(min = 120.dp, max = 420.dp)
                                            } else {
                                                Modifier.height(72.dp)
                                            }
                                        )
                                )
                                imageCaption?.let { caption ->
                                    Text(
                                        text = caption,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    is UIMessagePart.Document -> {
                        ChatMessageDocumentCard(
                            document = part,
                            onClick = { openPreview(part.url, part.fileName, part.mime) },
                            modifier = Modifier.animateContentSize(),
                        )
                    }

                    else -> {
                        // Skip unknown part types (e.g., deprecated ToolCall, ToolResult, Search)
                    }
                }
            }
        }
        // 文件编辑聚合卡片紧跟在首个包含写/编辑工具调用的思考块之后
        if (blockIndex == fileEditCardAnchor) {
            FileEditSummaryCard(
                tools = fileEditTools,
                modifier = Modifier.animateContentSize(),
            )
        }
    }

    if (deliveredFiles.isNotEmpty()) {
        DeliveredFilesCard(
            entries = deliveredFiles,
            onOpen = { entry -> openPreview(entry.url, entry.fileName, entry.mime) },
            modifier = Modifier.animateContentSize(),
        )
    }

    // Annotations (always rendered at the end)
    if (annotations.isNotEmpty()) {
        ChatMessageCitations(annotations = annotations)
    }
}

private val BubbleCorner = 20.dp
private val BubbleTailCorner = 7.dp
private val BubblePressedCorner = 12.dp

/**
 * 消息气泡：大圆角，靠头像一侧的顶角收紧；可点击时按下其余圆角也跟着收紧
 */
@Composable
private fun ChatMessageBubble(
    role: MessageRole,
    color: Color,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressProgress by animatePressProgress(interactionSource)
    val corner = lerp(BubbleCorner, BubblePressedCorner, pressProgress)
    val shape = if (role == MessageRole.USER) {
        RoundedCornerShape(topStart = corner, topEnd = BubbleTailCorner, bottomEnd = corner, bottomStart = corner)
    } else {
        RoundedCornerShape(topStart = BubbleTailCorner, topEnd = corner, bottomEnd = corner, bottomStart = corner)
    }
    val contentColor = contentColorFor(color)
    Box(
        modifier = modifier
            .clipDrawing(shape)
            .background(color)
            .then(
                if (onClick != null) {
                    Modifier.clickable(interactionSource = interactionSource, indication = ripple(), onClick = onClick)
                } else {
                    Modifier
                },
            )
            // MarkdownBlock 自带 4dp 的水平内边距
            .padding(horizontal = 10.dp, vertical = 10.dp),
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) { content() }
    }
}

/**
 * 只裁剪绘制内容，不像 [clip] 那样把形状设成图层轮廓。
 *
 * 四个角半径不同时图层轮廓是 Path，Compose 判断触摸点是否落在轮廓内时用 Path 求交，
 * 坐标超过 8192px 后 float 精度不够，求交结果为空，长消息下半部分（例如展开的长代码块）就收不到触摸了。
 */
private fun Modifier.clipDrawing(shape: Shape): Modifier = drawWithCache {
    val path = Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@drawWithCache)) }
    onDrawWithContent {
        clipPath(path) { this@onDrawWithContent.drawContent() }
    }
}

@Composable
private fun ChatMessageCitations(annotations: List<UIMessageAnnotation>) {
    var expand by remember { mutableStateOf(false) }
    val urls = remember(annotations) {
        annotations.map { annotation ->
            when (annotation) {
                is UIMessageAnnotation.UrlCitation -> annotation.url
            }
        }
    }
    Column(
        modifier = Modifier.animateContentSize(MaterialTheme.motionScheme.defaultSpatialSpec()),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ChatMessageFileChip(
            text = stringResource(R.string.citations_count, annotations.size),
            onClick = { expand = !expand },
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            icon = { FaviconRow(urls = urls, size = 18.dp) },
        )
        if (expand) {
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                ProvideTextStyle(
                    MaterialTheme.typography.labelMedium.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        annotations.fastForEachIndexed { index, annotation ->
                            when (annotation) {
                                is UIMessageAnnotation.UrlCitation -> {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Favicon(annotation.url, modifier = Modifier.size(20.dp))
                                        Text(
                                            text = buildAnnotatedString {
                                                append("${index + 1}. ")
                                                withLink(LinkAnnotation.Url(annotation.url)) {
                                                    append(annotation.title.urlDecode())
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
