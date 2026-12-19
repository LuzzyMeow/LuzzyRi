package me.rerere.rikkahub.ui.components.message

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import me.rerere.ai.core.MessageRole
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.ArrowUp01
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.LanguageCircle
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.ai.translation.TranslationContentMode
import me.rerere.rikkahub.data.ai.translation.TranslationStructureIssueKind
import me.rerere.rikkahub.data.ai.translation.TranslationStructureValidator
import me.rerere.rikkahub.data.ai.translation.TranslationValidationResult
import me.rerere.rikkahub.data.ai.translation.decideTranslationContentMode
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantAffectScope
import me.rerere.rikkahub.data.model.replaceRegexes
import me.rerere.rikkahub.ui.components.ai.TranslationLanguages
import me.rerere.rikkahub.ui.components.ai.translationLanguageName
import me.rerere.rikkahub.ui.components.richtext.LocalUiScriptRevision
import me.rerere.rikkahub.ui.components.richtext.LocalUiScriptTransform
import me.rerere.rikkahub.ui.components.richtext.RichTextContent
import me.rerere.rikkahub.ui.components.richtext.SelectableContent
import me.rerere.rikkahub.ui.components.richtext.splitRichSegments
import java.util.Locale

@Composable
fun LanguageSelectionDialog(
    onLanguageSelected: (Locale) -> Unit,
    onClearTranslation: () -> Unit = {},
    onDismissRequest: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 标题
            Text(
                text = stringResource(R.string.translation_language_selection_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.fillMaxWidth()
            )

            // 语言列表
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(TranslationLanguages) { language ->
                    Card(
                        onClick = {
                            onLanguageSelected(language)
                        },
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            modifier = Modifier
                                .padding(16.dp)
                                .fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = HugeIcons.LanguageCircle,
                                contentDescription = null,
                                modifier = Modifier.size(24.dp)
                            )
                            Text(
                                text = translationLanguageName(language),
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                    }
                }

                item {
                    Card(
                        onClick = {
                            onClearTranslation()
                        },
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            modifier = Modifier
                                .padding(16.dp)
                                .fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = HugeIcons.Cancel01,
                                contentDescription = null,
                            )
                            Text(
                                text = stringResource(R.string.translation_clear),
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CollapsibleTranslationText(
    content: String,
    onClickCitation: (String) -> Unit,
    imageAssets: Map<String, String> = emptyMap(),
    imageFallback: String? = null,
    originalContent: String? = null,
    renderHtmlPanels: Boolean = true,
    assistant: Assistant? = null,
    role: MessageRole = MessageRole.ASSISTANT,
    messageId: String? = null,
    userName: String = "user",
    charName: String = "assistant",
) {
    if (content.isBlank()) return

    var isCollapsed by remember { mutableStateOf(false) }
    val translatingText = stringResource(R.string.translating)
    val isTranslating = content == translatingText

    // 译文也要跑一遍 UI 脚本的 editdisplay；和原文变换撞上时 UiScriptSession 会丢弃重入，
    // 这里稍后重试一次，避免译文面板缺少脚本注入的样式或图片。
    val uiScriptTransform = LocalUiScriptTransform.current
    val uiScriptRevision = LocalUiScriptRevision.current
    var scriptedContent by remember(content) { mutableStateOf(content) }
    LaunchedEffect(content, uiScriptRevision, uiScriptTransform, messageId, isTranslating) {
        val transform = uiScriptTransform
        if (transform == null || messageId == null || isTranslating) {
            scriptedContent = content
            return@LaunchedEffect
        }
        var next = transform(messageId, content)
        if (next == content) {
            delay(60)
            next = transform(messageId, content)
        }
        scriptedContent = next
    }

    val displayContent = remember(
        scriptedContent,
        userName,
        charName,
        imageAssets,
        imageFallback,
        assistant,
        role,
    ) {
        scriptedContent
            .replaceDisplayPlaceholders(userName, charName)
            .replaceCardImagesOutsideHtml(imageAssets, imageFallback)
            .replaceRegexes(
                assistant = assistant,
                scope = if (role == MessageRole.USER) AssistantAffectScope.USER else AssistantAffectScope.ASSISTANT,
                visual = true,
            )
    }
    val displayOriginal = remember(
        originalContent,
        userName,
        charName,
        imageAssets,
        imageFallback,
        assistant,
        role,
    ) {
        originalContent
            ?.replaceDisplayPlaceholders(userName, charName)
            ?.replaceCardImagesOutsideHtml(imageAssets, imageFallback)
            ?.replaceRegexes(
                assistant = assistant,
                scope = if (role == MessageRole.USER) AssistantAffectScope.USER else AssistantAffectScope.ASSISTANT,
                visual = true,
            )
    }

    val sourceIsHtmlRich = remember(originalContent) {
        originalContent != null && TranslationStructureValidator.isHtmlRich(originalContent)
    }
    var validation by remember(content, originalContent) {
        mutableStateOf<TranslationValidationResult?>(null)
    }
    LaunchedEffect(content, originalContent, sourceIsHtmlRich, isTranslating) {
        if (!sourceIsHtmlRich || isTranslating) {
            validation = null
            return@LaunchedEffect
        }
        // 流式更新期间先按富文本渲染；内容稳定后再判断是否需要降级，
        // 避免每个 token 都触发一次“失败”横幅。
        delay(350)
        validation = TranslationStructureValidator.validate(originalContent!!, content)
    }
    val contentMode = decideTranslationContentMode(
        originalContent = originalContent,
        renderHtmlPanels = renderHtmlPanels,
        validation = validation,
    )

    Spacer(modifier = Modifier.height(12.dp))

    HorizontalDivider(
        modifier = Modifier.padding(vertical = 8.dp),
        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
    )

    // Translation title and collapse button
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = HugeIcons.LanguageCircle,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            Text(
                text = stringResource(R.string.translation_text),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )
        }

        // 折叠/展开按钮
        IconButton(
            onClick = { isCollapsed = !isCollapsed },
            modifier = Modifier.size(32.dp)
        ) {
            Icon(
                imageVector = if (isCollapsed) HugeIcons.ArrowDown01 else HugeIcons.ArrowUp01,
                contentDescription = if (isCollapsed) stringResource(R.string.expand_translation) else stringResource(
                    R.string.collapse_translation
                ),
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    // Translation content (collapsible)
    AnimatedVisibility(
        visible = !isCollapsed,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut()
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
            ),
            shape = MaterialTheme.shapes.medium
        ) {
            if (isTranslating) {
                // Show loading animation for translation
                Row(
                    modifier = Modifier
                        .padding(12.dp)
                        .fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )

                    val infiniteTransition = rememberInfiniteTransition(label = "loading")
                    val alpha by infiniteTransition.animateFloat(
                        initialValue = 0.3f,
                        targetValue = 1f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(1000, easing = LinearEasing),
                            repeatMode = RepeatMode.Reverse
                        ),
                        label = "alpha"
                    )

                    Text(
                        text = stringResource(R.string.translating),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.graphicsLayer(alpha = alpha)
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .padding(12.dp)
                        .fillMaxWidth()
                        .animateContentSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    when (contentMode) {
                        TranslationContentMode.DEGRADED -> DegradedTranslationContent(
                            displayOriginal = displayOriginal,
                            displayContent = displayContent,
                            validation = validation,
                            onClickCitation = onClickCitation,
                        )

                        TranslationContentMode.PLAIN_TEXT -> Text(
                            text = TranslationStructureValidator.plainTextFromHtml(displayContent),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        TranslationContentMode.RICH_TEXT -> SelectableContent {
                            RichTextContent(
                                content = displayContent,
                                onClickCitation = onClickCitation,
                                interactive = true,
                                enableBracketHighlight = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DegradedTranslationContent(
    displayOriginal: String?,
    displayContent: String,
    validation: TranslationValidationResult?,
    onClickCitation: (String) -> Unit,
) {
    val issueLabels = mapOf(
        TranslationStructureIssueKind.TAG_SEQUENCE to stringResource(R.string.luzzy_translation_issue_tags),
        TranslationStructureIssueKind.ATTRIBUTE_SET to stringResource(R.string.luzzy_translation_issue_attributes),
        TranslationStructureIssueKind.CLASS_SET to stringResource(R.string.luzzy_translation_issue_classes),
        TranslationStructureIssueKind.ID_SET to stringResource(R.string.luzzy_translation_issue_ids),
        TranslationStructureIssueKind.STYLE_SET to stringResource(R.string.luzzy_translation_issue_styles),
        TranslationStructureIssueKind.RAW_BLOCK to stringResource(R.string.luzzy_translation_issue_raw_blocks),
        TranslationStructureIssueKind.COMMENT_SET to stringResource(R.string.luzzy_translation_issue_comments),
        TranslationStructureIssueKind.PLACEHOLDER_SET to stringResource(R.string.luzzy_translation_issue_placeholders),
        TranslationStructureIssueKind.RESOURCE_SET to stringResource(R.string.luzzy_translation_issue_resources),
        TranslationStructureIssueKind.NUMBER_UNIT_SET to stringResource(R.string.luzzy_translation_issue_numbers),
    )
    val issueSummaryFormat = stringResource(R.string.luzzy_translation_issue_summary)
    val reasonParts = buildList {
        validation?.issues?.take(4)?.forEach { issue ->
            val label = issueLabels[issue.kind] ?: issue.kind.name
            add(
                issueSummaryFormat
                    .replace("%1\$s", label)
                    .replace("%2\$s", issue.detail)
            )
        }
    }
    val reason = reasonParts.joinToString("；")

    Text(
        text = stringResource(R.string.luzzy_translation_degraded_title),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.error,
        fontWeight = FontWeight.SemiBold,
    )
    if (reason.isNotBlank()) {
        Text(
            text = stringResource(R.string.luzzy_translation_degraded_reason, reason),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
    Text(
        text = stringResource(R.string.luzzy_translation_original_html),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
    )
    if (!displayOriginal.isNullOrBlank()) {
        SelectableContent {
            RichTextContent(
                content = displayOriginal,
                onClickCitation = onClickCitation,
                interactive = true,
                enableBracketHighlight = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    Text(
        text = stringResource(R.string.luzzy_translation_plain_text),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
    )
    Text(
        text = TranslationStructureValidator.plainTextFromHtml(displayContent),
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * HTML 面板里的 `<img="名称">` 由面板自己的资源解析器处理，只有面板外的 Markdown
 * 才需要换成 Markdown 图片；否则译文里的卡图占位符会被降级成文本。
 */
private fun String.replaceCardImagesOutsideHtml(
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
