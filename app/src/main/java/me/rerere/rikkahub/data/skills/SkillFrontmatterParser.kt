package me.rerere.rikkahub.data.skills

import org.yaml.snakeyaml.DumperOptions
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import org.yaml.snakeyaml.error.MarkedYAMLException
import org.yaml.snakeyaml.nodes.Node
import org.yaml.snakeyaml.nodes.Tag
import org.yaml.snakeyaml.representer.Representer

object SkillFrontmatterParser {
    private val frontmatterEndRegex = Regex("""\r?\n---(?:\r?\n|$)""")
    private val topLevelKeyRegex = Regex("""^(["']?)([A-Za-z0-9_.-]+)\1\s*:(?:\s|$)""")

    fun parse(content: String): SkillFrontmatter {
        val inspection = inspect(content)
        if (!inspection.present || !inspection.closed || inspection.errorMessage != null) {
            return SkillFrontmatter.Empty
        }
        return SkillFrontmatter(inspection.values)
    }

    fun extractBody(content: String): String {
        if (!content.startsWith("---")) return content
        val endRange = findFrontmatterEndRange(content) ?: return content
        return content.substring(endRange.last + 1).trimStart('\r', '\n')
    }

    /** 把 [values] 写成 frontmatter 接在 [body] 前面，[parse] 和 [extractBody] 能原样读回来 */
    fun compose(values: Map<String, Any?>, body: String): String = buildString {
        append("---\n")
        append(createDumper().dump(values))
        append("---\n")
        val text = body.trimStart('\r', '\n').trimEnd()
        if (text.isNotEmpty()) {
            append('\n')
            append(text)
            append('\n')
        }
    }

    /**
     * 把单个顶层字段编码成 YAML 块（不含结尾换行），供保留其他字段原样文本的字段级编辑器使用。
     */
    internal fun encodeEntry(key: String, value: Any?, newline: String = "\n"): String {
        val dumped = createDumper().dump(mapOf(key to value)).trimEnd('\r', '\n')
        return if (newline == "\n") dumped else dumped.replace("\n", newline)
    }

    internal fun encodeEntries(entries: Map<String, Any?>, newline: String = "\n"): String {
        if (entries.isEmpty()) return ""
        val dumped = createDumper().dump(entries).trimEnd('\r', '\n')
        return if (newline == "\n") dumped else dumped.replace("\n", newline)
    }

    /**
     * 详细检查 frontmatter 的结构与解析结果，保留每个顶层字段所在行号，供工具校验和字段级编辑使用。
     * 行号均为 1-based。
     */
    internal fun inspect(content: String): FrontmatterInspection {
        val lines = content.split('\n').map { it.removeSuffix("\r") }
        if (lines.isEmpty() || lines.first() != "---") {
            return FrontmatterInspection(present = false, closed = false)
        }
        var closingIndex = -1
        for (index in 1 until lines.size) {
            if (lines[index] == "---") {
                closingIndex = index
                break
            }
        }
        if (closingIndex < 0) {
            return FrontmatterInspection(present = true, closed = false)
        }
        val keyLines = mutableMapOf<String, Int>()
        for (index in 1 until closingIndex) {
            val match = topLevelKeyRegex.matchEntire(lines[index])
            if (match != null) {
                keyLines.putIfAbsent(match.groupValues[2], index + 1)
            }
        }
        val yamlContent = lines.subList(1, closingIndex).joinToString("\n")
        if (yamlContent.isBlank()) {
            return FrontmatterInspection(
                present = true,
                closed = true,
                closingLine = closingIndex + 1,
                keyLines = keyLines,
            )
        }
        return runCatching {
            val loaded = createYaml().load<Any?>(yamlContent)
            val map = when (loaded) {
                null -> emptyMap()
                is Map<*, *> -> loaded.entries.mapNotNull { (key, value) ->
                    (key as? String)?.let { it to value }
                }.toMap()
                else -> error("frontmatter 必须是 YAML 映射")
            }
            FrontmatterInspection(
                present = true,
                closed = true,
                closingLine = closingIndex + 1,
                values = map,
                keyLines = keyLines,
            )
        }.getOrElse { error ->
            val marked = generateSequence(error as Throwable) { it.cause }
                .filterIsInstance<MarkedYAMLException>()
                .firstOrNull()
            val yamlLine = marked?.problemMark?.line
            FrontmatterInspection(
                present = true,
                closed = true,
                closingLine = closingIndex + 1,
                keyLines = keyLines,
                errorLine = yamlLine?.let { it + 2 } ?: (closingIndex + 1),
                errorColumn = marked?.problemMark?.column?.plus(1),
                errorMessage = marked?.problem ?: error.message ?: "frontmatter YAML 无法解析",
            )
        }
    }

    private fun findFrontmatterEndRange(content: String): IntRange? {
        if (!content.startsWith("---")) return null
        return frontmatterEndRegex.find(content, startIndex = 3)?.range
    }

    private fun createYaml(): Yaml {
        val options = LoaderOptions().apply {
            isAllowDuplicateKeys = false
            maxAliasesForCollections = 50
            nestingDepthLimit = 50
            codePointLimit = 1_000_000
        }
        return Yaml(SafeConstructor(options))
    }

    private fun createDumper(): Yaml {
        val options = DumperOptions().apply {
            defaultFlowStyle = DumperOptions.FlowStyle.BLOCK
            // 一个值占一行：长句子折行后，按行替换文本的工具就对不上了
            splitLines = false
        }
        // 列表写成 [a, b]，和模型按格式约定写出来的一样
        val representer = object : Representer(options) {
            override fun representSequence(
                tag: Tag,
                sequence: Iterable<*>,
                flowStyle: DumperOptions.FlowStyle,
            ): Node = super.representSequence(tag, sequence, DumperOptions.FlowStyle.FLOW)
        }
        return Yaml(representer, options)
    }
}

internal data class FrontmatterInspection(
    val present: Boolean,
    val closed: Boolean,
    val closingLine: Int? = null,
    val values: Map<String, Any?> = emptyMap(),
    val keyLines: Map<String, Int> = emptyMap(),
    val errorLine: Int? = null,
    val errorColumn: Int? = null,
    val errorMessage: String? = null,
)

class SkillFrontmatter internal constructor(
    private val values: Map<String, Any?>,
) {
    operator fun get(key: String): String? = values[key] as? String

    fun toMap(): Map<String, Any?> = values

    fun raw(key: String): Any? = values[key]

    fun getMap(key: String): Map<String, Any?> =
        (values[key] as? Map<*, *>).orEmpty().entries.mapNotNull { (k, v) ->
            (k as? String)?.let { it to v }
        }.toMap()

    fun getList(key: String): List<String> =
        (values[key] as? List<*>).orEmpty().mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotEmpty) }

    fun getStringList(key: String): List<String> = when (val value = values[key]) {
        is List<*> -> value.mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotEmpty) }
        is String -> value.split(',').map { it.trim() }.filter(String::isNotEmpty)
        else -> emptyList()
    }

    fun metadataMap(): Map<String, Any?> = getMap("metadata")

    fun metadataVersion(): String? {
        val version = metadataMap()["version"] ?: return null
        return when (version) {
            is String -> version.trim().takeIf(String::isNotEmpty)
            is Number, is Boolean -> version.toString()
            else -> null
        }
    }

    companion object {
        internal val Empty = SkillFrontmatter(emptyMap())
    }
}
