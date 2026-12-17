package me.rerere.rikkahub.data.ai.tools.local

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.toArgb
import java.time.Instant
import java.util.Locale
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import me.rerere.ai.core.Tool
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.effectiveLocalTools
import me.rerere.rikkahub.ui.theme.CustomTheme
import me.rerere.rikkahub.ui.theme.ExtendColors
import me.rerere.rikkahub.ui.theme.PresetTheme
import me.rerere.rikkahub.ui.theme.THEME_COLOR_KEYS
import me.rerere.rikkahub.ui.theme.ThemeComponentOptions
import me.rerere.rikkahub.ui.theme.ThemeRevision
import me.rerere.rikkahub.ui.theme.ThemeShapeOptions
import me.rerere.rikkahub.ui.theme.ThemeSystemOptions
import me.rerere.rikkahub.ui.theme.ThemeTypographyOptions
import me.rerere.rikkahub.ui.theme.darkExtendColors
import me.rerere.rikkahub.ui.theme.effectiveComponentOptions
import me.rerere.rikkahub.ui.theme.effectiveShapeOptions
import me.rerere.rikkahub.ui.theme.effectiveSystemOptions
import me.rerere.rikkahub.ui.theme.effectiveTypographyOptions
import me.rerere.rikkahub.ui.theme.lightExtendColors
import me.rerere.rikkahub.ui.theme.normalizeThemeRevisions
import me.rerere.rikkahub.ui.theme.presets.LUZZY_THEME_ID
import me.rerere.rikkahub.ui.theme.presets.LuzzyThemePreset
import kotlin.uuid.Uuid

private const val THEME_PACKAGE_FORMAT = "luzzyri-theme-package-v1"
private val DEFAULT_PRIMARY_ARGB = 0xFF6750A4L
private val themeUpdateMutex = Mutex()

private val THEME_CONFIG_FIELDS = linkedSetOf(
    "name",
    "primary",
    "secondary",
    "tertiary",
    "light_colors",
    "dark_colors",
    "typography",
    "shapes",
    "components",
    "system",
    "version",
)

private val THEME_EDITABLE_FIELDS = listOf(
    "name", "primary", "secondary", "tertiary", "light_colors", "dark_colors",
    "typography", "shapes", "components", "system", "version",
)

private val TYPOGRAPHY_FIELDS = linkedSetOf("font_family", "font_size_scale", "line_height_scale")
private val SHAPE_FIELDS = linkedSetOf("extra_small_dp", "small_dp", "medium_dp", "large_dp", "extra_large_dp")
private val COMPONENT_FIELDS = linkedSetOf("spacing_scale", "shadow_elevation_dp", "card_style", "button_style")
private val SYSTEM_FIELDS = linkedSetOf("color_mode", "pure_black_dark", "high_contrast")
private val IMPORT_METADATA_FIELDS = linkedSetOf(
    "id", "updated_at", "revision", "primary_color_argb", "secondary_color_argb", "tertiary_color_argb",
)

private data class MutationResult<T>(val value: T)

private data class ThemeColorMapUpdate(
    val clearAll: Boolean,
    val values: Map<String, Long?> = emptyMap(),
)

private data class ThemeTypographyPatch(
    val fontFamily: String? = null,
    val fontSizeScale: Float? = null,
    val lineHeightScale: Float? = null,
) {
    val isEmpty: Boolean get() = fontFamily == null && fontSizeScale == null && lineHeightScale == null
}

private data class ThemeShapePatch(
    val extraSmallDp: Float? = null,
    val smallDp: Float? = null,
    val mediumDp: Float? = null,
    val largeDp: Float? = null,
    val extraLargeDp: Float? = null,
) {
    val isEmpty: Boolean get() =
        extraSmallDp == null && smallDp == null && mediumDp == null && largeDp == null && extraLargeDp == null
}

private data class ThemeComponentPatch(
    val spacingScale: Float? = null,
    val shadowElevationDp: Float? = null,
    val cardStyle: String? = null,
    val buttonStyle: String? = null,
) {
    val isEmpty: Boolean get() =
        spacingScale == null && shadowElevationDp == null && cardStyle == null && buttonStyle == null
}

private data class ThemeSystemPatch(
    val colorMode: String? = null,
    val pureBlackDark: Boolean? = null,
    val highContrast: Boolean? = null,
) {
    val isEmpty: Boolean get() = colorMode == null && pureBlackDark == null && highContrast == null
}

private data class ThemeConfigPatch(
    val name: String? = null,
    val primary: FieldPatch<Long?> = FieldPatch.unset(),
    val secondary: FieldPatch<Long?> = FieldPatch.unset(),
    val tertiary: FieldPatch<Long?> = FieldPatch.unset(),
    val lightColors: FieldPatch<ThemeColorMapUpdate> = FieldPatch.unset(),
    val darkColors: FieldPatch<ThemeColorMapUpdate> = FieldPatch.unset(),
    val typography: ThemeTypographyPatch? = null,
    val shapes: ThemeShapePatch? = null,
    val components: ThemeComponentPatch? = null,
    val system: ThemeSystemPatch? = null,
    val version: String? = null,
) {
    fun isEmpty(): Boolean =
        name == null && !primary.specified && !secondary.specified && !tertiary.specified &&
            !lightColors.specified && !darkColors.specified &&
            (typography?.isEmpty != false) && (shapes?.isEmpty != false) &&
            (components?.isEmpty != false) && (system?.isEmpty != false) && version == null
}

private data class ThemeIssue(
    val field: String,
    val code: String,
    val message: String,
    val allowed: List<String>? = null,
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("field", field)
        put("code", code)
        put("message", message)
        allowed?.takeIf { it.isNotEmpty() }?.let { values ->
            put("allowed", JsonArray(values.map(::JsonPrimitive)))
        }
    }
}

private data class ThemeParseOutcome(
    val patch: ThemeConfigPatch,
    val issues: List<ThemeIssue>,
)

private data class ImportedTheme(
    val theme: CustomTheme,
    val issues: List<ThemeIssue>,
)

private data class ThemeValidation(
    val valid: Boolean,
    val issues: List<ThemeIssue>,
) {
    fun toJson(): JsonObject = obj(
        "valid" to valid,
        "issues" to issues.map { it.toJson() },
        "error_count" to issues.size,
    )
}

private data class ThemeContrastCheck(
    val scheme: String,
    val pair: String,
    val foreground: Long,
    val background: Long,
    val effectiveForeground: Long,
    val effectiveBackground: Long,
    val ratio: Double,
    val transparent: Boolean,
) {
    val aa: Boolean get() = ratio >= 4.5
    val aaLarge: Boolean get() = ratio >= 3.0
    val aaa: Boolean get() = ratio >= 7.0

    val warningCodes: List<String>
        get() = buildList {
            if (!aa) add("contrast_below_aa")
            if (transparent) add("transparent_color")
        }

    fun toJson(): JsonObject = obj(
        "scheme" to scheme,
        "pair" to pair,
        "foreground" to themeArgbToHex(foreground),
        "background" to themeArgbToHex(background),
        "effective_foreground" to themeArgbToHex(effectiveForeground),
        "effective_background" to themeArgbToHex(effectiveBackground),
        "foreground_alpha" to themeArgbAlpha(foreground),
        "background_alpha" to themeArgbAlpha(background),
        "transparent" to transparent,
        "alpha_warning" to transparent,
        "alpha_blended" to transparent,
        "ratio" to round2(ratio),
        "aa" to aa,
        "aa_large" to aaLarge,
        "aaa" to aaa,
        "pass" to aa,
        "warning_codes" to warningCodes,
        "code" to (if (!aa) "contrast_below_aa" else "transparent_color"),
    )
}

private class ThemeToolScope(
    private val store: SettingsStore,
    private val ownerId: String,
) {
    suspend fun readSettings(): Settings {
        val settings = store.awaitLoaded()
        requireThemeAccess(settings)
        return settings
    }

    suspend fun <T> mutate(transform: (Settings) -> Pair<Settings, T>): T = themeUpdateMutex.withLock {
        withContext(NonCancellable) {
            var result: MutationResult<T>? = null
            store.update { settings ->
                requireThemeAccess(settings)
                val (next, value) = transform(settings)
                result = MutationResult(value)
                next
            }
            checkNotNull(result) { "主题写入未产生结果" }.value
        }
    }

    private fun requireThemeAccess(settings: Settings) {
        if (settings.assistants.none { it.id.toString() == ownerId && LocalToolOption.ThemeBuild in it.effectiveLocalTools }) {
            toolFailure("permission_denied", "当前角色未开启主题构建工具")
        }
    }
}

internal fun buildThemeTools(store: SettingsStore, ownerId: String): List<Tool> {
    val scope = ThemeToolScope(store, ownerId)
    return listOf(
        jsonTool(
            name = "theme_list",
            description = "列出内置主题与用户主题，返回当前活动主题、有效主题、来源、只读状态、版本和主色摘要。",
            properties = mapOf("include_builtin" to boolField("是否包含内置主题，默认 true")),
        ) { args ->
            val settings = scope.readSettings()
            val includeBuiltin = args.boolFieldValue("include_builtin") ?: true
            val custom = settings.customThemes
                .filter { it.id.isNotBlank() && it.id != LUZZY_THEME_ID }
                .distinctBy { it.id }
            val effective = effectiveThemeId(settings)
            obj(
                "active_theme_id" to settings.themeId,
                "effective_theme_id" to effective,
                "themes" to (
                    (if (includeBuiltin) listOf(builtinThemeSummary(settings)) else emptyList()) +
                        custom.map { customThemeSummary(it, settings) }
                    ),
                "count" to ((if (includeBuiltin) 1 else 0) + custom.size),
            )
        },
        jsonTool(
            name = "theme_get",
            description = "读取内置主题或自定义主题的完整配置、组件/形状/字体/系统选项、明暗解析色表、对比度检查与活动状态。" +
                "内置主题只读。",
            properties = mapOf("id" to strField("主题 ID，默认当前活动主题")),
        ) { args ->
            val settings = scope.readSettings()
            val id = args.optionalNonBlankStringArg("id") ?: effectiveThemeId(settings)
            obj("theme" to themeDetail(settings, id))
        },
        jsonTool(
            name = "theme_create",
            description = "创建自定义主题，可基于内置 luzzy 或已有自定义主题。支持完整颜色、字体/字号、圆角、组件与系统选项；" +
                "创建后自动写入初始版本历史。dry_run=true 只返回预览与对比度警告。",
            properties = themeCreateProps,
            required = listOf("name"),
        ) { args ->
            if (!args.containsKey("name") || args["name"] is JsonNull) {
                toolFailure("invalid_argument", "name 必填", "field" to "name")
            }
            val parsed = parseThemeConfigPatch(args, setOf("id", "based_on", "dry_run"))
            createThemeTransaction(
                scope = scope,
                rawArgs = args,
                parsed = parsed,
                requestedId = args.optionalNonBlankStringArg("id"),
                basedOn = args.optionalNonBlankStringArg("based_on"),
                dryRun = args.dryRunFlag(),
                historyReason = "theme_create",
            )
        },
        jsonTool(
            name = "theme_update",
            description = "对自定义主题做字段级补丁；未传字段不变。颜色映射按 key 合并，值 null 删除该覆盖，整表 null 清空。" +
                "typography/shapes/components/system 必须是只含已知字段的对象，非对象或未知字段会返回字段级 issues。" +
                "内置主题 luzzy 只读。dry_run=true 返回差异、预览与对比度检查。",
            properties = themeUpdateProps,
            required = listOf("id"),
        ) { args ->
            val id = args.requiredStringArg("id")
            val parsed = parseThemeConfigPatch(args, setOf("id", "dry_run", "expected_revision"))
            updateThemeTransaction(
                scope = scope,
                id = id,
                parsed = parsed,
                expectedRevision = args.optionalRevisionArg("expected_revision"),
                dryRun = args.dryRunFlag(),
                historyReason = "theme_update",
                requireNonEmptyPatch = true,
            )
        },
        jsonTool(
            name = "theme_save",
            description = "兼容旧主题编辑接口：不传 id 创建主题；传已有自定义 id 做字段更新。推荐使用 theme_create / theme_update。" +
                "内置主题 luzzy 只读。",
            properties = themeSaveProps,
        ) { args ->
            val id = args.optionalNonBlankStringArg("id")
            if (id == null) {
                if (!args.containsKey("name") || args["name"] is JsonNull) {
                    toolFailure("invalid_argument", "创建主题时 name 必填", "field" to "name")
                }
                val parsed = parseThemeConfigPatch(args, setOf("id", "dry_run"))
                createThemeTransaction(
                    scope = scope,
                    rawArgs = args,
                    parsed = parsed,
                    requestedId = null,
                    basedOn = null,
                    dryRun = args.dryRunFlag(),
                    historyReason = "theme_save",
                )
            } else {
                val parsed = parseThemeConfigPatch(args, setOf("id", "dry_run", "expected_revision"))
                val dryRun = args.dryRunFlag()
                val result = updateThemeTransaction(
                    scope = scope,
                    id = id,
                    parsed = parsed,
                    expectedRevision = args.optionalRevisionArg("expected_revision"),
                    dryRun = dryRun,
                    historyReason = "theme_save",
                    requireNonEmptyPatch = false,
                )
                result.merge(
                    "created" to false,
                    "saved" to (!dryRun && result.boolValue("updated")),
                )
            }
        },
        jsonTool(
            name = "theme_copy",
            description = "复制内置或自定义主题为新自定义主题；副本可独立编辑，并继承完整颜色、字体、形状、组件、系统选项与版本字段。",
            properties = mapOf(
                "id" to strField("源主题 ID，默认当前活动主题"),
                "new_name" to strField("副本名称"),
                "dry_run" to boolField("仅预览，默认 false"),
            ),
        ) { args ->
            val newName = if (args.containsKey("new_name") && args["new_name"] !is JsonNull) {
                args.stringField("new_name")
            } else {
                null
            }
            copyThemeTransaction(
                scope = scope,
                sourceIdArg = args.optionalNonBlankStringArg("id"),
                newNameArg = newName,
                dryRun = args.dryRunFlag(),
            )
        },
        jsonTool(
            name = "theme_preview",
            description = "预览主题的完整配置、明暗解析色表、差异、校验与无障碍对比度；可传 id 读取已保存主题，" +
                "或传 configuration 对象对源主题临时应用一份未保存补丁。configuration 必须是对象。",
            properties = themePreviewProps,
        ) { args ->
            val configuration = if (args.containsKey("configuration")) {
                args["configuration"] as? JsonObject
                    ?: toolFailure("invalid_argument", "configuration 必须是对象", "field" to "configuration")
            } else {
                null
            }
            previewTheme(scope, args.optionalNonBlankStringArg("id"), configuration)
        },
        jsonTool(
            name = "theme_activate",
            description = "在对话中激活/切换主题。内置主题 luzzy 或已保存的自定义主题均可激活；返回切换前后状态。",
            properties = mapOf(
                "id" to strField("目标主题 ID"),
                "dry_run" to boolField("仅预览，默认 false"),
            ),
            required = listOf("id"),
        ) { args ->
            activateTheme(
                scope = scope,
                id = args.requiredStringArg("id"),
                dryRun = args.dryRunFlag(),
            )
        },
        jsonTool(
            name = "theme_delete",
            description = "删除自定义主题并保留删除前历史快照。正在使用的主题默认拒绝删除；" +
                "传 fallback_to_default=true 时先切回内置主题再删除。返回前后快照和可恢复历史 ID，dry_run=true 只预览。",
            properties = themeDeleteProps,
            required = listOf("id"),
        ) { args ->
            deleteTheme(
                scope = scope,
                id = args.requiredStringArg("id"),
                fallbackToDefault = args.boolFieldValue("fallback_to_default") ?: false,
                dryRun = args.dryRunFlag(),
                expectedRevision = args.optionalRevisionArg("expected_revision"),
            )
        },
        jsonTool(
            name = "theme_export",
            description = "导出内置或自定义主题的完整 JSON 包，保留全部字段。不透明颜色输出 #RRGGBB，带透明度颜色输出 #AARRGGBB；" +
                "可直接传给 theme_import。",
            properties = mapOf("id" to strField("主题 ID，默认当前活动主题")),
        ) { args ->
            val settings = scope.readSettings()
            val id = args.optionalNonBlankStringArg("id") ?: effectiveThemeId(settings)
            val theme = themeForRead(settings, id)
            obj(
                "package" to obj(
                    "format" to THEME_PACKAGE_FORMAT,
                    "theme" to themeToJson(theme),
                    "source" to if (id == LUZZY_THEME_ID) "builtin" else "user",
                ),
            )
        },
        jsonTool(
            name = "theme_import",
            description = "导入 theme_export 生成的完整主题包，校验颜色、范围、枚举与字段结构，并返回对比度/透明色提示（仅提示，不阻止保存）。" +
                "导出内置 luzzy 后不传 new_id 会自动分配新的自定义 ID；可覆盖已有自定义主题、激活或仅预览。",
            properties = themeImportProps,
            required = listOf("package"),
        ) { args ->
            val packageObject = args["package"] as? JsonObject
                ?: toolFailure("invalid_argument", "package 必须是对象", "field" to "package")
            val format = when (val raw = packageObject["format"]) {
                null, is JsonNull -> null
                is JsonPrimitive -> raw.takeIf { it.isString }?.content
                    ?: toolFailure("invalid_argument", "package.format 必须是字符串", "field" to "package.format")
                else -> toolFailure("invalid_argument", "package.format 必须是字符串", "field" to "package.format")
            }
            if (format != null && format != THEME_PACKAGE_FORMAT) {
                toolFailure("invalid_argument", "不支持的主题包格式：$format", "field" to "package.format")
            }
            val themeObject = when (val rawTheme = packageObject["theme"]) {
                is JsonObject -> rawTheme
                null -> if (packageObject.containsKey("format") || packageObject.containsKey("source")) {
                    toolFailure("invalid_argument", "主题包缺少 theme 对象", "field" to "package.theme")
                } else {
                    packageObject
                }
                else -> toolFailure("invalid_argument", "package.theme 必须是对象", "field" to "package.theme")
            }
            val imported = parseImportedTheme(themeObject)
            importThemeTransaction(
                scope = scope,
                imported = imported,
                newId = args.optionalNonBlankStringArg("new_id"),
                overwrite = args.boolFieldValue("overwrite") ?: false,
                activate = args.boolFieldValue("activate") ?: false,
                dryRun = args.dryRunFlag(),
                expectedRevision = args.optionalRevisionArg("expected_revision"),
            )
        },
        jsonTool(
            name = "theme_history",
            description = "列出指定主题的版本历史（包含创建、覆盖、删除和恢复前的快照），按时间倒序；每个主题最多保留 100 条。",
            properties = mapOf(
                "id" to strField("主题 ID"),
                "limit" to intField("返回条数上限，1-100", minimum = 1, maximum = 100),
            ),
            required = listOf("id"),
        ) { args ->
            val id = args.requiredStringArg("id")
            val limit = (args.intFieldValue("limit") ?: 50).coerceIn(1, 100)
            val all = scope.readSettings().themeRevisions
                .withIndex()
                .filter { it.value.themeId == id }
                .sortedWith(
                    compareByDescending<IndexedValue<ThemeRevision>> { it.value.createdAt }
                        .thenByDescending { it.index }
                )
                .map { it.value }
                .take(100)
            val revisions = all.take(limit)
            obj(
                "theme_id" to id,
                "revisions" to revisions.map { revision ->
                    obj(
                        "revision" to revision.id,
                        "created_at" to Instant.ofEpochMilli(revision.createdAt).toString(),
                        "reason" to revision.reason,
                        "theme_name" to revision.theme.name,
                        "theme" to themeToJson(revision.theme),
                    )
                },
                "count" to revisions.size,
                "total" to all.size,
            )
        },
        jsonTool(
            name = "theme_restore",
            description = "从 theme_history 恢复指定主题版本。当前版本会先写入历史；可恢复被覆盖或被删除的自定义主题，" +
                "返回前后快照、变更字段和可恢复历史 ID。dry_run=true 只预览。",
            properties = themeRestoreProps,
            required = listOf("id", "revision"),
        ) { args ->
            val id = args.requiredStringArg("id")
            val revision = args.requiredStringArg("revision")
            restoreTheme(
                scope = scope,
                id = id,
                sourceRevisionId = revision,
                dryRun = args.dryRunFlag(),
                expectedRevision = args.optionalRevisionArg("expected_revision"),
            )
        },
    )
}

private suspend fun createThemeTransaction(
    scope: ThemeToolScope,
    rawArgs: JsonObject,
    parsed: ThemeParseOutcome,
    requestedId: String?,
    basedOn: String?,
    dryRun: Boolean,
    historyReason: String,
): JsonObject = scope.mutate { settings ->
    if (requestedId == LUZZY_THEME_ID) {
        toolFailure("invalid_argument", "不能使用内置主题 ID", "field" to "id")
    }
    val id = requestedId ?: generateUniqueThemeId(settings)
    if (settings.customThemes.any { it.id == id }) {
        toolFailure("already_exists", "主题 ID 已存在", "id" to id)
    }
    val base = when {
        basedOn == null -> CustomTheme(id = id)
        basedOn == LUZZY_THEME_ID -> builtinAsCustomTheme().copy(id = id)
        else -> settings.customThemes.firstOrNull { it.id == basedOn }?.copy(id = id)
            ?: toolFailure(
                "not_found",
                "based_on 主题不存在",
                "field" to "based_on",
                "id" to basedOn,
            )
    }
    val requestedName = rawArgs.safeStringValue("name")?.trim().orEmpty()
    val seeded = base.copy(id = id, name = requestedName)
    val provisional = applyThemeConfigPatch(seeded, parsed.patch)
        .copy(id = id, updatedAt = 0L, revision = 0L)
    val validation = validateTheme(provisional)
    val issues = combineIssues(parsed.issues, validation.issues)
    if (issues.isNotEmpty()) throwThemeValidation(ThemeValidation(false, issues))

    val candidate = provisional.copy(updatedAt = System.currentTimeMillis(), revision = 1L)
    val activeBefore = settings.themeId
    val effectiveBefore = effectiveThemeId(settings)
    val changed = listOf("created") + themeModifiedFields(CustomTheme(id = id), candidate)
    if (dryRun) {
        return@mutate settings to obj(
            "dry_run" to true,
            "valid" to true,
            "would_create" to true,
            "created" to false,
            "id" to id,
            "theme" to themeToJson(candidate),
            "before" to null,
            "after" to themeToJson(candidate),
            "preview" to buildThemePreview(candidate),
            "validation" to validation.toJson(),
            "issues" to emptyList<JsonObject>(),
            "changed_fields" to changed.distinct(),
            "recoverable" to false,
            "history_revision" to null,
            "archive_history_id" to null,
            "active_theme_id" to activeBefore,
            "effective_theme_id" to effectiveBefore,
            "active" to false,
            "effective" to false,
            "revision" to candidate.revision,
            "read_only" to false,
        )
    }

    val history = ThemeRevision(themeId = id, reason = historyReason, theme = candidate)
    val updated = settings.copy(
        customThemes = settings.customThemes + candidate,
        themeRevisions = normalizeThemeRevisions(settings.themeRevisions + history),
    )
    updated to obj(
        "dry_run" to false,
        "valid" to true,
        "would_create" to false,
        "created" to true,
        "id" to id,
        "theme" to themeToJson(candidate),
        "before" to null,
        "after" to themeToJson(candidate),
        "preview" to buildThemePreview(candidate),
        "validation" to validation.toJson(),
        "issues" to emptyList<JsonObject>(),
        "changed_fields" to changed.distinct(),
        "recoverable" to true,
        "history_revision" to history.id,
        "archive_history_id" to history.id,
        "active_theme_id" to updated.themeId,
        "effective_theme_id" to effectiveThemeId(updated),
        "active" to (updated.themeId == id),
        "effective" to (effectiveThemeId(updated) == id),
        "revision" to candidate.revision,
        "read_only" to false,
    )
}

private suspend fun updateThemeTransaction(
    scope: ThemeToolScope,
    id: String,
    parsed: ThemeParseOutcome,
    expectedRevision: Long?,
    dryRun: Boolean,
    historyReason: String,
    requireNonEmptyPatch: Boolean,
): JsonObject = scope.mutate { settings ->
    if (id == LUZZY_THEME_ID) {
        toolFailure("read_only", "内置主题只读，不能修改", "field" to "id", "id" to id)
    }
    val current = settings.customThemes.firstOrNull { it.id == id }
        ?: toolFailure("not_found", "主题不存在", "id" to id)
    checkExpectedRevision(current, expectedRevision)
    if (requireNonEmptyPatch && parsed.patch.isEmpty() && parsed.issues.isEmpty()) {
        toolFailure("invalid_argument", "至少提供一个要修改的字段")
    }

    val provisional = applyThemeConfigPatch(current, parsed.patch)
    val validation = validateTheme(provisional)
    val issues = combineIssues(parsed.issues, validation.issues)
    if (issues.isNotEmpty()) throwThemeValidation(ThemeValidation(false, issues))

    val modified = themeModifiedFields(current, provisional)
    val active = settings.themeId == id
    val effective = effectiveThemeId(settings) == id
    val activeBefore = settings.themeId
    val effectiveBefore = effectiveThemeId(settings)
    if (modified.isEmpty()) {
        return@mutate settings to obj(
            "dry_run" to dryRun,
            "valid" to true,
            "changed" to false,
            "updated" to false,
            "would_write" to false,
            "modified_fields" to emptyList<String>(),
            "changed_fields" to emptyList<String>(),
            "before" to themeToJson(current),
            "after" to themeToJson(current),
            "after_preview" to themeToJson(current),
            "theme" to themeToJson(current),
            "preview" to buildThemePreview(current),
            "validation" to validation.toJson(),
            "issues" to emptyList<JsonObject>(),
            "recoverable" to true,
            "history_revision" to null,
            "archive_history_id" to null,
            "active_theme_id" to activeBefore,
            "effective_theme_id" to effectiveBefore,
            "active" to active,
            "effective" to effective,
            "revision" to current.revision,
            "read_only" to false,
        )
    }

    val candidate = provisional.copy(
        updatedAt = System.currentTimeMillis(),
        revision = current.revision + 1L,
    )
    if (dryRun) {
        return@mutate settings to obj(
            "dry_run" to true,
            "valid" to true,
            "changed" to true,
            "updated" to false,
            "would_write" to true,
            "modified_fields" to modified,
            "changed_fields" to modified,
            "before" to themeToJson(current),
            "after" to themeToJson(candidate),
            "after_preview" to themeToJson(candidate),
            "theme" to themeToJson(candidate),
            "preview" to buildThemePreview(candidate),
            "validation" to validation.toJson(),
            "issues" to emptyList<JsonObject>(),
            "recoverable" to true,
            "history_revision" to null,
            "archive_history_id" to null,
            "active_theme_id" to activeBefore,
            "effective_theme_id" to effectiveBefore,
            "active" to active,
            "effective" to effective,
            "revision" to candidate.revision,
            "read_only" to false,
        )
    }

    val history = ThemeRevision(themeId = id, reason = historyReason, theme = current)
    val updated = settings.copy(
        customThemes = settings.customThemes.map { if (it.id == id) candidate else it },
        themeRevisions = normalizeThemeRevisions(settings.themeRevisions + history),
    )
    updated to obj(
        "dry_run" to false,
        "valid" to true,
        "changed" to true,
        "updated" to true,
        "would_write" to false,
        "modified_fields" to modified,
        "changed_fields" to modified,
        "before" to themeToJson(current),
        "after" to themeToJson(candidate),
        "after_preview" to themeToJson(candidate),
        "theme" to themeToJson(candidate),
        "preview" to buildThemePreview(candidate),
        "validation" to validation.toJson(),
        "issues" to emptyList<JsonObject>(),
        "recoverable" to true,
        "history_revision" to history.id,
        "archive_history_id" to history.id,
        "active_theme_id" to updated.themeId,
        "effective_theme_id" to effectiveThemeId(updated),
        "active" to (updated.themeId == id),
        "effective" to (effectiveThemeId(updated) == id),
        "revision" to candidate.revision,
        "read_only" to false,
    )
}

private suspend fun copyThemeTransaction(
    scope: ThemeToolScope,
    sourceIdArg: String?,
    newNameArg: String?,
    dryRun: Boolean,
): JsonObject = scope.mutate { settings ->
    val sourceId = sourceIdArg ?: settings.themeId
    val source = themeForRead(settings, sourceId)
    val name = if (newNameArg != null) {
        newNameArg.trim()
    } else {
        val baseName = source.name.ifBlank { "主题" }
        "$baseName（副本）"
    }
    val newId = generateUniqueThemeId(settings)
    val candidate = source.copy(
        id = newId,
        name = name,
        updatedAt = System.currentTimeMillis(),
        revision = 1L,
    )
    val validation = validateTheme(candidate)
    if (!validation.valid) throwThemeValidation(validation)

    val activeBefore = settings.themeId
    val effectiveBefore = effectiveThemeId(settings)
    if (dryRun) {
        return@mutate settings to obj(
            "dry_run" to true,
            "valid" to true,
            "would_create" to true,
            "copied" to false,
            "source_id" to sourceId,
            "id" to newId,
            "theme" to themeToJson(candidate),
            "before" to null,
            "after" to themeToJson(candidate),
            "preview" to buildThemePreview(candidate),
            "validation" to validation.toJson(),
            "issues" to emptyList<JsonObject>(),
            "changed_fields" to listOf("copied"),
            "recoverable" to false,
            "history_revision" to null,
            "archive_history_id" to null,
            "active_theme_id" to activeBefore,
            "effective_theme_id" to effectiveBefore,
            "active" to false,
            "effective" to false,
            "revision" to candidate.revision,
            "read_only" to false,
        )
    }

    val history = ThemeRevision(themeId = newId, reason = "theme_copy", theme = candidate)
    val updated = settings.copy(
        customThemes = settings.customThemes + candidate,
        themeRevisions = normalizeThemeRevisions(settings.themeRevisions + history),
    )
    updated to obj(
        "dry_run" to false,
        "valid" to true,
        "would_create" to false,
        "copied" to true,
        "source_id" to sourceId,
        "id" to newId,
        "theme" to themeToJson(candidate),
        "before" to null,
        "after" to themeToJson(candidate),
        "preview" to buildThemePreview(candidate),
        "validation" to validation.toJson(),
        "issues" to emptyList<JsonObject>(),
        "changed_fields" to listOf("copied"),
        "recoverable" to true,
        "history_revision" to history.id,
        "archive_history_id" to history.id,
        "active_theme_id" to updated.themeId,
        "effective_theme_id" to effectiveThemeId(updated),
        "active" to (updated.themeId == newId),
        "effective" to (effectiveThemeId(updated) == newId),
        "revision" to candidate.revision,
        "read_only" to false,
    )
}

private suspend fun previewTheme(
    scope: ThemeToolScope,
    requestedId: String?,
    configuration: JsonObject?,
): JsonObject {
    val parsed = configuration?.let { parseThemeConfigPatch(it, emptySet()) }
    val settings = scope.readSettings()
    val id = requestedId ?: effectiveThemeId(settings)
    val source = when {
        id == LUZZY_THEME_ID -> "builtin"
        settings.customThemes.any { it.id == id } -> "user"
        else -> "transient"
    }
    val base = when (source) {
        "builtin" -> builtinAsCustomTheme()
        "user" -> settings.customThemes.first { it.id == id }
        else -> CustomTheme(id = id, name = id)
    }
    val candidate = if (parsed != null) applyThemeConfigPatch(base, parsed.patch) else base
    val validation = validateTheme(candidate)
    val issues = combineIssues(parsed?.issues.orEmpty(), validation.issues)
    if (parsed != null && parsed.issues.isNotEmpty()) {
        throwThemeValidation(ThemeValidation(false, issues))
    }
    val modified = if (configuration != null) themeModifiedFields(base, candidate) else emptyList()
    val inspection = themeInspectionJson(
        settings = settings,
        theme = candidate,
        source = source,
        readOnly = source == "builtin",
        validation = validation,
        before = if (configuration != null) base else null,
        changedFields = modified,
    )
    return inspection.merge(
        "theme_id" to candidate.id,
        "valid" to validation.valid,
        "dry_run" to true,
        "saved" to false,
        "would_modify" to modified.isNotEmpty(),
        "issues" to validation.issues.map { it.toJson() },
    )
}

private suspend fun activateTheme(
    scope: ThemeToolScope,
    id: String,
    dryRun: Boolean,
): JsonObject = scope.mutate { settings ->
    if (id != LUZZY_THEME_ID && settings.customThemes.none { it.id == id }) {
        toolFailure("not_found", "主题不存在", "id" to id)
    }
    val previous = settings.themeId
    val previousEffective = effectiveThemeId(settings)
    if (dryRun) {
        return@mutate settings to obj(
            "dry_run" to true,
            "activated" to false,
            "changed" to false,
            "would_activate" to (previous != id),
            "previous_theme_id" to previous,
            "active_theme_id" to previous,
            "effective_theme_id" to previousEffective,
            "active" to (previous == id),
            "effective" to (previousEffective == id),
        )
    }
    val updated = if (previous == id) settings else settings.copy(themeId = id)
    val nextEffective = effectiveThemeId(updated)
    updated to obj(
        "dry_run" to false,
        "activated" to true,
        "changed" to (previous != id),
        "would_activate" to false,
        "previous_theme_id" to previous,
        "active_theme_id" to updated.themeId,
        "effective_theme_id" to nextEffective,
        "active" to (updated.themeId == id),
        "effective" to (nextEffective == id),
    )
}

private suspend fun deleteTheme(
    scope: ThemeToolScope,
    id: String,
    fallbackToDefault: Boolean,
    dryRun: Boolean,
    expectedRevision: Long?,
): JsonObject = scope.mutate { settings ->
    if (id == LUZZY_THEME_ID) {
        toolFailure("read_only", "内置主题只读，不能删除", "field" to "id", "id" to id)
    }
    val target = settings.customThemes.firstOrNull { it.id == id }
        ?: toolFailure("not_found", "自定义主题不存在", "id" to id)
    checkExpectedRevision(target, expectedRevision)
    val isActive = settings.themeId == id
    if (isActive && !fallbackToDefault) {
        toolFailure(
            "theme_in_use",
            "主题正在使用中；请先切换其他主题或传 fallback_to_default=true",
            "active_theme_id" to id,
        )
    }
    val snapshot = themeToJson(target)
    val activeBefore = settings.themeId
    val effectiveBefore = effectiveThemeId(settings)
    if (dryRun) {
        return@mutate settings to obj(
            "dry_run" to true,
            "deleted" to false,
            "would_delete" to true,
            "id" to id,
            "was_active" to isActive,
            "active_theme_id" to activeBefore,
            "effective_theme_id" to effectiveBefore,
            "before" to snapshot,
            "after" to null,
            "snapshot" to snapshot,
            "changed_fields" to listOf("deleted"),
            "recoverable" to true,
            "history_revision" to null,
            "archive_history_id" to null,
            "active" to (activeBefore == id),
            "effective" to (effectiveBefore == id),
        )
    }
    val history = ThemeRevision(themeId = id, reason = "delete", theme = target)
    val updated = settings.copy(
        customThemes = settings.customThemes.filterNot { it.id == id },
        themeId = if (settings.themeId == id) LUZZY_THEME_ID else settings.themeId,
        themeRevisions = normalizeThemeRevisions(settings.themeRevisions + history),
    )
    updated to obj(
        "dry_run" to false,
        "deleted" to true,
        "would_delete" to false,
        "id" to id,
        "was_active" to isActive,
        "active_theme_id" to updated.themeId,
        "effective_theme_id" to effectiveThemeId(updated),
        "before" to snapshot,
        "after" to null,
        "snapshot" to snapshot,
        "changed_fields" to listOf("deleted"),
        "recoverable" to true,
        "history_revision" to history.id,
        "archive_history_id" to history.id,
        "active" to false,
        "effective" to false,
    )
}

private suspend fun importThemeTransaction(
    scope: ThemeToolScope,
    imported: ImportedTheme,
    newId: String?,
    overwrite: Boolean,
    activate: Boolean,
    dryRun: Boolean,
    expectedRevision: Long?,
): JsonObject = scope.mutate { settings ->
    val targetId = when {
        newId != null -> {
            if (newId == LUZZY_THEME_ID) {
                toolFailure("invalid_argument", "不能覆盖内置主题", "field" to "new_id")
            }
            newId
        }
        imported.theme.id.isNotBlank() && imported.theme.id != LUZZY_THEME_ID -> imported.theme.id
        else -> generateUniqueThemeId(settings)
    }
    val existing = settings.customThemes.firstOrNull { it.id == targetId }
    val candidateBase = imported.theme.copy(id = targetId)
    val validation = validateTheme(candidateBase)
    val issues = combineIssues(imported.issues, validation.issues)
    if (issues.isNotEmpty()) throwThemeValidation(ThemeValidation(false, issues))
    if (existing != null && !overwrite) {
        toolFailure("already_exists", "目标主题 ID 已存在；覆盖请传 overwrite=true", "id" to targetId)
    }
    if (existing != null) checkExpectedRevision(existing, expectedRevision)

    val candidate = candidateBase.copy(
        updatedAt = if (existing != null) System.currentTimeMillis() else candidateBase.updatedAt,
        revision = if (existing != null) existing.revision + 1L else candidateBase.revision,
    )
    val changed = if (existing != null) {
        themeModifiedFields(existing, candidate)
    } else {
        listOf("imported")
    }
    val activeBefore = settings.themeId
    val effectiveBefore = effectiveThemeId(settings)
    if (dryRun) {
        return@mutate settings to obj(
            "dry_run" to true,
            "valid" to true,
            "would_import" to true,
            "would_overwrite" to (existing != null),
            "imported" to false,
            "overwrote" to false,
            "id" to targetId,
            "theme" to themeToJson(candidate),
            "before" to existing?.let(::themeToJson),
            "after" to themeToJson(candidate),
            "preview" to buildThemePreview(candidate),
            "validation" to validation.toJson(),
            "issues" to emptyList<JsonObject>(),
            "changed_fields" to changed,
            "recoverable" to (existing != null),
            "history_revision" to null,
            "archive_history_id" to null,
            "active_theme_id" to activeBefore,
            "effective_theme_id" to effectiveBefore,
            "active" to (activeBefore == targetId),
            "effective" to (effectiveBefore == targetId),
            "activate" to activate,
            "revision" to candidate.revision,
            "read_only" to false,
        )
    }

    val history = ThemeRevision(
        themeId = targetId,
        reason = if (existing != null) "theme_import_overwrite" else "theme_import",
        theme = existing ?: candidate,
    )
    val updated = settings.copy(
        customThemes = if (existing != null) {
            settings.customThemes.map { if (it.id == targetId) candidate else it }
        } else {
            settings.customThemes + candidate
        },
        themeId = if (activate) targetId else settings.themeId,
        themeRevisions = normalizeThemeRevisions(settings.themeRevisions + history),
    )
    updated to obj(
        "dry_run" to false,
        "valid" to true,
        "would_import" to false,
        "would_overwrite" to false,
        "imported" to true,
        "overwrote" to (existing != null),
        "id" to targetId,
        "theme" to themeToJson(candidate),
        "before" to existing?.let(::themeToJson),
        "after" to themeToJson(candidate),
        "preview" to buildThemePreview(candidate),
        "validation" to validation.toJson(),
        "issues" to emptyList<JsonObject>(),
        "changed_fields" to changed,
        "recoverable" to true,
        "history_revision" to history.id,
        "archive_history_id" to history.id,
        "active_theme_id" to updated.themeId,
        "effective_theme_id" to effectiveThemeId(updated),
        "active" to (updated.themeId == targetId),
        "effective" to (effectiveThemeId(updated) == targetId),
        "activated" to activate,
        "revision" to candidate.revision,
        "read_only" to false,
    )
}

private suspend fun restoreTheme(
    scope: ThemeToolScope,
    id: String,
    sourceRevisionId: String,
    dryRun: Boolean,
    expectedRevision: Long?,
): JsonObject = scope.mutate { settings ->
    if (id == LUZZY_THEME_ID) {
        toolFailure("read_only", "内置主题只读，不能恢复", "field" to "id", "id" to id)
    }
    val record = settings.themeRevisions.firstOrNull { it.id == sourceRevisionId && it.themeId == id }
        ?: toolFailure("not_found", "未找到指定主题历史版本", "revision" to sourceRevisionId)
    val current = settings.customThemes.firstOrNull { it.id == id }
    if (current != null) checkExpectedRevision(current, expectedRevision)
    val restored = record.theme.copy(
        id = id,
        updatedAt = System.currentTimeMillis(),
        revision = (current?.revision ?: record.theme.revision) + 1L,
    )
    val validation = validateTheme(restored)
    if (!validation.valid) throwThemeValidation(validation)
    val modified = if (current != null) {
        themeModifiedFields(current, restored).ifEmpty { listOf("restored") }
    } else {
        listOf("restored")
    }
    val activeBefore = settings.themeId
    val effectiveBefore = effectiveThemeId(settings)
    if (dryRun) {
        return@mutate settings to obj(
            "dry_run" to true,
            "valid" to true,
            "would_restore" to true,
            "restored" to false,
            "id" to id,
            "revision" to sourceRevisionId,
            "theme" to themeToJson(restored),
            "before" to current?.let(::themeToJson),
            "after" to themeToJson(restored),
            "preview" to buildThemePreview(restored),
            "validation" to validation.toJson(),
            "issues" to emptyList<JsonObject>(),
            "modified_fields" to modified,
            "changed_fields" to modified,
            "recoverable" to true,
            "history_revision" to null,
            "archive_history_id" to sourceRevisionId,
            "active_theme_id" to activeBefore,
            "effective_theme_id" to effectiveBefore,
            "active" to (activeBefore == id),
            "effective" to (effectiveBefore == id),
            "target_revision" to restored.revision,
            "read_only" to false,
        )
    }

    val beforeHistory = current?.let {
        ThemeRevision(themeId = id, reason = "before_restore:$sourceRevisionId", theme = it)
    }
    val revisions = if (beforeHistory != null) {
        normalizeThemeRevisions(settings.themeRevisions + beforeHistory)
    } else {
        normalizeThemeRevisions(settings.themeRevisions)
    }
    val updated = settings.copy(
        customThemes = if (current != null) {
            settings.customThemes.map { if (it.id == id) restored else it }
        } else {
            settings.customThemes + restored
        },
        themeRevisions = revisions,
    )
    updated to obj(
        "dry_run" to false,
        "valid" to true,
        "would_restore" to false,
        "restored" to true,
        "id" to id,
        "revision" to sourceRevisionId,
        "theme" to themeToJson(restored),
        "before" to current?.let(::themeToJson),
        "after" to themeToJson(restored),
        "preview" to buildThemePreview(restored),
        "validation" to validation.toJson(),
        "issues" to emptyList<JsonObject>(),
        "modified_fields" to modified,
        "changed_fields" to modified,
        "recoverable" to true,
        "history_revision" to (beforeHistory?.id ?: sourceRevisionId),
        "archive_history_id" to (beforeHistory?.id ?: sourceRevisionId),
        "active_theme_id" to updated.themeId,
        "effective_theme_id" to effectiveThemeId(updated),
        "active" to (updated.themeId == id),
        "effective" to (effectiveThemeId(updated) == id),
        "target_revision" to restored.revision,
        "read_only" to false,
    )
}

private fun themeDetail(settings: Settings, id: String): JsonObject {
    val readOnly = id == LUZZY_THEME_ID
    val theme = if (readOnly) {
        builtinAsCustomTheme()
    } else {
        settings.customThemes.firstOrNull { it.id == id }
            ?: toolFailure("not_found", "主题不存在", "id" to id)
    }
    val validation = validateTheme(theme)
    return themeInspectionJson(
        settings = settings,
        theme = theme,
        source = if (readOnly) "builtin" else "user",
        readOnly = readOnly,
        validation = validation,
    )
}

private fun themeInspectionJson(
    settings: Settings,
    theme: CustomTheme,
    source: String,
    readOnly: Boolean,
    validation: ThemeValidation,
    before: CustomTheme? = null,
    changedFields: List<String> = emptyList(),
): JsonObject {
    val preview = buildThemePreview(theme)
    val active = settings.themeId == theme.id
    val effectiveId = effectiveThemeId(settings)
    val effective = effectiveId == theme.id
    val diff = if (before != null) {
        obj(
            "changed_fields" to changedFields,
            "before" to themeToJson(before),
            "after" to themeToJson(theme),
        )
    } else {
        obj("changed_fields" to changedFields)
    }
    return obj(
        "id" to theme.id,
        "name" to theme.name,
        "source" to source,
        "active" to active,
        "effective" to effective,
        "editable" to !readOnly,
        "read_only" to readOnly,
        "read_only_fields" to if (readOnly) listOf("all") else listOf("id", "updated_at", "revision"),
        "editable_fields" to if (readOnly) emptyList<String>() else THEME_EDITABLE_FIELDS,
        "allowed_color_keys" to THEME_COLOR_KEYS.sorted(),
        "theme" to themeToJson(theme),
        "typography" to typographyToJson(theme.typography),
        "shapes" to shapesToJson(theme.shapes),
        "components" to componentsToJson(theme.components),
        "system" to systemToJson(theme.system),
        "version" to theme.version,
        "revision" to theme.revision,
        "preview" to preview,
        "resolved" to preview.getValue("resolved"),
        "contrast_checks" to preview.getValue("contrast_checks"),
        "accessibility_warnings" to preview.getValue("accessibility_warnings"),
        "transparency_warnings" to preview.getValue("transparency_warnings"),
        "validation" to validation.toJson(),
        "issues" to validation.issues.map { it.toJson() },
        "diff" to diff,
        "changed_fields" to changedFields,
        "before" to before?.let(::themeToJson),
        "after" to themeToJson(theme),
        "active_theme_id" to settings.themeId,
        "effective_theme_id" to effectiveId,
    )
}

private fun builtinThemeSummary(settings: Settings): JsonObject = obj(
    "id" to LUZZY_THEME_ID,
    "name" to "Luzzy 暖灰",
    "source" to "builtin",
    "active" to (settings.themeId == LUZZY_THEME_ID),
    "effective" to (effectiveThemeId(settings) == LUZZY_THEME_ID),
    "read_only" to true,
    "editable" to false,
    "version" to "1.0",
    "primary" to themeArgbToHex(LuzzyThemePreset.standardLight.primary.toArgb().toLong() and 0xFFFFFFFFL),
)

private fun customThemeSummary(theme: CustomTheme, settings: Settings): JsonObject = obj(
    "id" to theme.id,
    "name" to theme.name,
    "source" to "user",
    "active" to (settings.themeId == theme.id),
    "effective" to (effectiveThemeId(settings) == theme.id),
    "read_only" to false,
    "editable" to true,
    "version" to theme.version,
    "revision" to theme.revision,
    "updated_at" to theme.updatedAt.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it).toString() },
    "primary" to themeArgbToHex(theme.primaryColorArgb),
    "secondary" to theme.secondaryColorArgb?.let(::themeArgbToHex),
    "tertiary" to theme.tertiaryColorArgb?.let(::themeArgbToHex),
)

private fun themeForRead(settings: Settings, id: String): CustomTheme {
    if (id == LUZZY_THEME_ID) return builtinAsCustomTheme()
    return settings.customThemes.firstOrNull { it.id == id }
        ?: toolFailure("not_found", "主题不存在", "id" to id)
}

private fun effectiveThemeId(settings: Settings): String =
    if (settings.themeId == LUZZY_THEME_ID || settings.customThemes.any { it.id == settings.themeId }) {
        settings.themeId
    } else {
        LUZZY_THEME_ID
    }

private fun generateUniqueThemeId(settings: Settings): String {
    var id = Uuid.random().toString()
    while (id == LUZZY_THEME_ID || settings.customThemes.any { it.id == id }) {
        id = Uuid.random().toString()
    }
    return id
}

private fun checkExpectedRevision(current: CustomTheme, expectedRevision: Long?) {
    if (expectedRevision != null && expectedRevision != current.revision) {
        toolFailure(
            "revision_conflict",
            "主题已被其他操作修改",
            "expected_revision" to expectedRevision,
            "current_revision" to current.revision,
        )
    }
}

private fun builtinAsCustomTheme(): CustomTheme {
    val preset = LuzzyThemePreset
    val light = resolvedThemeColorMap(preset.standardLight, preset.extendLight)
    val dark = resolvedThemeColorMap(preset.standardDark, preset.extendDark)
    return CustomTheme(
        id = LUZZY_THEME_ID,
        name = "Luzzy 暖灰",
        primaryColorArgb = light["primary"] ?: 0xFF405C70L,
        secondaryColorArgb = light["secondary"],
        tertiaryColorArgb = light["tertiary"],
        lightColors = light,
        darkColors = dark,
        typography = preset.effectiveTypographyOptions(),
        shapes = preset.effectiveShapeOptions(),
        components = preset.effectiveComponentOptions(),
        system = preset.effectiveSystemOptions(),
        version = "1.0",
        updatedAt = 0L,
        revision = 0L,
    )
}

private fun parseThemeConfigPatch(args: JsonObject, metaKeys: Set<String>): ThemeParseOutcome {
    val issues = mutableListOf<ThemeIssue>()
    val allowedKeys = THEME_CONFIG_FIELDS + metaKeys
    args.keys
        .filter { it !in allowedKeys }
        .forEach { key ->
            issues += ThemeIssue(
                field = key,
                code = "unknown_key",
                message = "不支持的字段：$key",
                allowed = allowedKeys.sorted(),
            )
        }

    var patch = ThemeConfigPatch()
    if (args.containsKey("name")) {
        val raw = args["name"]
        val value = args.safeStringValue("name")
        if (raw is JsonNull || value == null) {
            issues += ThemeIssue("name", "type", "name 必须是字符串")
        } else {
            patch = patch.copy(name = value.trim())
        }
    }
    val primary = parseColorPatch(args, "primary", issues)
    if (primary.specified) patch = patch.copy(primary = primary)
    val secondary = parseColorPatch(args, "secondary", issues)
    if (secondary.specified) patch = patch.copy(secondary = secondary)
    val tertiary = parseColorPatch(args, "tertiary", issues)
    if (tertiary.specified) patch = patch.copy(tertiary = tertiary)
    val lightColors = parseColorMapPatch(args, "light_colors", issues)
    if (lightColors.specified) patch = patch.copy(lightColors = lightColors)
    val darkColors = parseColorMapPatch(args, "dark_colors", issues)
    if (darkColors.specified) patch = patch.copy(darkColors = darkColors)
    if (args.containsKey("typography")) {
        patch = patch.copy(typography = parseTypographyPatch(args["typography"], issues))
    }
    if (args.containsKey("shapes")) {
        patch = patch.copy(shapes = parseShapePatch(args["shapes"], issues))
    }
    if (args.containsKey("components")) {
        patch = patch.copy(components = parseComponentPatch(args["components"], issues))
    }
    if (args.containsKey("system")) {
        patch = patch.copy(system = parseSystemPatch(args["system"], issues))
    }
    if (args.containsKey("version")) {
        val raw = args["version"]
        val value = args.safeStringValue("version")
        if (raw is JsonNull || value == null) {
            issues += ThemeIssue("version", "type", "version 必须是字符串")
        } else {
            patch = patch.copy(version = value.trim())
        }
    }
    return ThemeParseOutcome(patch, issues)
}

private fun parseColorPatch(
    args: JsonObject,
    key: String,
    issues: MutableList<ThemeIssue>,
): FieldPatch<Long?> {
    if (!args.containsKey(key)) return FieldPatch.unset()
    val element = args[key] ?: return FieldPatch.unset()
    if (element is JsonNull) return FieldPatch.set(null)
    val color = parseThemeColorValue(element)
    if (color == null) {
        issues += ThemeIssue(
            key,
            "color",
            "$key 必须是 #RRGGBB / #AARRGGBB、#RGB 或 32 位 ARGB 整数",
        )
        return FieldPatch.unset()
    }
    return FieldPatch.set(color)
}

private fun parseColorMapPatch(
    args: JsonObject,
    key: String,
    issues: MutableList<ThemeIssue>,
): FieldPatch<ThemeColorMapUpdate> {
    if (!args.containsKey(key)) return FieldPatch.unset()
    val element = args[key]
    if (element is JsonNull) return FieldPatch.set(ThemeColorMapUpdate(clearAll = true))
    if (element !is JsonObject) {
        issues += ThemeIssue(key, "type", "$key 必须是颜色映射对象或 null")
        return FieldPatch.unset()
    }
    val values = linkedMapOf<String, Long?>()
    element.forEach { (colorKey, value) ->
        if (colorKey !in THEME_COLOR_KEYS) {
            issues += ThemeIssue(
                "$key.$colorKey",
                "unknown_key",
                "未知颜色键：$colorKey",
                allowed = THEME_COLOR_KEYS.sorted(),
            )
            return@forEach
        }
        if (value is JsonNull) {
            values[colorKey] = null
            return@forEach
        }
        val color = parseThemeColorValue(value)
        if (color == null) {
            issues += ThemeIssue(
                "$key.$colorKey",
                "color",
                "颜色必须是 #RRGGBB / #AARRGGBB、#RGB、32 位 ARGB 整数或 null",
            )
        } else {
            values[colorKey] = color
        }
    }
    return FieldPatch.set(ThemeColorMapUpdate(clearAll = false, values = values))
}

private fun parseTypographyPatch(
    element: JsonElement?,
    issues: MutableList<ThemeIssue>,
): ThemeTypographyPatch? {
    val obj = element as? JsonObject
    if (obj == null) {
        issues += ThemeIssue("typography", "type", "typography 必须是对象")
        return null
    }
    rejectUnknownNestedFields("typography", obj, TYPOGRAPHY_FIELDS, issues)
    var patch = ThemeTypographyPatch()
    if (obj.containsKey("font_family")) {
        val value = obj.safeStringValue("font_family")
        if (obj["font_family"] is JsonNull || value == null) {
            issues += ThemeIssue("typography.font_family", "type", "font_family 必须是字符串")
        } else {
            patch = patch.copy(fontFamily = value.lowercase())
        }
    }
    if (obj.containsKey("font_size_scale")) {
        val value = obj["font_size_scale"].finiteFloatOrNull()
        if (value == null) {
            issues += ThemeIssue("typography.font_size_scale", "type", "font_size_scale 必须是数字")
        } else {
            patch = patch.copy(fontSizeScale = value)
        }
    }
    if (obj.containsKey("line_height_scale")) {
        val value = obj["line_height_scale"].finiteFloatOrNull()
        if (value == null) {
            issues += ThemeIssue("typography.line_height_scale", "type", "line_height_scale 必须是数字")
        } else {
            patch = patch.copy(lineHeightScale = value)
        }
    }
    return patch
}

private fun parseShapePatch(
    element: JsonElement?,
    issues: MutableList<ThemeIssue>,
): ThemeShapePatch? {
    val obj = element as? JsonObject
    if (obj == null) {
        issues += ThemeIssue("shapes", "type", "shapes 必须是对象")
        return null
    }
    rejectUnknownNestedFields("shapes", obj, SHAPE_FIELDS, issues)
    fun read(field: String): Float? {
        if (!obj.containsKey(field)) return null
        val value = obj[field].finiteFloatOrNull()
        if (value == null) {
            issues += ThemeIssue("shapes.$field", "type", "$field 必须是数字")
        }
        return value
    }
    return ThemeShapePatch(
        extraSmallDp = read("extra_small_dp"),
        smallDp = read("small_dp"),
        mediumDp = read("medium_dp"),
        largeDp = read("large_dp"),
        extraLargeDp = read("extra_large_dp"),
    )
}

private fun parseComponentPatch(
    element: JsonElement?,
    issues: MutableList<ThemeIssue>,
): ThemeComponentPatch? {
    val obj = element as? JsonObject
    if (obj == null) {
        issues += ThemeIssue("components", "type", "components 必须是对象")
        return null
    }
    rejectUnknownNestedFields("components", obj, COMPONENT_FIELDS, issues)
    var patch = ThemeComponentPatch()
    if (obj.containsKey("spacing_scale")) {
        val value = obj["spacing_scale"].finiteFloatOrNull()
        if (value == null) {
            issues += ThemeIssue("components.spacing_scale", "type", "spacing_scale 必须是数字")
        } else {
            patch = patch.copy(spacingScale = value)
        }
    }
    if (obj.containsKey("shadow_elevation_dp")) {
        val value = obj["shadow_elevation_dp"].finiteFloatOrNull()
        if (value == null) {
            issues += ThemeIssue("components.shadow_elevation_dp", "type", "shadow_elevation_dp 必须是数字")
        } else {
            patch = patch.copy(shadowElevationDp = value)
        }
    }
    if (obj.containsKey("card_style")) {
        val value = obj.safeStringValue("card_style")
        if (obj["card_style"] is JsonNull || value == null) {
            issues += ThemeIssue("components.card_style", "type", "card_style 必须是字符串")
        } else {
            patch = patch.copy(cardStyle = value)
        }
    }
    if (obj.containsKey("button_style")) {
        val value = obj.safeStringValue("button_style")
        if (obj["button_style"] is JsonNull || value == null) {
            issues += ThemeIssue("components.button_style", "type", "button_style 必须是字符串")
        } else {
            patch = patch.copy(buttonStyle = value)
        }
    }
    return patch
}

private fun parseSystemPatch(
    element: JsonElement?,
    issues: MutableList<ThemeIssue>,
): ThemeSystemPatch? {
    val obj = element as? JsonObject
    if (obj == null) {
        issues += ThemeIssue("system", "type", "system 必须是对象")
        return null
    }
    rejectUnknownNestedFields("system", obj, SYSTEM_FIELDS, issues)
    var patch = ThemeSystemPatch()
    if (obj.containsKey("color_mode")) {
        val value = obj.safeStringValue("color_mode")
        if (obj["color_mode"] is JsonNull || value == null) {
            issues += ThemeIssue("system.color_mode", "type", "color_mode 必须是字符串")
        } else {
            patch = patch.copy(colorMode = value.lowercase())
        }
    }
    if (obj.containsKey("pure_black_dark")) {
        val value = obj["pure_black_dark"].strictBooleanOrNull()
        if (value == null) {
            issues += ThemeIssue("system.pure_black_dark", "type", "pure_black_dark 必须是布尔值")
        } else {
            patch = patch.copy(pureBlackDark = value)
        }
    }
    if (obj.containsKey("high_contrast")) {
        val value = obj["high_contrast"].strictBooleanOrNull()
        if (value == null) {
            issues += ThemeIssue("system.high_contrast", "type", "high_contrast 必须是布尔值")
        } else {
            patch = patch.copy(highContrast = value)
        }
    }
    return patch
}

private fun rejectUnknownNestedFields(
    prefix: String,
    obj: JsonObject,
    allowed: Set<String>,
    issues: MutableList<ThemeIssue>,
) {
    obj.keys
        .filter { it !in allowed }
        .forEach { key ->
            issues += ThemeIssue(
                field = "$prefix.$key",
                code = "unknown_key",
                message = "未知字段：$prefix.$key",
                allowed = allowed.sorted(),
            )
        }
}

private fun applyThemeConfigPatch(theme: CustomTheme, patch: ThemeConfigPatch): CustomTheme {
    val light = applyColorMapPatch(theme.lightColors, patch.lightColors)
    val dark = applyColorMapPatch(theme.darkColors, patch.darkColors)
    val primary = when {
        !patch.primary.specified -> theme.primaryColorArgb
        patch.primary.value == null -> DEFAULT_PRIMARY_ARGB
        else -> patch.primary.value!!
    }
    return theme.copy(
        name = patch.name?.trim() ?: theme.name,
        primaryColorArgb = primary,
        secondaryColorArgb = if (patch.secondary.specified) patch.secondary.value else theme.secondaryColorArgb,
        tertiaryColorArgb = if (patch.tertiary.specified) patch.tertiary.value else theme.tertiaryColorArgb,
        lightColors = light,
        darkColors = dark,
        typography = patch.typography?.let { applyTypographyPatch(theme.typography, it) } ?: theme.typography,
        shapes = patch.shapes?.let { applyShapePatch(theme.shapes, it) } ?: theme.shapes,
        components = patch.components?.let { applyComponentPatch(theme.components, it) } ?: theme.components,
        system = patch.system?.let { applySystemPatch(theme.system, it) } ?: theme.system,
        version = patch.version ?: theme.version,
    )
}

private fun applyColorMapPatch(
    current: Map<String, Long>,
    patch: FieldPatch<ThemeColorMapUpdate>,
): Map<String, Long> {
    if (!patch.specified) return current
    val update = patch.value ?: return current
    if (update.clearAll) return emptyMap()
    val next = current.toMutableMap()
    update.values.forEach { (key, value) ->
        if (value == null) next.remove(key) else next[key] = value
    }
    return next
}

private fun applyTypographyPatch(
    current: ThemeTypographyOptions,
    patch: ThemeTypographyPatch,
): ThemeTypographyOptions = current.copy(
    fontFamily = patch.fontFamily ?: current.fontFamily,
    fontSizeScale = patch.fontSizeScale ?: current.fontSizeScale,
    lineHeightScale = patch.lineHeightScale ?: current.lineHeightScale,
)

private fun applyShapePatch(current: ThemeShapeOptions, patch: ThemeShapePatch): ThemeShapeOptions = current.copy(
    extraSmallDp = patch.extraSmallDp ?: current.extraSmallDp,
    smallDp = patch.smallDp ?: current.smallDp,
    mediumDp = patch.mediumDp ?: current.mediumDp,
    largeDp = patch.largeDp ?: current.largeDp,
    extraLargeDp = patch.extraLargeDp ?: current.extraLargeDp,
)

private fun applyComponentPatch(
    current: ThemeComponentOptions,
    patch: ThemeComponentPatch,
): ThemeComponentOptions = current.copy(
    spacingScale = patch.spacingScale ?: current.spacingScale,
    shadowElevationDp = patch.shadowElevationDp ?: current.shadowElevationDp,
    cardStyle = patch.cardStyle ?: current.cardStyle,
    buttonStyle = patch.buttonStyle ?: current.buttonStyle,
)

private fun applySystemPatch(current: ThemeSystemOptions, patch: ThemeSystemPatch): ThemeSystemOptions = current.copy(
    colorMode = patch.colorMode ?: current.colorMode,
    pureBlackDark = patch.pureBlackDark ?: current.pureBlackDark,
    highContrast = patch.highContrast ?: current.highContrast,
)

private fun validateTheme(theme: CustomTheme): ThemeValidation {
    val issues = mutableListOf<ThemeIssue>()
    if (theme.name.isBlank()) {
        issues += ThemeIssue("name", "required", "主题名称不能为空")
    } else if (theme.name.length > 60) {
        issues += ThemeIssue("name", "range", "主题名称长度必须为 1-60 字符")
    }
    if (theme.id.isBlank()) {
        issues += ThemeIssue("id", "required", "主题 ID 不能为空")
    } else if (theme.id.length > 100 || theme.id.contains('/') || theme.id.contains('\\')) {
        issues += ThemeIssue("id", "invalid", "主题 ID 不合法")
    }
    listOf(
        "primary_color_argb" to theme.primaryColorArgb,
        "secondary_color_argb" to theme.secondaryColorArgb,
        "tertiary_color_argb" to theme.tertiaryColorArgb,
    ).forEach { (field, value) ->
        if (value != null && value !in 0L..0xFFFFFFFFL) {
            issues += ThemeIssue(field, "color", "颜色必须是 32 位 ARGB")
        }
    }
    listOf("light_colors" to theme.lightColors, "dark_colors" to theme.darkColors).forEach { (field, map) ->
        map.forEach { (key, value) ->
            if (key !in THEME_COLOR_KEYS) {
                issues += ThemeIssue("$field.$key", "unknown_key", "未知颜色键 $key")
            }
            if (value !in 0L..0xFFFFFFFFL) {
                issues += ThemeIssue("$field.$key", "color", "颜色必须是 32 位 ARGB")
            }
        }
    }
    if (theme.typography.fontFamily !in setOf("default", "serif", "monospace", "alibaba")) {
        issues += ThemeIssue("typography.font_family", "enum", "字体族不受支持")
    }
    if (!theme.typography.fontSizeScale.isFinite() || theme.typography.fontSizeScale !in 0.75f..1.5f) {
        issues += ThemeIssue("typography.font_size_scale", "range", "字号倍率必须在 0.75-1.5")
    }
    if (!theme.typography.lineHeightScale.isFinite() || theme.typography.lineHeightScale !in 0.75f..1.75f) {
        issues += ThemeIssue("typography.line_height_scale", "range", "行高倍率必须在 0.75-1.75")
    }
    listOf(
        "shapes.extra_small_dp" to theme.shapes.extraSmallDp,
        "shapes.small_dp" to theme.shapes.smallDp,
        "shapes.medium_dp" to theme.shapes.mediumDp,
        "shapes.large_dp" to theme.shapes.largeDp,
        "shapes.extra_large_dp" to theme.shapes.extraLargeDp,
    ).forEach { (field, value) ->
        if (!value.isFinite() || value !in 0f..64f) {
            issues += ThemeIssue(field, "range", "圆角必须在 0-64 dp")
        }
    }
    if (!theme.components.spacingScale.isFinite() || theme.components.spacingScale !in 0.5f..2f) {
        issues += ThemeIssue("components.spacing_scale", "range", "间距倍率必须在 0.5-2")
    }
    if (!theme.components.shadowElevationDp.isFinite() || theme.components.shadowElevationDp !in 0f..24f) {
        issues += ThemeIssue("components.shadow_elevation_dp", "range", "阴影高度必须在 0-24 dp")
    }
    if (theme.components.cardStyle !in setOf("elevated", "outlined", "filled")) {
        issues += ThemeIssue("components.card_style", "enum", "卡片样式不受支持")
    }
    if (theme.components.buttonStyle !in setOf("filled", "tonal", "outlined", "text")) {
        issues += ThemeIssue("components.button_style", "enum", "按钮样式不受支持")
    }
    if (theme.system.colorMode !in setOf("system", "light", "dark")) {
        issues += ThemeIssue("system.color_mode", "enum", "明暗模式取值无效")
    }
    if (theme.version.isBlank()) {
        issues += ThemeIssue("version", "required", "主题版本不能为空")
    } else if (theme.version.length > 32) {
        issues += ThemeIssue("version", "range", "主题版本长度不能超过 32 字符")
    }
    return ThemeValidation(issues.isEmpty(), issues)
}

private fun combineIssues(vararg groups: List<ThemeIssue>): List<ThemeIssue> =
    groups.flatMap { it }.distinctBy { Triple(it.field, it.code, it.message) }

private fun throwThemeValidation(validation: ThemeValidation): Nothing {
    val first = validation.issues.firstOrNull()
    val details = buildList<Pair<String, Any?>> {
        first?.field?.takeIf { it.isNotBlank() }?.let { add("field" to it) }
        add("issues" to validation.issues.map { it.toJson() })
    }
    toolFailure(
        "validation_failed",
        first?.message ?: "主题配置校验失败",
        *details.toTypedArray(),
    )
}

private fun themeModifiedFields(before: CustomTheme, after: CustomTheme): List<String> = buildList {
    if (before.name != after.name) add("name")
    if (before.primaryColorArgb != after.primaryColorArgb) add("primary")
    if (before.secondaryColorArgb != after.secondaryColorArgb) add("secondary")
    if (before.tertiaryColorArgb != after.tertiaryColorArgb) add("tertiary")
    if (before.lightColors != after.lightColors) add("light_colors")
    if (before.darkColors != after.darkColors) add("dark_colors")
    if (before.typography != after.typography) add("typography")
    if (before.shapes != after.shapes) add("shapes")
    if (before.components != after.components) add("components")
    if (before.system != after.system) add("system")
    if (before.version != after.version) add("version")
}

private fun buildThemePreview(theme: CustomTheme): JsonObject {
    val resolved = resolvedThemeMaps(theme)
    val checks = contrastChecks(resolved)
    val transparencyWarnings = transparencyWarnings(theme)
    val accessibilityWarnings = buildList {
        checks
            .filter { !it.aa || it.transparent }
            .forEach { add(it.toJson()) }
        addAll(transparencyWarnings)
    }.distinctBy { it.toString() }
    return obj(
        "resolved" to resolved,
        "contrast_checks" to checks.map { it.toJson() },
        "accessibility_warnings" to accessibilityWarnings,
        "transparency_warnings" to transparencyWarnings,
        "typography" to typographyToJson(theme.typography),
        "shapes" to shapesToJson(theme.shapes),
        "components" to componentsToJson(theme.components),
        "system" to systemToJson(theme.system),
        "version" to theme.version,
    )
}

private fun transparencyWarnings(theme: CustomTheme): List<JsonObject> = buildList {
    fun addWarning(field: String, argb: Long) {
        val alpha = themeArgbAlpha(argb)
        if (alpha < 255) {
            add(
                obj(
                    "field" to field,
                    "code" to "transparent_color",
                    "value" to themeArgbToHex(argb),
                    "alpha" to alpha,
                    "message" to "颜色带有透明度，渲染时将与背景混合，请确认对比度",
                )
            )
        }
    }
    addWarning("primary", theme.primaryColorArgb)
    theme.secondaryColorArgb?.let { addWarning("secondary", it) }
    theme.tertiaryColorArgb?.let { addWarning("tertiary", it) }
    theme.lightColors.forEach { (key, value) -> addWarning("light_colors.$key", value) }
    theme.darkColors.forEach { (key, value) -> addWarning("dark_colors.$key", value) }
}

private fun resolvedThemeMaps(theme: CustomTheme): JsonObject = obj(
    "light" to resolvedThemeMaps(
        theme.generateColorScheme(dark = false),
        theme.extendColors(dark = false, base = lightExtendColors()),
    ),
    "dark" to resolvedThemeMaps(
        theme.generateColorScheme(dark = true),
        theme.extendColors(dark = true, base = darkExtendColors()),
    ),
)

private fun resolvedThemeMaps(scheme: ColorScheme, extend: ExtendColors): JsonObject {
    val map = resolvedThemeColorMap(scheme, extend)
    return JsonObject(map.mapValues { (_, value) -> JsonPrimitive(themeArgbToHex(value)) })
}

private fun resolvedThemeColorMap(scheme: ColorScheme, extend: ExtendColors): Map<String, Long> = linkedMapOf(
    "primary" to scheme.primary.argbLong(),
    "onPrimary" to scheme.onPrimary.argbLong(),
    "primaryContainer" to scheme.primaryContainer.argbLong(),
    "onPrimaryContainer" to scheme.onPrimaryContainer.argbLong(),
    "inversePrimary" to scheme.inversePrimary.argbLong(),
    "secondary" to scheme.secondary.argbLong(),
    "onSecondary" to scheme.onSecondary.argbLong(),
    "secondaryContainer" to scheme.secondaryContainer.argbLong(),
    "onSecondaryContainer" to scheme.onSecondaryContainer.argbLong(),
    "tertiary" to scheme.tertiary.argbLong(),
    "onTertiary" to scheme.onTertiary.argbLong(),
    "tertiaryContainer" to scheme.tertiaryContainer.argbLong(),
    "onTertiaryContainer" to scheme.onTertiaryContainer.argbLong(),
    "background" to scheme.background.argbLong(),
    "onBackground" to scheme.onBackground.argbLong(),
    "surface" to scheme.surface.argbLong(),
    "onSurface" to scheme.onSurface.argbLong(),
    "surfaceTint" to scheme.surfaceTint.argbLong(),
    "surfaceVariant" to scheme.surfaceVariant.argbLong(),
    "onSurfaceVariant" to scheme.onSurfaceVariant.argbLong(),
    "surfaceDim" to scheme.surfaceDim.argbLong(),
    "surfaceBright" to scheme.surfaceBright.argbLong(),
    "surfaceContainerLowest" to scheme.surfaceContainerLowest.argbLong(),
    "surfaceContainerLow" to scheme.surfaceContainerLow.argbLong(),
    "surfaceContainer" to scheme.surfaceContainer.argbLong(),
    "surfaceContainerHigh" to scheme.surfaceContainerHigh.argbLong(),
    "surfaceContainerHighest" to scheme.surfaceContainerHighest.argbLong(),
    "inverseSurface" to scheme.inverseSurface.argbLong(),
    "inverseOnSurface" to scheme.inverseOnSurface.argbLong(),
    "outline" to scheme.outline.argbLong(),
    "outlineVariant" to scheme.outlineVariant.argbLong(),
    "error" to scheme.error.argbLong(),
    "onError" to scheme.onError.argbLong(),
    "errorContainer" to scheme.errorContainer.argbLong(),
    "onErrorContainer" to scheme.onErrorContainer.argbLong(),
    "scrim" to scheme.scrim.argbLong(),
    "success" to extend.success.argbLong(),
    "warning" to extend.warning.argbLong(),
    "info" to extend.info.argbLong(),
    "divider" to scheme.outlineVariant.argbLong(),
    "border" to scheme.outline.argbLong(),
)

private fun androidx.compose.ui.graphics.Color.argbLong(): Long = toArgb().toLong() and 0xFFFFFFFFL

private fun contrastChecks(resolved: JsonObject): List<ThemeContrastCheck> {
    val pairs = listOf(
        "onBackground" to "background",
        "onSurface" to "surface",
        "onPrimary" to "primary",
        "onSecondary" to "secondary",
        "onTertiary" to "tertiary",
        "onError" to "error",
        "onPrimaryContainer" to "primaryContainer",
        "onSurfaceVariant" to "surfaceVariant",
    )
    return buildList {
        listOf("light", "dark").forEach { schemeName ->
            val scheme = resolved[schemeName] as? JsonObject ?: return@forEach
            pairs.forEach { (foregroundKey, backgroundKey) ->
                val fg = parseHexColorOrNull(scheme[foregroundKey]?.toString()?.trim('"') ?: "") ?: 0L
                val bg = parseHexColorOrNull(scheme[backgroundKey]?.toString()?.trim('"') ?: "") ?: 0L
                val opaqueBackdrop = if (schemeName == "dark") 0xFF000000L else 0xFFFFFFFFL
                val effectiveBg = compositeOverOpaque(bg, opaqueBackdrop)
                val effectiveFg = compositeOverOpaque(fg, effectiveBg)
                val ratio = themeContrastRatio(effectiveFg, effectiveBg)
                add(
                    ThemeContrastCheck(
                        scheme = schemeName,
                        pair = "$foregroundKey/$backgroundKey",
                        foreground = fg,
                        background = bg,
                        effectiveForeground = effectiveFg,
                        effectiveBackground = effectiveBg,
                        ratio = ratio,
                        transparent = themeArgbAlpha(fg) < 255 || themeArgbAlpha(bg) < 255,
                    )
                )
            }
        }
    }
}

private fun themeContrastRatio(foreground: Long, background: Long): Double {
    val first = themeRelativeLuminance(foreground)
    val second = themeRelativeLuminance(background)
    val lighter = maxOf(first, second)
    val darker = minOf(first, second)
    return (lighter + 0.05) / (darker + 0.05)
}

private fun themeRelativeLuminance(argb: Long): Double {
    fun channel(shift: Int): Double {
        val value = ((argb shr shift) and 0xFFL).toDouble() / 255.0
        return if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
    }
    return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
}

private fun compositeOverOpaque(foreground: Long, opaqueBackdrop: Long): Long {
    val alpha = themeArgbAlpha(foreground).toDouble() / 255.0
    fun channel(shift: Int): Long {
        val fg = ((foreground ushr shift) and 0xFFL).toDouble()
        val bg = ((opaqueBackdrop ushr shift) and 0xFFL).toDouble()
        return (fg * alpha + bg * (1.0 - alpha)).roundToLong().coerceIn(0L, 255L)
    }
    return 0xFF000000L or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
}

private fun themeArgbAlpha(argb: Long): Int = ((argb ushr 24) and 0xFFL).toInt()

private fun round2(value: Double): Double = kotlin.math.round(value * 100.0) / 100.0

private fun themeToJson(theme: CustomTheme): JsonObject = obj(
    "id" to theme.id,
    "name" to theme.name,
    "primary" to themeArgbToHex(theme.primaryColorArgb),
    "secondary" to theme.secondaryColorArgb?.let(::themeArgbToHex),
    "tertiary" to theme.tertiaryColorArgb?.let(::themeArgbToHex),
    "light_colors" to theme.lightColors.mapValues { (_, value) -> themeArgbToHex(value) },
    "dark_colors" to theme.darkColors.mapValues { (_, value) -> themeArgbToHex(value) },
    "typography" to typographyToJson(theme.typography),
    "shapes" to shapesToJson(theme.shapes),
    "components" to componentsToJson(theme.components),
    "system" to systemToJson(theme.system),
    "version" to theme.version,
    "updated_at" to theme.updatedAt.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it).toString() },
    "revision" to theme.revision,
)

private fun typographyToJson(options: ThemeTypographyOptions): JsonObject = obj(
    "font_family" to options.fontFamily,
    "font_size_scale" to options.fontSizeScale,
    "line_height_scale" to options.lineHeightScale,
)

private fun shapesToJson(options: ThemeShapeOptions): JsonObject = obj(
    "extra_small_dp" to options.extraSmallDp,
    "small_dp" to options.smallDp,
    "medium_dp" to options.mediumDp,
    "large_dp" to options.largeDp,
    "extra_large_dp" to options.extraLargeDp,
)

private fun componentsToJson(options: ThemeComponentOptions): JsonObject = obj(
    "spacing_scale" to options.spacingScale,
    "shadow_elevation_dp" to options.shadowElevationDp,
    "card_style" to options.cardStyle,
    "button_style" to options.buttonStyle,
)

private fun systemToJson(options: ThemeSystemOptions): JsonObject = obj(
    "color_mode" to options.colorMode,
    "pure_black_dark" to options.pureBlackDark,
    "high_contrast" to options.highContrast,
)

private fun parseImportedTheme(obj: JsonObject): ImportedTheme {
    val issues = mutableListOf<ThemeIssue>()
    val allowedKeys = THEME_CONFIG_FIELDS + IMPORT_METADATA_FIELDS
    obj.keys
        .filter { it !in allowedKeys }
        .forEach { key ->
            issues += ThemeIssue(
                field = key,
                code = "unknown_key",
                message = "不支持的字段：$key",
                allowed = allowedKeys.sorted(),
            )
        }

    val configMap = linkedMapOf<String, JsonElement>()
    THEME_CONFIG_FIELDS.forEach { key ->
        if (obj.containsKey(key)) configMap[key] = obj.getValue(key)
    }
    if ("primary" !in configMap) {
        obj["primary_color_argb"]?.let { configMap["primary"] = it }
    }
    if ("secondary" !in configMap) {
        obj["secondary_color_argb"]?.let { configMap["secondary"] = it }
    }
    if ("tertiary" !in configMap) {
        obj["tertiary_color_argb"]?.let { configMap["tertiary"] = it }
    }
    val parsed = parseThemeConfigPatch(JsonObject(configMap), emptySet())
    issues += parsed.issues

    val id = when {
        !obj.containsKey("id") || obj["id"] is JsonNull -> Uuid.random().toString()
        else -> obj.safeStringValue("id") ?: run {
            issues += ThemeIssue("id", "type", "id 必须是字符串")
            Uuid.random().toString()
        }
    }
    val updatedAt = parseImportedUpdatedAt(obj, issues)
    val revision = parseImportedRevision(obj, issues)
    val base = CustomTheme(
        id = id,
        name = "",
        updatedAt = updatedAt,
        revision = revision,
    )
    val theme = applyThemeConfigPatch(base, parsed.patch)
        .copy(updatedAt = updatedAt, revision = revision)
    return ImportedTheme(theme, issues)
}

private fun parseImportedUpdatedAt(obj: JsonObject, issues: MutableList<ThemeIssue>): Long {
    if (!obj.containsKey("updated_at") || obj["updated_at"] is JsonNull) return 0L
    val element = obj["updated_at"]
    val primitive = element as? JsonPrimitive
    if (primitive == null || primitive is JsonNull) {
        issues += ThemeIssue("updated_at", "type", "updated_at 必须是 ISO 时间字符串或毫秒整数")
        return 0L
    }
    if (primitive.isString) {
        val parsed = runCatching { Instant.parse(primitive.content).toEpochMilli() }.getOrNull()
        if (parsed == null) {
            issues += ThemeIssue("updated_at", "type", "updated_at 不是有效的 ISO 时间")
            return 0L
        }
        return parsed
    }
    val millis = primitive.content.toLongOrNull()
    if (millis == null || millis < 0L) {
        issues += ThemeIssue("updated_at", "type", "updated_at 必须是 ISO 时间字符串或非负毫秒整数")
        return 0L
    }
    return millis
}

private fun parseImportedRevision(obj: JsonObject, issues: MutableList<ThemeIssue>): Long {
    if (!obj.containsKey("revision") || obj["revision"] is JsonNull) return 0L
    val primitive = obj["revision"] as? JsonPrimitive
    if (primitive == null || primitive is JsonNull || primitive.isString) {
        issues += ThemeIssue("revision", "type", "revision 必须是非负整数")
        return 0L
    }
    val value = primitive.content.toLongOrNull()
    if (value == null) {
        issues += ThemeIssue("revision", "type", "revision 必须是非负整数")
        return 0L
    }
    if (value < 0L) {
        issues += ThemeIssue("revision", "range", "revision 不能为负数")
        return 0L
    }
    return value
}

private fun parseHexColorOrNull(raw: String): Long? {
    val text = raw.trim()
    if (text.isEmpty()) return null
    val hex = text.removePrefix("#")
    val expanded = when (hex.length) {
        3 -> hex.map { "$it$it" }.joinToString("")
        6 -> "FF$hex"
        8 -> hex
        else -> return null
    }
    if (expanded.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) return null
    return expanded.toLongOrNull(16)?.takeIf { it in 0L..0xFFFFFFFFL }
}

private fun parseThemeColorValue(element: JsonElement): Long? {
    val primitive = element as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    if (primitive.isString) return parseHexColorOrNull(primitive.content)
    return primitive.content.toLongOrNull()?.takeIf { it in 0L..0xFFFFFFFFL }
}

private fun themeArgbToHex(argb: Long): String {
    val value = argb and 0xFFFFFFFFL
    return if ((value ushr 24) == 0xFFL) {
        String.format(Locale.ROOT, "#%06X", value and 0xFFFFFFL)
    } else {
        String.format(Locale.ROOT, "#%08X", value)
    }
}

private fun JsonObject.safeStringValue(key: String): String? {
    val element = this[key] ?: return null
    if (element is JsonNull) return null
    val primitive = element as? JsonPrimitive ?: return null
    if (!primitive.isString) return null
    return primitive.contentOrNull
}

private fun JsonElement?.finiteFloatOrNull(): Float? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull || primitive.isString) return null
    return primitive.content.toFloatOrNull()?.takeIf { it.isFinite() }
}

private fun JsonElement?.strictBooleanOrNull(): Boolean? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull || primitive.isString) return null
    return primitive.booleanOrNull
}

private fun JsonObject.requiredStringArg(key: String): String =
    nonBlankStringField(key) ?: toolFailure("invalid_argument", "$key 必填", "field" to key)

private fun JsonObject.optionalNonBlankStringArg(key: String): String? {
    if (!containsKey(key) || get(key) is JsonNull) return null
    return nonBlankStringField(key) ?: toolFailure("invalid_argument", "$key 不能为空", "field" to key)
}

private fun JsonObject.optionalRevisionArg(key: String): Long? {
    val value = longFieldValue(key) ?: return null
    if (value < 0L) toolFailure("invalid_argument", "$key 必须是非负整数", "field" to key)
    return value
}

private fun JsonObject.dryRunFlag(): Boolean = boolFieldValue("dry_run") ?: false

private fun JsonObject.boolValue(key: String): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull ?: false

private fun JsonObject.merge(vararg values: Pair<String, Any?>): JsonObject = JsonObject(this + obj(*values))

private fun strictObjectField(
    description: String,
    properties: Map<String, JsonObject>,
): JsonObject = JsonObject(
    objectField(description, properties) + ("additionalProperties" to JsonPrimitive(false))
)

private fun themeNumberField(description: String, minimum: Double, maximum: Double): JsonObject = buildJsonObject {
    put("type", "number")
    put("description", description)
    put("minimum", minimum)
    put("maximum", maximum)
}

private fun revisionField(description: String): JsonObject = buildJsonObject {
    put("type", "integer")
    put("description", description)
    put("minimum", 0)
}

private val themeConfigProps: Map<String, JsonObject> = mapOf(
    "name" to strField("主题名称（1-60 字符）"),
    "primary" to anyField("主色，支持 #RRGGBB / #AARRGGBB / #RGB 或 32 位 ARGB 整数"),
    "secondary" to anyField("次色，#RRGGBB / #AARRGGBB；null 清除"),
    "tertiary" to anyField("强调色，#RRGGBB / #AARRGGBB；null 清除"),
    "light_colors" to anyField("亮色覆盖映射，key 为 Material 颜色名，值 #RRGGBB / #AARRGGBB / null 删除；整表传 null 清空"),
    "dark_colors" to anyField("暗色覆盖映射，key 为 Material 颜色名，值 #RRGGBB / #AARRGGBB / null 删除；整表传 null 清空"),
    "typography" to strictObjectField(
        "字体与字号配置（仅允许已知字段）",
        mapOf(
            "font_family" to strField("字体族", enumValues = listOf("default", "serif", "monospace", "alibaba")),
            "font_size_scale" to themeNumberField("字号倍率 0.75-1.5", 0.75, 1.5),
            "line_height_scale" to themeNumberField("行高倍率 0.75-1.75", 0.75, 1.75),
        ),
    ),
    "shapes" to strictObjectField(
        "圆角配置（dp，仅允许已知字段）",
        mapOf(
            "extra_small_dp" to themeNumberField("extraSmall 圆角 0-64 dp", 0.0, 64.0),
            "small_dp" to themeNumberField("small 圆角 0-64 dp", 0.0, 64.0),
            "medium_dp" to themeNumberField("medium 圆角 0-64 dp", 0.0, 64.0),
            "large_dp" to themeNumberField("large 圆角 0-64 dp", 0.0, 64.0),
            "extra_large_dp" to themeNumberField("extraLarge 圆角 0-64 dp", 0.0, 64.0),
        ),
    ),
    "components" to strictObjectField(
        "组件样式选项（仅允许已知字段）",
        mapOf(
            "spacing_scale" to themeNumberField("间距倍率 0.5-2", 0.5, 2.0),
            "shadow_elevation_dp" to themeNumberField("阴影高度 0-24 dp", 0.0, 24.0),
            "card_style" to strField("卡片样式", enumValues = listOf("elevated", "outlined", "filled")),
            "button_style" to strField("按钮样式", enumValues = listOf("filled", "tonal", "outlined", "text")),
        ),
    ),
    "system" to strictObjectField(
        "系统显示选项（仅允许已知字段）",
        mapOf(
            "color_mode" to strField("明暗模式", enumValues = listOf("system", "light", "dark")),
            "pure_black_dark" to boolField("暗色模式使用纯黑背景"),
            "high_contrast" to boolField("启用高对比度动态配色"),
        ),
    ),
    "version" to strField("主题版本号，默认 1.0，最长 32 字符"),
)

private val themeCreateProps: Map<String, JsonObject> = themeConfigProps + mapOf(
    "id" to strField("可选的自定义主题 ID；不能使用内置主题 ID luzzy"),
    "based_on" to strField("可选，基于内置 luzzy 或已有自定义主题创建"),
    "dry_run" to boolField("仅预览，不保存，默认 false"),
)

private val themeUpdateProps: Map<String, JsonObject> = themeConfigProps + mapOf(
    "id" to strField("自定义主题 ID"),
    "expected_revision" to revisionField("可选，预期当前主题 revision；不匹配时拒绝写入"),
    "dry_run" to boolField("仅预览，默认 false"),
)

private val themeSaveProps: Map<String, JsonObject> = themeConfigProps + mapOf(
    "id" to strField("已有自定义主题 ID；不传则创建新主题"),
    "expected_revision" to revisionField("可选，更新时的预期当前 revision"),
    "dry_run" to boolField("仅预览，默认 false"),
)

private val themePreviewProps: Map<String, JsonObject> = mapOf(
    "id" to strField("源主题 ID，默认当前活动主题"),
    "configuration" to strictObjectField(
        "临时主题补丁对象，不保存；仅允许主题配置字段，未知字段或非对象会被拒绝",
        themeConfigProps,
    ),
)

private val themeDeleteProps: Map<String, JsonObject> = mapOf(
    "id" to strField("自定义主题 ID"),
    "fallback_to_default" to boolField("若正被使用则切回 luzzy，默认 false"),
    "dry_run" to boolField("仅预览，默认 false"),
    "expected_revision" to revisionField("可选，预期当前 revision"),
)

private val themeRestoreProps: Map<String, JsonObject> = mapOf(
    "id" to strField("主题 ID"),
    "revision" to strField("历史 revision ID"),
    "dry_run" to boolField("仅预览，默认 false"),
    "expected_revision" to revisionField("可选，当前主题存在时的预期 revision"),
)

private val themeImportProps: Map<String, JsonObject> = mapOf(
    "package" to objectField("theme_export 返回的 package 对象"),
    "new_id" to strField("可选，导入时分配的新主题 ID"),
    "overwrite" to boolField("是否覆盖已有自定义主题，默认 false"),
    "activate" to boolField("导入后是否立即激活，默认 false"),
    "dry_run" to boolField("仅校验并预览，默认 false"),
    "expected_revision" to revisionField("覆盖已有主题时的预期 revision"),
)
