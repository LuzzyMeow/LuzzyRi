package me.rerere.rikkahub.data.ai.mcp

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema

internal data class McpSchemaIssue(
    val path: String,
    val code: String,
    val message: String,
)

internal data class McpSchemaField(
    val path: String,
    val name: String,
    val type: String,
    val required: Boolean,
    val description: String?,
    val defaultValue: JsonElement?,
    val enumValues: List<String>,
    val nullable: Boolean,
    val constraints: JsonObject,
)

internal data class McpReadableSchema(
    val fields: List<McpSchemaField>,
    val truncated: Boolean,
)

internal object McpSchemaTools {
    private const val MAX_READABLE_FIELDS = 300
    private const val MAX_DEPTH = 64

    fun validate(
        schema: InputSchema?,
        arguments: JsonElement,
        rawSchema: JsonObject? = null,
    ): List<McpSchemaIssue> {
        val root = rawSchema ?: schema?.toJsonObject() ?: return emptyList()
        return validateSchema(root, arguments, "$", depth = 0, root = root)
    }

    fun readable(
        schema: InputSchema?,
        rawSchema: JsonObject? = null,
    ): McpReadableSchema {
        val root = rawSchema ?: schema?.toJsonObject() ?: return McpReadableSchema(emptyList(), false)
        val rows = mutableListOf<McpSchemaField>()
        var truncated = false
        val required = root.stringSet("required")
        val properties = root["properties"] as? JsonObject ?: JsonObject(emptyMap())
        properties.forEach { (name, element) ->
            if (rows.size >= MAX_READABLE_FIELDS) {
                truncated = true
                return@forEach
            }
            collectReadable(
                name = name,
                path = "$.$name",
                schema = element,
                required = name in required,
                rows = rows,
                depth = 0,
                root = root,
                markTruncated = { truncated = true },
            )
        }
        return McpReadableSchema(rows, truncated)
    }

    fun InputSchema?.toJsonElement(rawSchema: JsonObject? = null): JsonElement =
        rawSchema ?: this?.toJsonObject() ?: JsonNull

    private fun InputSchema.toJsonObject(): JsonObject = when (this) {
        is InputSchema.Obj -> buildJsonObject {
            put("type", "object")
            put("properties", properties)
            required?.takeIf { it.isNotEmpty() }?.let { values ->
                put("required", JsonArray(values.map(::JsonPrimitive)))
            }
        }
    }

    private fun validateSchema(
        schema: JsonObject,
        value: JsonElement,
        path: String,
        depth: Int,
        root: JsonObject,
    ): List<McpSchemaIssue> {
        if (depth > MAX_DEPTH) {
            return listOf(McpSchemaIssue(path, "schema_too_deep", "Schema 嵌套层级超过上限"))
        }
        val issues = mutableListOf<McpSchemaIssue>()
        val ref = (schema["\$ref"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        if (ref != null && ref.startsWith("#")) {
            val target = root.resolvePointer(ref) as? JsonObject
            if (target != null) {
                val merged = JsonObject(target + (schema - "\$ref"))
                return validateSchema(merged, value, path, depth + 1, root)
            }
        }

        val enumValues = schema["enum"] as? JsonArray
        if (enumValues != null && enumValues.none { jsonEquals(it, value) }) {
            issues += McpSchemaIssue(
                path,
                "enum_mismatch",
                "值必须为以下枚举之一：${enumValues.joinToString()}",
            )
        }
        schema["const"]?.let { expected ->
            if (!jsonEquals(expected, value)) {
                issues += McpSchemaIssue(path, "const_mismatch", "值必须等于 ${expected}")
            }
        }

        val options = schema["anyOf"] as? JsonArray
        if (options != null) {
            val matches = options.count { option ->
                option is JsonObject && validateSchema(option, value, path, depth + 1, root).isEmpty()
            }
            if (matches == 0) {
                issues += McpSchemaIssue(path, "any_of_mismatch", "值不满足 anyOf 中的任一分支")
            }
        }
        val oneOf = schema["oneOf"] as? JsonArray
        if (oneOf != null) {
            val matches = oneOf.count { option ->
                option is JsonObject && validateSchema(option, value, path, depth + 1, root).isEmpty()
            }
            if (matches != 1) {
                issues += McpSchemaIssue(path, "one_of_mismatch", "值必须且只能满足 oneOf 中的一个分支")
            }
        }
        val allOf = schema["allOf"] as? JsonArray
        if (allOf != null) {
            allOf.forEach { option ->
                if (option is JsonObject) {
                    issues += validateSchema(option, value, path, depth + 1, root)
                }
            }
        }

        val types = schemaTypes(schema)
        if (types.isNotEmpty() && types.none { matchesType(it, value) }) {
            issues += McpSchemaIssue(
                path,
                "type_mismatch",
                "类型不正确，期望 ${types.joinToString(" | ")}，实际为 ${actualType(value)}",
            )
            return issues.distinctBy { it.path to it.code }
        }

        when (value) {
            is JsonObject -> validateObject(schema, value, path, depth, root, issues)
            is JsonArray -> validateArray(schema, value, path, depth, root, issues)
            is JsonPrimitive -> validatePrimitive(schema, value, path, issues)
            JsonNull -> {
                if ("null" !in types && types.isNotEmpty()) {
                    issues += McpSchemaIssue(path, "type_mismatch", "不允许 null")
                }
            }
            else -> Unit
        }
        return issues.distinctBy { it.path to it.code to it.message }
    }

    private fun validateObject(
        schema: JsonObject,
        value: JsonObject,
        path: String,
        depth: Int,
        root: JsonObject,
        issues: MutableList<McpSchemaIssue>,
    ) {
        schema.intValue("minProperties")?.let { min ->
            if (value.size < min) {
                issues += McpSchemaIssue(path, "min_properties", "对象至少需要 $min 个字段")
            }
        }
        schema.intValue("maxProperties")?.let { max ->
            if (value.size > max) {
                issues += McpSchemaIssue(path, "max_properties", "对象最多允许 $max 个字段")
            }
        }
        val required = schema.stringSet("required")
        required.forEach { key ->
            if (key !in value) {
                issues += McpSchemaIssue(
                    childPath(path, key),
                    "required_missing",
                    "缺少必填参数 $key",
                )
            }
        }
        val properties = schema["properties"] as? JsonObject ?: JsonObject(emptyMap())
        val patternProperties = schema["patternProperties"] as? JsonObject ?: JsonObject(emptyMap())
        value.forEach { (key, child) ->
            val propertySchema = properties[key] as? JsonObject
            if (propertySchema != null) {
                issues += validateSchema(propertySchema, child, childPath(path, key), depth + 1, root)
            } else {
                val matchingPatterns = patternProperties.filterKeys { pattern ->
                    runCatching { Regex(pattern).containsMatchIn(key) }.getOrDefault(false)
                }
                if (matchingPatterns.isNotEmpty()) {
                    matchingPatterns.values.forEach { patternSchema ->
                        if (patternSchema is JsonObject) {
                            issues += validateSchema(
                                patternSchema,
                                child,
                                childPath(path, key),
                                depth + 1,
                                root,
                            )
                        }
                    }
                    return@forEach
                }
                when (val additional = schema["additionalProperties"]) {
                    is JsonPrimitive -> if (additional.booleanOrNull == false) {
                        issues += McpSchemaIssue(
                            childPath(path, key),
                            "additional_property",
                            "不允许未声明的参数 $key",
                        )
                    }
                    is JsonObject -> issues += validateSchema(
                        additional,
                        child,
                        childPath(path, key),
                        depth + 1,
                        root,
                    )
                    else -> Unit
                }
            }
        }
    }

    private fun validateArray(
        schema: JsonObject,
        value: JsonArray,
        path: String,
        depth: Int,
        root: JsonObject,
        issues: MutableList<McpSchemaIssue>,
    ) {
        schema.intValue("minItems")?.let { min ->
            if (value.size < min) {
                issues += McpSchemaIssue(path, "min_items", "数组至少需要 $min 项")
            }
        }
        schema.intValue("maxItems")?.let { max ->
            if (value.size > max) {
                issues += McpSchemaIssue(path, "max_items", "数组最多允许 $max 项")
            }
        }
        if ((schema["uniqueItems"] as? JsonPrimitive)?.booleanOrNull == true) {
            val duplicates = value.groupBy { it.toString() }.filterValues { it.size > 1 }.keys
            if (duplicates.isNotEmpty()) {
                issues += McpSchemaIssue(path, "unique_items", "数组项必须唯一，发现重复：${duplicates.joinToString()}")
            }
        }
        val items = schema["items"] as? JsonObject
        if (items != null) {
            value.forEachIndexed { index, item ->
                issues += validateSchema(items, item, "$path[$index]", depth + 1, root)
            }
        }
    }

    private fun validatePrimitive(
        schema: JsonObject,
        value: JsonPrimitive,
        path: String,
        issues: MutableList<McpSchemaIssue>,
    ) {
        if (value.isString) {
            val length = value.content.length
            schema.intValue("minLength")?.let { min ->
                if (length < min) issues += McpSchemaIssue(path, "min_length", "字符串长度至少为 $min")
            }
            schema.intValue("maxLength")?.let { max ->
                if (length > max) issues += McpSchemaIssue(path, "max_length", "字符串长度最多为 $max")
            }
            val pattern = (schema["pattern"] as? JsonPrimitive)?.contentOrNull
            if (!pattern.isNullOrEmpty()) {
                val regex = runCatching { Regex(pattern) }.getOrNull()
                if (regex == null) {
                    issues += McpSchemaIssue(path, "invalid_pattern", "Schema 中的正则表达式无效：$pattern")
                } else if (!regex.containsMatchIn(value.content)) {
                    issues += McpSchemaIssue(path, "pattern_mismatch", "字符串不匹配正则：$pattern")
                }
            }
            return
        }
        val number = value.doubleOrNull ?: return
        schema.doubleValue("minimum")?.let { min ->
            if (number < min) issues += McpSchemaIssue(path, "minimum", "数值不能小于 $min")
        }
        schema.doubleValue("maximum")?.let { max ->
            if (number > max) issues += McpSchemaIssue(path, "maximum", "数值不能大于 $max")
        }
        schema.doubleValue("exclusiveMinimum")?.let { min ->
            if (number <= min) issues += McpSchemaIssue(path, "exclusive_minimum", "数值必须大于 $min")
        }
        schema.doubleValue("exclusiveMaximum")?.let { max ->
            if (number >= max) issues += McpSchemaIssue(path, "exclusive_maximum", "数值必须小于 $max")
        }
        schema.doubleValue("multipleOf")?.let { step ->
            if (step > 0) {
                val ratio = number / step
                if (kotlin.math.abs(ratio - kotlin.math.round(ratio)) > 1e-9) {
                    issues += McpSchemaIssue(path, "multiple_of", "数值必须是 $step 的倍数")
                }
            }
        }
    }

    private fun collectReadable(
        name: String,
        path: String,
        schema: JsonElement,
        required: Boolean,
        rows: MutableList<McpSchemaField>,
        depth: Int,
        root: JsonObject,
        markTruncated: () -> Unit,
    ) {
        if (rows.size >= MAX_READABLE_FIELDS) {
            markTruncated()
            return
        }
        val rawSchema = schema as? JsonObject ?: return
        val ref = (rawSchema["\$ref"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        val objectSchema = if (ref != null && ref.startsWith("#") && depth < MAX_DEPTH) {
            val target = root.resolvePointer(ref) as? JsonObject
            if (target != null) JsonObject(target + (rawSchema - "\$ref")) else rawSchema
        } else {
            rawSchema
        }
        val types = schemaTypes(objectSchema)
        val nullable = "null" in types
        val effectiveTypes = types.filterNot { it == "null" }
        val typeLabel = when {
            effectiveTypes.isNotEmpty() -> effectiveTypes.joinToString(" | ")
            objectSchema.containsKey("properties") -> "object"
            objectSchema.containsKey("items") -> "array"
            else -> "any"
        }
        val enumValues = (objectSchema["enum"] as? JsonArray)
            ?.mapNotNull { it.toString().trim('"') }
            .orEmpty()
        rows += McpSchemaField(
            path = path,
            name = name,
            type = typeLabel,
            required = required,
            description = (objectSchema["description"] as? JsonPrimitive)?.contentOrNull,
            defaultValue = objectSchema["default"],
            enumValues = enumValues,
            nullable = nullable,
            constraints = schemaConstraints(objectSchema),
        )
        if (depth >= MAX_DEPTH) {
            markTruncated()
            return
        }
        val childRequired = objectSchema.stringSet("required")
        val properties = objectSchema["properties"] as? JsonObject
        properties?.forEach { (childName, childSchema) ->
            collectReadable(
                name = childName,
                path = "$path.$childName",
                schema = childSchema,
                required = childName in childRequired,
                rows = rows,
                depth = depth + 1,
                root = root,
                markTruncated = markTruncated,
            )
        }
        val items = objectSchema["items"] as? JsonObject
        if (items != null) {
            val itemProperties = items["properties"] as? JsonObject
            if (itemProperties != null) {
                val itemRequired = items.stringSet("required")
                itemProperties.forEach { (childName, childSchema) ->
                    collectReadable(
                        name = childName,
                        path = "$path[].$childName",
                        schema = childSchema,
                        required = childName in itemRequired,
                        rows = rows,
                        depth = depth + 1,
                        root = root,
                        markTruncated = markTruncated,
                    )
                }
            } else {
                val itemTypes = schemaTypes(items)
                rows += McpSchemaField(
                    path = "$path[]",
                    name = "[]",
                    type = itemTypes.joinToString(" | ").ifEmpty { "any" },
                    required = false,
                    description = (items["description"] as? JsonPrimitive)?.contentOrNull,
                    defaultValue = items["default"],
                    enumValues = (items["enum"] as? JsonArray)?.mapNotNull { it.toString().trim('"') }.orEmpty(),
                    nullable = "null" in itemTypes,
                    constraints = schemaConstraints(items),
                )
            }
        }
    }

    private val CONSTRAINT_KEYS = listOf(
        "title", "minLength", "maxLength", "pattern", "format",
        "contentEncoding", "contentMediaType", "minimum", "maximum",
        "exclusiveMinimum", "exclusiveMaximum", "multipleOf",
        "minItems", "maxItems", "uniqueItems", "minProperties", "maxProperties",
        "additionalProperties", "const", "examples", "deprecated",
        "readOnly", "writeOnly",
    )

    private fun schemaConstraints(schema: JsonObject): JsonObject =
        JsonObject(CONSTRAINT_KEYS.mapNotNull { key -> schema[key]?.let { key to it } }.toMap())

    private fun schemaTypes(schema: JsonObject): List<String> = when (val type = schema["type"]) {
        is JsonPrimitive -> listOfNotNull(type.contentOrNull)
        is JsonArray -> type.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        else -> {
            val options = (schema["anyOf"] as? JsonArray) ?: (schema["oneOf"] as? JsonArray)
            options?.flatMap { option -> (option as? JsonObject)?.let(::schemaTypes).orEmpty() }?.distinct().orEmpty()
        }
    }

    private fun matchesType(type: String, value: JsonElement): Boolean = when (type) {
        "null" -> value is JsonNull
        "object" -> value is JsonObject
        "array" -> value is JsonArray
        "string" -> value is JsonPrimitive && value.isString
        "boolean" -> value is JsonPrimitive && !value.isString && value.booleanOrNull != null
        "integer" -> value is JsonPrimitive && !value.isString &&
            (value.longOrNull != null || value.intOrNull != null)
        "number" -> value is JsonPrimitive && !value.isString && value.doubleOrNull != null
        else -> true
    }

    private fun actualType(value: JsonElement): String = when (value) {
        JsonNull -> "null"
        is JsonObject -> "object"
        is JsonArray -> "array"
        is JsonPrimitive -> when {
            value.isString -> "string"
            value.booleanOrNull != null -> "boolean"
            value.intOrNull != null -> "integer"
            value.doubleOrNull != null -> "number"
            else -> "unknown"
        }
    }

    private fun jsonEquals(left: JsonElement, right: JsonElement): Boolean = left == right

    private fun childPath(parent: String, child: String): String =
        if (parent == "$") "$.$child" else "$parent.$child"

    private fun JsonObject.stringSet(key: String): Set<String> =
        (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.toSet().orEmpty()

    private fun JsonObject.intValue(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull

    private fun JsonObject.doubleValue(key: String): Double? =
        (this[key] as? JsonPrimitive)?.doubleOrNull

    private fun JsonObject.resolvePointer(ref: String): JsonElement? {
        if (!ref.startsWith("#")) return null
        val tokens = ref.removePrefix("#").split("/").drop(1)
            .map { it.replace("~1", "/").replace("~0", "~") }
        return tokens.fold<String, JsonElement?>(this) { current, token ->
            when (current) {
                is JsonObject -> current[token]
                is JsonArray -> token.toIntOrNull()?.let(current::getOrNull)
                else -> null
            }
        }
    }
}
