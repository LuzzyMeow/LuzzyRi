package me.rerere.rikkahub.data.ai.translation

enum class TranslationContentMode {
    /** 与原文共用 RichTextContent：HTML 面板、Markdown、图片与 UI 脚本样式都生效。 */
    RICH_TEXT,

    /** 关闭 HTML 面板渲染，或原文本身不是 HTML 面板时，只显示纯文本/普通 Markdown。 */
    PLAIN_TEXT,

    /** 结构校验失败：原文 HTML 原样渲染，译文以纯文本并列显示。 */
    DEGRADED,
}

fun decideTranslationContentMode(
    originalContent: String?,
    renderHtmlPanels: Boolean,
    validation: TranslationValidationResult?,
): TranslationContentMode {
    val sourceIsHtmlRich = originalContent != null && TranslationStructureValidator.isHtmlRich(originalContent)
    if (sourceIsHtmlRich && validation != null && !validation.passed) {
        return TranslationContentMode.DEGRADED
    }
    // 尚未完成校验时先按纯文本显示，绝不把可能损坏的 HTML 提前交给渲染器。
    if (sourceIsHtmlRich && validation == null) {
        return TranslationContentMode.PLAIN_TEXT
    }
    if (!renderHtmlPanels && sourceIsHtmlRich) {
        return TranslationContentMode.PLAIN_TEXT
    }
    return TranslationContentMode.RICH_TEXT
}
