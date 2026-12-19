package me.rerere.rikkahub.data.ai.translation

import org.jsoup.Jsoup
import java.util.Locale

enum class TranslationStructureIssueKind {
    TAG_SEQUENCE,
    ATTRIBUTE_SET,
    CLASS_SET,
    ID_SET,
    STYLE_SET,
    RAW_BLOCK,
    COMMENT_SET,
    PLACEHOLDER_SET,
    RESOURCE_SET,
    NUMBER_UNIT_SET,
}

data class TranslationStructureIssue(
    val kind: TranslationStructureIssueKind,
    val detail: String,
)

data class TranslationValidationResult(
    val passed: Boolean,
    val issues: List<TranslationStructureIssue> = emptyList(),
) {
    val summary: String
        get() = issues.joinToString("; ") { it.detail }
}

/**
 * 只读的结构校验器：比较原文与译文的 HTML 骨架是否一致。
 *
 * 不解析、不改写译文；调用方在失败后应避免把译文交给 HTML 渲染器。
 */
object TranslationStructureValidator {
    private val HTML_TAG_NAMES = setOf(
        "a", "abbr", "address", "area", "article", "aside", "audio", "b", "base", "bdi", "bdo",
        "blockquote", "body", "br", "button", "canvas", "caption", "cite", "code", "col", "colgroup",
        "datalist", "dd", "del", "details", "dfn", "dialog", "div", "dl", "dt", "em", "embed",
        "fieldset", "figcaption", "figure", "footer", "form", "h1", "h2", "h3", "h4", "h5", "h6",
        "head", "header", "hr", "html", "i", "iframe", "img", "input", "ins", "kbd", "label", "legend",
        "li", "link", "main", "map", "mark", "menu", "meta", "meter", "nav", "noscript", "object",
        "ol", "optgroup", "option", "output", "p", "param", "picture", "pre", "progress", "q", "rp",
        "rt", "ruby", "s", "samp", "script", "section", "select", "slot", "small", "source", "span",
        "strong", "style", "sub", "summary", "sup", "svg", "table", "tbody", "td", "template",
        "textarea", "tfoot", "th", "thead", "time", "title", "tr", "track", "u", "ul", "var", "video",
        "wbr",
    )
    private val COMMENT_REGEX = Regex("""<!--([\s\S]*?)-->""")
    // Android ICU 不接受未转义的 `}}`，必须写成 `\}\}`。
    private val PLACEHOLDER_REGEX = Regex("""\{\{[^{}]*\}\}""")
    private val CARD_IMAGE_REGEX = Regex("""<img\s*=\s*"([^"]+)"\s*/?>""", RegexOption.IGNORE_CASE)
    private val CSS_URL_REGEX = Regex("""url\(\s*(['"]?)(.*?)\1\s*\)""", RegexOption.IGNORE_CASE)
    private val RESOURCE_ATTRIBUTES = setOf("src", "href", "poster", "data-src", "xlink:href")
    private val READABLE_ATTRIBUTES = setOf("title", "alt", "placeholder", "aria-label")
    private val CODE_FENCE_LINE = Regex("""^\s*(```|~~~)""")
    private val INLINE_CODE = Regex("""`[^`\n]*`""")
    private val AMBIGUOUS_WORD_UNITS = setOf("in", "s", "m", "h", "g", "l", "a", "v", "w", "ft")
    private val UNIT_PATTERN = listOf(
        "km/h", "m/s", "mAh", "kHz", "MHz", "GHz", "km", "cm", "mm", "kg", "mg", "μg", "mL",
        "ml", "GB", "MB", "KB", "TB", "Hz", "kW", "W", "mA", "V", "A", "h", "min", "ms", "s",
        "px", "pt", "em", "rem", "fps", "dpi", "rpm", "mph", "ft", "in", "oz", "lb", "L", "l",
        "g", "m", "%", "‰", "°C", "°F", "℃", "℉",
    ).joinToString("|") { Regex.escape(it) }
    private val NUMBER_UNIT_REGEX = Regex(
        """(?<![A-Za-z0-9_])([+-]?(?:\d{1,3}(?:[,，]\d{3})+|\d+)(?:[.,]\d+)?)(?:\s*($UNIT_PATTERN))?(?![A-Za-z0-9_])""",
        RegexOption.IGNORE_CASE,
    )

    fun isHtmlRich(text: String): Boolean {
        if (text.isBlank()) return false
        return scanTags(stripMarkdownCode(text)).any { it.name in HTML_TAG_NAMES }
    }

    fun validate(source: String, translated: String): TranslationValidationResult {
        if (!isHtmlRich(source)) return TranslationValidationResult(passed = true)

        val issues = mutableListOf<TranslationStructureIssue>()
        val sourceTags = scanTags(source).filter { it.name in HTML_TAG_NAMES }
        val translatedTags = scanTags(translated).filter { it.name in HTML_TAG_NAMES }

        compareTagSequence(issues, sourceTags, translatedTags)
        compareSets(issues, TranslationStructureIssueKind.ATTRIBUTE_SET, "attribute", attributeNames(sourceTags), attributeNames(translatedTags))
        compareSets(issues, TranslationStructureIssueKind.CLASS_SET, "class", classSet(sourceTags), classSet(translatedTags))
        compareSets(issues, TranslationStructureIssueKind.ID_SET, "id", idSet(sourceTags), idSet(translatedTags))
        compareLists(issues, TranslationStructureIssueKind.STYLE_SET, "style", styleValues(sourceTags), styleValues(translatedTags))
        compareLists(issues, TranslationStructureIssueKind.RAW_BLOCK, "style/script", rawBlocks(source), rawBlocks(translated))
        compareLists(issues, TranslationStructureIssueKind.COMMENT_SET, "comment", comments(source), comments(translated))
        compareLists(issues, TranslationStructureIssueKind.PLACEHOLDER_SET, "placeholder", placeholders(source), placeholders(translated))
        compareLists(issues, TranslationStructureIssueKind.RESOURCE_SET, "resource", resources(source, sourceTags), resources(translated, translatedTags))
        compareLists(issues, TranslationStructureIssueKind.NUMBER_UNIT_SET, "number/unit", numbersWithUnits(source), numbersWithUnits(translated))

        return TranslationValidationResult(passed = issues.isEmpty(), issues = issues)
    }

    /** 降级显示用：去掉标签、脚本与样式，保留可读文本。 */
    fun plainTextFromHtml(html: String): String {
        if (html.isBlank()) return ""
        return runCatching {
            val document = Jsoup.parseBodyFragment(html)
            document.select("script, style").remove()
            document.body().wholeText().trim()
        }.getOrElse { html }
    }

    private fun stripMarkdownCode(text: String): String {
        val result = StringBuilder()
        var inFence = false
        text.lineSequence().forEach { line ->
            val trimmed = line.trimStart()
            if (CODE_FENCE_LINE.containsMatchIn(trimmed)) {
                inFence = !inFence
                result.append('\n')
            } else if (!inFence) {
                result.append(line).append('\n')
            }
        }
        return result.toString().replace(INLINE_CODE, " ")
    }

    private data class TagToken(
        val name: String,
        val closing: Boolean,
        val selfClosing: Boolean,
        val attributes: Map<String, String>,
    ) {
        val signature: String
            get() = when {
                closing -> "</$name>"
                selfClosing -> "<$name/>"
                else -> "<$name>"
            }
    }

    private data class ParsedTag(
        val token: TagToken,
        val end: Int,
    )

    private fun scanTags(html: String): List<TagToken> {
        val tokens = mutableListOf<TagToken>()
        var index = 0
        while (index < html.length) {
            val start = html.indexOf('<', index)
            if (start < 0) break
            if (html.startsWith("<!--", start)) {
                val end = html.indexOf("-->", start + 4)
                index = if (end < 0) html.length else end + 3
                continue
            }
            if (html.startsWith("<![CDATA[", start)) {
                val end = html.indexOf("]]>", start + 9)
                index = if (end < 0) html.length else end + 3
                continue
            }
            if (html.startsWith("<!", start) || html.startsWith("<?", start)) {
                val end = html.indexOf('>', start + 1)
                index = if (end < 0) html.length else end + 1
                continue
            }

            val parsed = parseTag(html, start)
            if (parsed == null) {
                index = start + 1
                continue
            }
            tokens += parsed.token
            index = parsed.end

            // <script>/<style> 的正文不是标签，跳过去避免把其中的比较符和模板串扫成标签
            if (!parsed.token.closing &&
                !parsed.token.selfClosing &&
                (parsed.token.name == "script" || parsed.token.name == "style")
            ) {
                val closeStart = indexOfClosingTag(html, index, parsed.token.name)
                if (closeStart >= 0) index = closeStart
            }
        }
        return tokens
    }

    private fun parseTag(html: String, start: Int): ParsedTag? {
        var index = start + 1
        if (index >= html.length) return null

        var closing = false
        if (html[index] == '/') {
            closing = true
            index++
        }
        if (index >= html.length || !html[index].isLetter()) return null

        val nameStart = index
        while (index < html.length && isTagNameChar(html[index])) index++
        val name = html.substring(nameStart, index).lowercase(Locale.ROOT)
        if (name !in HTML_TAG_NAMES) return null
        if (index < html.length && !html[index].isWhitespace() && html[index] != '>' && html[index] != '/') {
            return null
        }

        val attributes = linkedMapOf<String, String>()
        var selfClosing = false
        while (index < html.length) {
            val char = html[index]
            if (char == '>') {
                var previous = index - 1
                while (previous > start && html[previous].isWhitespace()) previous--
                if (previous >= start && html[previous] == '/') selfClosing = true
                index++
                break
            }
            if (char == '/' && index + 1 < html.length && html[index + 1] == '>') {
                selfClosing = true
                index += 2
                break
            }
            if (char.isWhitespace()) {
                index++
                continue
            }

            val attributeStart = index
            while (index < html.length &&
                !html[index].isWhitespace() &&
                html[index] != '=' &&
                html[index] != '>' &&
                html[index] != '/'
            ) {
                index++
            }
            if (index == attributeStart) {
                index++
                continue
            }
            val attributeName = html.substring(attributeStart, index).lowercase(Locale.ROOT)
            while (index < html.length && html[index].isWhitespace()) index++

            var value = ""
            if (index < html.length && html[index] == '=') {
                index++
                while (index < html.length && html[index].isWhitespace()) index++
                if (index < html.length && (html[index] == '"' || html[index] == '\'')) {
                    val quote = html[index]
                    index++
                    val valueStart = index
                    while (index < html.length && html[index] != quote) index++
                    value = html.substring(valueStart, index)
                    if (index < html.length) index++
                } else {
                    val valueStart = index
                    while (index < html.length && !html[index].isWhitespace() && html[index] != '>') index++
                    value = html.substring(valueStart, index)
                }
            }
            attributes[attributeName] = value
        }

        return ParsedTag(
            token = TagToken(
                name = name,
                closing = closing,
                selfClosing = selfClosing,
                attributes = attributes,
            ),
            end = index,
        )
    }

    private fun isTagNameChar(char: Char): Boolean =
        char.isLetterOrDigit() || char == '-' || char == '_'

    private fun indexOfClosingTag(html: String, from: Int, name: String): Int {
        var index = from
        while (index < html.length) {
            val start = html.indexOf("</", index, ignoreCase = true)
            if (start < 0) return -1
            var cursor = start + 2
            if (cursor + name.length <= html.length &&
                html.regionMatches(cursor, name, 0, name.length, ignoreCase = true)
            ) {
                val after = cursor + name.length
                if (after >= html.length || html[after].isWhitespace() || html[after] == '>') {
                    return start
                }
            }
            index = start + 2
        }
        return -1
    }

    private fun compareTagSequence(
        issues: MutableList<TranslationStructureIssue>,
        source: List<TagToken>,
        translated: List<TagToken>,
    ) {
        val sourceSignatures = source.map { it.signature }
        val translatedSignatures = translated.map { it.signature }
        if (sourceSignatures == translatedSignatures) return
        issues += TranslationStructureIssue(
            kind = TranslationStructureIssueKind.TAG_SEQUENCE,
            detail = diffDetail(sourceSignatures, translatedSignatures),
        )
    }

    private fun compareSets(
        issues: MutableList<TranslationStructureIssue>,
        kind: TranslationStructureIssueKind,
        label: String,
        source: Set<String>,
        translated: Set<String>,
    ) {
        if (source == translated) return
        val missing = (source - translated).sorted().take(6)
        val extra = (translated - source).sorted().take(6)
        issues += TranslationStructureIssue(
            kind = kind,
            detail = "$label missing=$missing extra=$extra",
        )
    }

    private fun compareLists(
        issues: MutableList<TranslationStructureIssue>,
        kind: TranslationStructureIssueKind,
        label: String,
        source: List<String>,
        translated: List<String>,
    ) {
        if (source == translated) return
        issues += TranslationStructureIssue(
            kind = kind,
            detail = "$label ${diffDetail(source, translated)}",
        )
    }

    private fun diffDetail(source: List<String>, translated: List<String>): String {
        val missing = source.toMutableList()
        translated.forEach { missing.remove(it) }
        val extra = translated.toMutableList()
        source.forEach { extra.remove(it) }
        return buildString {
            if (missing.isNotEmpty()) append("missing=").append(missing.take(6))
            if (extra.isNotEmpty()) {
                if (isNotEmpty()) append(" ")
                append("extra=").append(extra.take(6))
            }
        }.ifEmpty { "sequence changed" }
    }

    private fun attributeNames(tokens: List<TagToken>): Set<String> =
        tokens.flatMapTo(linkedSetOf()) { it.attributes.keys }

    private fun classSet(tokens: List<TagToken>): Set<String> =
        tokens.flatMapTo(linkedSetOf()) { token ->
            token.attributes["class"].orEmpty().split(Regex("\\s+")).filter { it.isNotBlank() }
        }

    private fun idSet(tokens: List<TagToken>): Set<String> =
        tokens.mapNotNullTo(linkedSetOf()) { it.attributes["id"]?.takeIf(String::isNotBlank) }

    private fun styleValues(tokens: List<TagToken>): List<String> =
        tokens.mapNotNull { token ->
            token.attributes["style"]?.replace(Regex("\\s+"), " ")?.trim()?.takeIf { it.isNotEmpty() }
        }.sorted()

    private fun rawBlocks(html: String): List<String> =
        listOf("style", "script").flatMap { tag ->
            Regex("<$tag\\b[^>]*>([\\s\\S]*?)</$tag\\s*>", RegexOption.IGNORE_CASE)
                .findAll(html)
                .map { it.groupValues[1] }
                .toList()
        }.sorted()

    private fun comments(html: String): List<String> =
        COMMENT_REGEX.findAll(html).map { it.groupValues[1] }.toList().sorted()

    private fun placeholders(text: String): List<String> =
        PLACEHOLDER_REGEX.findAll(text).map { it.value }.toList().sorted()

    private fun resources(text: String, tokens: List<TagToken>): List<String> {
        val values = mutableListOf<String>()
        CARD_IMAGE_REGEX.findAll(text).forEach { values += it.groupValues[1] }
        tokens.forEach { token ->
            token.attributes.forEach { (name, value) ->
                if (name in RESOURCE_ATTRIBUTES && value.isNotBlank()) values += value.trim()
            }
            token.attributes["style"]?.let { style ->
                CSS_URL_REGEX.findAll(style).forEach { match ->
                    match.groupValues[2].trim().takeIf { it.isNotEmpty() }?.let(values::add)
                }
            }
        }
        return values.sorted()
    }

    private fun numbersWithUnits(html: String): List<String> {
        val document = runCatching { Jsoup.parseBodyFragment(html) }.getOrNull()
        val text = if (document != null) {
            document.select("script, style").remove()
            val readableAttributes = document.select("*").flatMap { element ->
                READABLE_ATTRIBUTES.mapNotNull { name ->
                    element.attr(name).takeIf { it.isNotBlank() }
                }
            }
            buildString {
                append(document.body().text())
                readableAttributes.forEach { append('\n').append(it) }
            }
        } else {
            html
        }
        return NUMBER_UNIT_REGEX.findAll(text)
            .map { match ->
                // "12.50 IN STOCK" 里的 IN 是单词而不是英寸；短单位与数字之间有空隙、
                // 后面又紧跟另一个单词时只保留数字、不把该词当单位。
                val number = normalizeNumber(match.groupValues[1])
                val unit = if (looksLikeWordNotUnit(text, match)) {
                    ""
                } else {
                    normalizeUnit(match.groupValues.getOrNull(2).orEmpty())
                }
                "$number|$unit"
            }
            .toList()
            .sorted()
    }

    private fun looksLikeWordNotUnit(text: String, match: MatchResult): Boolean {
        val unit = match.groupValues.getOrNull(2).orEmpty()
        if (unit.isBlank()) return false
        if (unit.lowercase() !in AMBIGUOUS_WORD_UNITS) return false
        val unitGroup = match.groups[2] ?: return false
        val numberGroup = match.groups[1] ?: return false
        val hasGap = unitGroup.range.first > numberGroup.range.last + 1
        var index = unitGroup.range.last + 1
        while (index < text.length && text[index].isWhitespace()) index++
        if (index >= text.length || !text[index].isLetter()) return false
        // 紧邻写法（12.50IN STOCK）只有后面是大写新词时才按普通文本处理；
        // 小写紧邻（12.50in）仍按英寸/单位保留。
        return hasGap || text[index].isUpperCase()
    }

    private fun normalizeNumber(raw: String): String {
        var value = raw.trim().replace("，", ",")
        value = if (value.contains(',') && !value.contains('.')) {
            val parts = value.split(',')
            if (parts.size == 2 && parts[1].length != 3) {
                parts.joinToString(".")
            } else {
                value.replace(",", "")
            }
        } else {
            value.replace(",", "")
        }
        if (value.startsWith("+")) value = value.substring(1)
        return value
    }

    private fun normalizeUnit(raw: String): String = when (raw.trim().lowercase(Locale.ROOT)) {
        "℃" -> "°c"
        "℉" -> "°f"
        else -> raw.trim().lowercase(Locale.ROOT)
    }
}
