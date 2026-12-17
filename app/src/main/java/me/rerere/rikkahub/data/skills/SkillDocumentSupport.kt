package me.rerere.rikkahub.data.skills

import kotlinx.serialization.json.JsonPrimitive

internal enum class SkillValidationSeverity {
    ERROR,
    WARNING,
}

internal data class SkillValidationIssue(
    val severity: SkillValidationSeverity,
    val code: String,
    val field: String? = null,
    val line: Int? = null,
    val column: Int? = null,
    val message: String,
)

internal data class SkillDocumentValidation(
    val valid: Boolean,
    val issues: List<SkillValidationIssue>,
    val name: String?,
    val description: String?,
    val version: String?,
    val frontmatter: Map<String, Any?>,
    val body: String,
    val frontmatterLines: Map<String, Int>,
    val legacyError: SkillValidationError?,
)

internal object SkillDocumentValidator {
    private val nameKeyPattern = Regex("[\\\"']?name[\\\"']?\\s*:")

    fun inspect(content: String): SkillDocumentValidation {
        val inspection = SkillFrontmatterParser.inspect(content)
        val issues = mutableListOf<SkillValidationIssue>()
        var parsedName: String? = null
        var parsedDescription: String? = null
        var legacyError: SkillValidationError? = null
        val body = if (inspection.present && inspection.closed && inspection.errorMessage == null) {
            SkillFrontmatterParser.extractBody(content)
        } else {
            ""
        }

        if (!inspection.present) {
            issues += SkillValidationIssue(
                severity = SkillValidationSeverity.ERROR,
                code = "missing_frontmatter",
                field = null,
                line = 1,
                message = "SKILL.md 必须以 --- 开头的 YAML frontmatter 起始",
            )
            legacyError = SkillValidationError.MissingName
        } else if (!inspection.closed) {
            issues += SkillValidationIssue(
                severity = SkillValidationSeverity.ERROR,
                code = "unterminated_frontmatter",
                field = null,
                line = 1,
                message = "frontmatter 缺少结束的 --- 分隔行",
            )
            legacyError = SkillValidationError.MissingName
        } else if (inspection.errorMessage != null) {
            issues += SkillValidationIssue(
                severity = SkillValidationSeverity.ERROR,
                code = "invalid_yaml",
                field = detectFieldFromYamlError(inspection.errorMessage),
                line = inspection.errorLine,
                column = inspection.errorColumn,
                message = "frontmatter YAML 格式无效：${inspection.errorMessage}",
            )
            legacyError = SkillValidationError.MissingName
        } else {
            val values = inspection.values
            val nameLine = inspection.keyLines["name"] ?: inspection.closingLine
            when (val nameValue = values["name"]) {
                null -> {
                    issues += SkillValidationIssue(
                        severity = SkillValidationSeverity.ERROR,
                        code = "missing_name",
                        field = "name",
                        line = nameLine,
                        message = "frontmatter 缺少必需的 name 字段",
                    )
                    legacyError = legacyError ?: SkillValidationError.MissingName
                }
                !is String -> {
                    issues += SkillValidationIssue(
                        severity = SkillValidationSeverity.ERROR,
                        code = "invalid_name_type",
                        field = "name",
                        line = nameLine,
                        message = "frontmatter 的 name 必须是字符串",
                    )
                    legacyError = legacyError ?: SkillValidationError.MissingName
                }
                else -> {
                    parsedName = nameValue
                    validateName(nameValue, nameLine, issues)?.let { legacyError = legacyError ?: it }
                }
            }

            val descriptionLine = inspection.keyLines["description"] ?: inspection.closingLine
            when (val descriptionValue = values["description"]) {
                null -> {
                    issues += SkillValidationIssue(
                        severity = SkillValidationSeverity.ERROR,
                        code = "missing_description",
                        field = "description",
                        line = descriptionLine,
                        message = "frontmatter 缺少必需的 description 字段",
                    )
                    legacyError = legacyError ?: SkillValidationError.MissingDescription
                }
                !is String -> {
                    issues += SkillValidationIssue(
                        severity = SkillValidationSeverity.ERROR,
                        code = "invalid_description_type",
                        field = "description",
                        line = descriptionLine,
                        message = "frontmatter 的 description 必须是字符串",
                    )
                    legacyError = legacyError ?: SkillValidationError.MissingDescription
                }
                else -> {
                    if (descriptionValue.isBlank()) {
                        issues += SkillValidationIssue(
                            severity = SkillValidationSeverity.ERROR,
                            code = "missing_description",
                            field = "description",
                            line = descriptionLine,
                            message = "frontmatter 的 description 不能为空",
                        )
                        legacyError = legacyError ?: SkillValidationError.MissingDescription
                    } else {
                        parsedDescription = descriptionValue
                        if (descriptionValue.length > SkillValidator.MAX_DESCRIPTION_LENGTH) {
                            issues += SkillValidationIssue(
                                severity = SkillValidationSeverity.WARNING,
                                code = "description_too_long",
                                field = "description",
                                line = descriptionLine,
                                message = "description 超过 ${SkillValidator.MAX_DESCRIPTION_LENGTH} 字符，模型侧展示会被截断",
                            )
                        }
                    }
                }
            }

            if (body.isBlank()) {
                issues += SkillValidationIssue(
                    severity = SkillValidationSeverity.WARNING,
                    code = "empty_body",
                    field = null,
                    line = inspection.closingLine?.plus(1),
                    message = "SKILL.md 正文为空，技能加载后没有可执行说明",
                )
            }
        }
        return SkillDocumentValidation(
            valid = issues.none { it.severity == SkillValidationSeverity.ERROR },
            issues = issues,
            name = parsedName,
            description = parsedDescription,
            version = inspection.values["version"] as? String,
            frontmatter = inspection.values,
            body = body,
            frontmatterLines = inspection.keyLines,
            legacyError = legacyError,
        )
    }

    private fun validateName(
        name: String,
        line: Int?,
        issues: MutableList<SkillValidationIssue>,
    ): SkillValidationError? {
        fun fail(code: String, error: SkillValidationError, message: String): SkillValidationError {
            issues += SkillValidationIssue(
                severity = SkillValidationSeverity.ERROR,
                code = code,
                field = "name",
                line = line,
                message = message,
            )
            return error
        }
        if (name.isBlank()) {
            return fail("missing_name", SkillValidationError.MissingName, "frontmatter 的 name 不能为空")
        }
        if (name != name.trim()) {
            return fail(
                "name_has_surrounding_whitespace",
                SkillValidationError.NameHasSurroundingWhitespace,
                "name 前后不能包含空白字符",
            )
        }
        if (name.length > SkillValidator.MAX_NAME_LENGTH) {
            return fail(
                "name_too_long",
                SkillValidationError.NameTooLong,
                "name 长度不能超过 ${SkillValidator.MAX_NAME_LENGTH} 字符",
            )
        }
        if (name.startsWith('.')) {
            return fail(
                "name_starts_with_dot",
                SkillValidationError.NameStartsWithDot,
                "name 不能以 . 开头",
            )
        }
        if (name.any { it == '/' || it == '\\' || it.isISOControl() }) {
            return fail(
                "name_has_invalid_chars",
                SkillValidationError.NameHasInvalidChars,
                "name 不能包含路径分隔符或控制字符",
            )
        }
        return null
    }

    private fun detectFieldFromYamlError(message: String): String? = when {
        nameKeyPattern.containsMatchIn(message) -> "name"
        message.contains("description", ignoreCase = true) -> "description"
        else -> null
    }
}

internal object SkillDocumentEditor {
    private val topLevelKeyRegex = Regex("""^(["']?)([A-Za-z0-9_.-]+)\1\s*:.*$""")
    private val plainYamlScalarRegex = Regex("""^[A-Za-z0-9_.-]+$""")

    fun patch(
        content: String,
        name: String? = null,
        description: String? = null,
        body: String? = null,
    ): String {
        if (name == null && description == null && body == null) return content
        val inspection = SkillFrontmatterParser.inspect(content)
        require(inspection.present && inspection.closed && inspection.errorMessage == null) {
            "现有 SKILL.md 的 frontmatter 无法解析，不能做字段级修改"
        }
        val newline = if (content.contains("\r\n")) "\r\n" else "\n"
        val lines = content.split('\n').map { it.removeSuffix("\r") }
        val closingIndex = checkNotNull(inspection.closingLine) - 1
        val updates = linkedMapOf<String, String>()
        name?.let { updates["name"] = it }
        description?.let { updates["description"] = it }
        val frontmatterLines = lines.subList(1, closingIndex)
        val output = mutableListOf<String>()
        val emitted = mutableSetOf<String>()
        var index = 0
        while (index < frontmatterLines.size) {
            val line = frontmatterLines[index]
            val match = topLevelKeyRegex.matchEntire(line)
            if (match == null) {
                output += line
                index++
                continue
            }
            val key = match.groupValues[2]
            val blockStart = index
            index++
            while (index < frontmatterLines.size) {
                val next = frontmatterLines[index]
                if (topLevelKeyRegex.matchEntire(next) != null || next.startsWith("#")) break
                if (next.isNotBlank() && !next.first().isWhitespace()) break
                index++
            }
            if (key in updates && key !in emitted) {
                output += "$key: ${encodeYamlScalar(updates.getValue(key), preservePlain = key == "name")}"
                emitted += key
            } else {
                output += frontmatterLines.subList(blockStart, index)
            }
        }
        updates.forEach { (key, value) ->
            if (key !in emitted) output += "$key: ${encodeYamlScalar(value, preservePlain = key == "name")}"
        }
        val bodyLines = if (body != null) {
            body.split('\n').map { it.removeSuffix("\r") }
        } else {
            lines.subList(closingIndex + 1, lines.size)
        }
        val rebuilt = ArrayList<String>(output.size + bodyLines.size + 2).apply {
            add(lines.first())
            addAll(output)
            add(lines[closingIndex])
            addAll(bodyLines)
        }
        return rebuilt.joinToString(newline)
    }

    private fun encodeYamlScalar(value: String, preservePlain: Boolean): String =
        if (preservePlain && plainYamlScalarRegex.matches(value)) value else JsonPrimitive(value).toString()
}

internal data class SkillContentDiff(
    val changed: Boolean,
    val addedLines: Int,
    val removedLines: Int,
    val unifiedDiff: String,
)

internal object SkillContentDiffCalculator {
    private const val MAX_LCS_CELLS = 2_000_000L
    private const val CONTEXT_LINES = 3

    fun diff(before: String, after: String): SkillContentDiff {
        if (before == after) {
            return SkillContentDiff(false, 0, 0, "")
        }
        val oldLines = before.split('\n')
        val newLines = after.split('\n')
        val operations = if (oldLines.size.toLong() * newLines.size.toLong() <= MAX_LCS_CELLS) {
            lcsOperations(oldLines, newLines)
        } else {
            coarseOperations(oldLines, newLines)
        }
        val added = operations.count { it.kind == DiffKind.ADD }
        val removed = operations.count { it.kind == DiffKind.REMOVE }
        return SkillContentDiff(
            changed = true,
            addedLines = added,
            removedLines = removed,
            unifiedDiff = renderUnified(operations),
        )
    }

    private enum class DiffKind(val prefix: Char) {
        SAME(' '),
        ADD('+'),
        REMOVE('-'),
    }

    private data class DiffOp(val kind: DiffKind, val text: String)

    private fun lcsOperations(old: List<String>, new: List<String>): List<DiffOp> {
        val dp = Array(old.size + 1) { IntArray(new.size + 1) }
        for (i in old.lastIndex downTo 0) {
            for (j in new.lastIndex downTo 0) {
                dp[i][j] = if (old[i] == new[j]) {
                    dp[i + 1][j + 1] + 1
                } else {
                    maxOf(dp[i + 1][j], dp[i][j + 1])
                }
            }
        }
        val operations = ArrayList<DiffOp>(old.size + new.size)
        var i = 0
        var j = 0
        while (i < old.size && j < new.size) {
            when {
                old[i] == new[j] -> {
                    operations += DiffOp(DiffKind.SAME, old[i])
                    i++
                    j++
                }
                dp[i + 1][j] >= dp[i][j + 1] -> {
                    operations += DiffOp(DiffKind.REMOVE, old[i])
                    i++
                }
                else -> {
                    operations += DiffOp(DiffKind.ADD, new[j])
                    j++
                }
            }
        }
        while (i < old.size) operations += DiffOp(DiffKind.REMOVE, old[i++])
        while (j < new.size) operations += DiffOp(DiffKind.ADD, new[j++])
        return operations
    }

    private fun coarseOperations(old: List<String>, new: List<String>): List<DiffOp> {
        var prefix = 0
        while (prefix < old.size && prefix < new.size && old[prefix] == new[prefix]) prefix++
        var suffix = 0
        while (
            suffix < old.size - prefix &&
            suffix < new.size - prefix &&
            old[old.lastIndex - suffix] == new[new.lastIndex - suffix]
        ) {
            suffix++
        }
        return buildList {
            for (i in 0 until prefix) add(DiffOp(DiffKind.SAME, old[i]))
            for (i in prefix until old.size - suffix) add(DiffOp(DiffKind.REMOVE, old[i]))
            for (i in prefix until new.size - suffix) add(DiffOp(DiffKind.ADD, new[i]))
            for (i in old.size - suffix until old.size) add(DiffOp(DiffKind.SAME, old[i]))
        }
    }

    private fun renderUnified(operations: List<DiffOp>): String {
        val selected = BooleanArray(operations.size)
        operations.forEachIndexed { index, op ->
            if (op.kind != DiffKind.SAME) {
                val start = (index - CONTEXT_LINES).coerceAtLeast(0)
                val end = (index + CONTEXT_LINES).coerceAtMost(operations.lastIndex)
                for (i in start..end) selected[i] = true
            }
        }
        val output = StringBuilder("--- before\n+++ after\n")
        var index = 0
        while (index < operations.size) {
            if (!selected[index]) {
                index++
                continue
            }
            var end = index
            while (end + 1 < operations.size && selected[end + 1]) end++

            var oldStart = 1
            var newStart = 1
            for (i in 0 until index) {
                when (operations[i].kind) {
                    DiffKind.SAME -> {
                        oldStart++
                        newStart++
                    }
                    DiffKind.REMOVE -> oldStart++
                    DiffKind.ADD -> newStart++
                }
            }
            var oldCount = 0
            var newCount = 0
            for (i in index..end) {
                when (operations[i].kind) {
                    DiffKind.SAME -> {
                        oldCount++
                        newCount++
                    }
                    DiffKind.REMOVE -> oldCount++
                    DiffKind.ADD -> newCount++
                }
            }
            output.append("@@ -")
                .append(oldStart).append(',').append(oldCount)
                .append(" +")
                .append(newStart).append(',').append(newCount)
                .append(" @@\n")
            for (i in index..end) {
                output.append(operations[i].kind.prefix)
                    .append(operations[i].text)
                    .append('\n')
            }
            index = end + 1
        }
        return output.toString().trimEnd('\n')
    }
}
