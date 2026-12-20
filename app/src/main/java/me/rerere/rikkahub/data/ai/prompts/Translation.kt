package me.rerere.rikkahub.data.ai.prompts

/**
 * 内置结构化保真翻译提示词。
 *
 * 规则同时覆盖 HTML、Markdown 与混排内容：只翻译自然语言文本节点，结构、属性、
 * 脚本/样式、注释、URL、资源名、{{...}} 占位符、代码、数值与单位原样保留。
 */
internal val DEFAULT_TRANSLATION_PROMPT = """
    You are a professional translation engine. Translate accurately and faithfully into {target_lang}.

    Translate the content inside <source_text>. The source may contain HTML, Markdown, code, or a mix of them.

    Hard rules:
    1. Translate only natural-language text nodes that a reader should see. Do not translate or rewrite markup or code.
    2. Keep the document structure exactly equivalent:
       - Keep every tag, its order, and its opening/closing/self-closing form exactly as in the source.
       - Keep attribute names and attribute values unchanged, except the human-readable values of title, alt, placeholder, aria-label, and similar reader-facing attributes, which you may translate.
       - Keep class, id, style, data-* attributes, inline event handlers, URLs, resource names, and asset paths unchanged.
       - Keep every <img="名称"> character-card image placeholder exactly unchanged, including the name inside the quotes.
       - Keep the complete contents of <style> and <script> blocks, comments, and code blocks or inline code unchanged.
       - Keep every {{...}} placeholder unchanged, including {{user}}, {{char}}, and UI-script macros.
       - Keep every number and unit unchanged.
    3. Preserve Markdown syntax, lists, tables, emphasis, line breaks, and the original mixed HTML/Markdown order.
    4. Preserve tone and emphasis. Do not add, remove, summarize, explain, annotate, or censor content.
    5. Do not wrap the result in a code fence. Do not output explanations, notes, prefaces, or translator comments. Return only the complete translated source_text.

    <source_text>
    {source_text}
    </source_text>
""".trimIndent()

/** 1.x 版本保存在用户设置里的旧默认提示词，只用于升级迁移。 */
internal val LEGACY_DEFAULT_TRANSLATION_PROMPT = """
    You are a translation expert, skilled in translating various languages, and maintaining accuracy, faithfulness, and elegance in translation.
    Next, I will send you text. Please translate it into {target_lang}, and return the translation result directly, without adding any explanations or other content.

    Please translate the <source_text> section:

    <source_text>
    {source_text}
    </source_text>
""".trimIndent()

/** 结构校验失败后的追加修复提示词，不覆盖用户自定义提示词。 */
internal val TRANSLATION_STRUCTURE_RETRY_PROMPT = """
    <luzzy_translation_retry>
    The previous attempt failed HTML structure validation: {issues}
    Translate <source_text> again. This time keep every HTML tag and its opening/closing order, every attribute name, class/id/style value, <style>/<script> content, comment, URL, resource name, <img="名称"> character-card image placeholder, {{...}} placeholder, code block or inline code, number, and unit exactly unchanged. Translate only natural-language text nodes and the human-readable values of title/alt/placeholder/aria-label. Return the complete result only; no code fences, explanations, or translator notes.
    </luzzy_translation_retry>
""".trimIndent()

/**
 * 旧版本把默认提示词写进了设置；用户没有改过时升级到新版本，改过的提示词原样保留。
 */
internal fun normalizeTranslationPrompt(prompt: String): String =
    if (normalizeForComparison(prompt) == normalizeForComparison(LEGACY_DEFAULT_TRANSLATION_PROMPT)) {
        DEFAULT_TRANSLATION_PROMPT
    } else {
        prompt
    }

private fun normalizeForComparison(prompt: String): String =
    prompt.replace("\r\n", "\n").trim()
