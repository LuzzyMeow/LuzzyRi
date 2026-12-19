package me.rerere.rikkahub.data.craft

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

internal const val MAX_SCRIPT_BYTES = 4 * 1024 * 1024
internal const val MAX_PARAM_BYTES = 64 * 1024

internal data class CraftBuiltScript(val fileName: String, val script: String)

internal sealed interface CraftLaunch {
    data class Grid(val script: String, val open: String?, val save: String?, val print: String?) : CraftLaunch
    data class Word(val script: String) : CraftLaunch
    data class Pdf(val script: String) : CraftLaunch
    data class Deck(
        val script: String,
        val open: String?,
        val save: String?,
        val export: String?,
        val exportParams: JsonElement?,
    ) : CraftLaunch
    data class Photo(val open: String?, val save: String?, val commands: List<CraftCommandSpec>) : CraftLaunch
    data class Film(val script: String, val open: String?, val save: String?) : CraftLaunch
    data class Sound(val script: String, val open: String?, val save: String?, val export: String?) : CraftLaunch
}

internal fun buildCraftLaunch(
    app: CraftApp,
    commands: List<CraftCommandSpec>,
    openPath: String?,
    savePath: String?,
    exportPath: String?,
    exportParams: JsonElement?,
    printRange: String?,
    pdfDocCommands: Set<String> = emptySet(),
): CraftLaunch? {
    commands.forEach { command ->
        require(command.params.toString().toByteArray().size <= MAX_PARAM_BYTES) {
            "命令 ${command.id} 的参数超过 64 KiB"
        }
    }
    val launch = when (app.adapter) {
        CraftAdapter.Grid -> CraftLaunch.Grid(
            script = commands.joinToString("\n") { "${it.id}=${it.params.paramObject()}" },
            open = openPath,
            save = savePath,
            print = printRange,
        )

        CraftAdapter.Word -> CraftLaunch.Word(buildWordScript(commands, openPath, savePath, exportPath))
        CraftAdapter.Pdf -> CraftLaunch.Pdf(buildPdfScript(app, commands, openPath, savePath, exportPath, pdfDocCommands))
        CraftAdapter.Deck -> CraftLaunch.Deck(
            script = commands.joinToString("\n") { "${it.id}=${it.params.paramObject()}" },
            open = openPath,
            save = savePath,
            export = exportPath,
            exportParams = exportParams,
        )

        CraftAdapter.Photo -> {
            require(exportPath == null) { "PhotoCraft 不支持独立 export；请使用 save 输出" }
            CraftLaunch.Photo(openPath, savePath, commands)
        }
        CraftAdapter.Film -> CraftLaunch.Film(
            script = buildFilmScript(commands, exportPath, exportParams),
            open = openPath,
            save = savePath,
        )

        CraftAdapter.Sound -> CraftLaunch.Sound(
            script = commands.joinToString("\n") { "${it.id} ${it.params.paramObject()}" },
            open = openPath,
            save = savePath,
            export = exportPath,
        )
    }
    launchScript(launch)?.let { script ->
        require(script.toByteArray().size <= MAX_SCRIPT_BYTES) { "脚本超过 4 MiB, 请减少单次命令或内联数据" }
    }
    return launch
}

internal fun buildCraftScript(
    app: CraftApp,
    commands: List<CraftCommandSpec>,
    openPath: String?,
    savePath: String?,
    exportPath: String?,
    exportParams: JsonElement?,
    pdfDocCommands: Set<String> = emptySet(),
): CraftBuiltScript? {
    val launch = buildCraftLaunch(app, commands, openPath, savePath, exportPath, exportParams, null, pdfDocCommands)
        ?: return null
    if (launch is CraftLaunch.Photo) return null
    val fileName = when (launch) {
        is CraftLaunch.Grid, is CraftLaunch.Film -> "commands.jsonl"
        is CraftLaunch.Word -> "commands.json"
        is CraftLaunch.Pdf -> "steps.json"
        is CraftLaunch.Deck, is CraftLaunch.Sound -> "commands.txt"
        is CraftLaunch.Photo -> error("PhotoCraft 没有脚本")
    }
    return CraftBuiltScript(fileName, requireNotNull(launchScript(launch)))
}

internal fun buildCraftInvocations(
    app: CraftApp,
    scriptPath: String?,
    openPath: String?,
    savePath: String?,
    exportPath: String?,
    exportParams: JsonElement?,
    printRange: String?,
    commands: List<CraftCommandSpec> = emptyList(),
    cliPath: String? = null,
): List<List<String>> {
    val launch = buildCraftLaunch(app, commands, openPath, savePath, exportPath, exportParams, printRange)
        ?: error("${app.name} 没有脚本")
    val cli = cliPath ?: "/craft/${app.id}/${app.version}/${app.archiveEntry}"
    val invocation: List<String> = when (launch) {
        is CraftLaunch.Grid -> buildList {
            add(cli)
            add("run")
            launch.open?.let { add("--in"); add(it) }
            add("--script")
            add(requireNotNull(scriptPath))
            launch.save?.let { add("--out"); add(it) }
            launch.print?.let { add("--print"); add(it) }
        }

        is CraftLaunch.Word, is CraftLaunch.Pdf -> listOf(cli, "run", "--script", requireNotNull(scriptPath))
        is CraftLaunch.Deck -> buildList {
            add(cli)
            add("run")
            launch.open?.let { add("--in"); add(it) }
            add("--cmd-file")
            add(requireNotNull(scriptPath))
            launch.save?.let { add("--save"); add(it) }
            launch.export?.let {
                add("--export")
                add(it)
                launch.exportParams?.takeUnless { value -> value is JsonNull }?.let { params ->
                    add("--export-params")
                    add(params.toString())
                }
            }
        }

        is CraftLaunch.Photo -> listOf(cli) + buildPhotoCraftArgs(app, launch.commands, launch.open, launch.save)
        is CraftLaunch.Film -> buildList {
            add(cli)
            launch.open?.let { add("--project"); add(it) }
            add("run")
            add(requireNotNull(scriptPath))
            launch.save?.let { add("--save-as"); add(it) }
        }

        is CraftLaunch.Sound -> buildList {
            add(cli)
            add("script")
            add(requireNotNull(scriptPath))
            launch.open?.let { add("--in"); add(it) }
            launch.save?.let { add("--save"); add(it) }
            launch.export?.let { add("--bounce"); add(it) }
            if (launch.save != null && launch.save == launch.open) add("--in-place")
        }
    }
    return listOf(invocation)
}

private fun launchScript(launch: CraftLaunch): String? = when (launch) {
    is CraftLaunch.Grid -> launch.script
    is CraftLaunch.Word -> launch.script
    is CraftLaunch.Pdf -> launch.script
    is CraftLaunch.Deck -> launch.script
    is CraftLaunch.Film -> launch.script
    is CraftLaunch.Sound -> launch.script
    is CraftLaunch.Photo -> null
}

private fun buildWordScript(
    commands: List<CraftCommandSpec>,
    openPath: String?,
    savePath: String?,
    exportPath: String?,
): String {
    val entries = commands.toMutableList()
    if (openPath == null && entries.none { it.id == "file.new" || it.id == "file.open" }) {
        entries.add(0, CraftCommandSpec("file.new"))
    }
    return buildJsonObject {
        openPath?.let { put("file", it) }
        putJsonArray("commands") {
            entries.forEach { entry ->
                add(buildJsonObject {
                    put("command", entry.id)
                    if (entry.params !is JsonNull) put("params", entry.params)
                })
            }
        }
        putJsonArray("save") {
            listOfNotNull(savePath, exportPath).distinct().forEach { add(it) }
        }
    }.toString()
}

private fun buildPdfScript(
    app: CraftApp,
    commands: List<CraftCommandSpec>,
    openPath: String?,
    savePath: String?,
    exportPath: String?,
    docCommands: Set<String>,
): String {
    savePath?.let { requirePdfPath(app, it, "save") }
    exportPath?.let { requirePdfPath(app, it, "export") }
    return buildJsonArray {
        openPath?.let { path ->
            add(buildJsonObject {
                put("tool", app.openCommand ?: "doc_open")
                putJsonObject("args") { put("path", path) }
            })
        }
        commands.forEach { command ->
            add(buildJsonObject {
                put("tool", command.id)
                val args = command.params.paramObject()
                val injectDoc = command.id in docCommands && "doc" !in args
                put("args", if (injectDoc) JsonObject(args + ("doc" to JsonPrimitive(1))) else args)
            })
        }
        listOfNotNull(savePath, exportPath).distinct().forEach { path ->
            add(buildJsonObject {
                put("tool", app.saveCommand ?: "doc_save")
                putJsonObject("args") {
                    put("doc", 1)
                    put("path", path)
                    put("full", true)
                }
            })
        }
    }.toString()
}

private fun requirePdfPath(app: CraftApp, path: String, kind: String) {
    require(path.substringAfterLast('.', "").equals("pdf", true)) {
        "${app.name} 的 $kind 只支持 .pdf 文件"
    }
}

private fun buildFilmScript(
    commands: List<CraftCommandSpec>,
    exportPath: String?,
    exportParams: JsonElement?,
): String {
    val entries = commands.toMutableList()
    if (exportPath != null) {
        val params = when (exportParams) {
            null, is JsonNull -> JsonObject(emptyMap())
            is JsonObject -> exportParams
            else -> error("FilmCraft exportParams 必须是 JSON 对象")
        }
        val exportCommand = CraftCommandSpec(
            "file.exportMedia",
            JsonObject(params + ("path" to JsonPrimitive(exportPath))),
        )
        require(exportCommand.params.toString().toByteArray().size <= MAX_PARAM_BYTES) {
            "命令 file.exportMedia 的参数超过 64 KiB"
        }
        entries.add(exportCommand)
    }
    return entries.joinToString("\n") { command ->
        buildJsonObject {
            put("id", command.id)
            put("params", command.params.paramObject())
        }.toString()
    }
}

internal fun buildPhotoCraftArgs(
    app: CraftApp,
    commands: List<CraftCommandSpec>,
    openPath: String?,
    savePath: String?,
    extraOutputArgs: List<String> = emptyList(),
): List<String> {
    val out = savePath ?: error("PhotoCraft 需要 save 输出路径")
    return buildList {
        add("run")
        if (openPath != null) add(openPath) else {
            add("--new")
            add("{}")
        }
        commands.forEach { command ->
            add("--cmd")
            add(command.id)
            add("--params")
            add(command.params.paramObject().toString())
        }
        add("--out")
        add(out)
        addAll(extraOutputArgs)
        if (out == openPath) add("--in-place")
    }
}

internal data class PhotoCraftConvertOptions(
    val format: String? = null,
    val quality: Int? = null,
    val width: Int? = null,
    val height: Int? = null,
    val colorspace: String? = null,
    val profile: String? = null,
    val tiffLayers: Boolean = false,
    val tiffCompression: String? = null,
    val metadata: String? = null,
    val resample: String? = null,
)

internal sealed interface PhotoCraftConvertPlan {
    /** 直接使用 `photocraft-cli convert <in> <out>`，适用于纯格式/质量转换。 */
    data class Convert(val args: List<String>) : PhotoCraftConvertPlan

    /** 需要缩放或色彩空间时，用 `run` + 真实引擎命令，再写到 out。 */
    data class Run(
        val commands: List<CraftCommandSpec>,
        val extraOutputArgs: List<String>,
    ) : PhotoCraftConvertPlan
}

internal fun buildPhotoCraftConvertPlan(
    app: CraftApp,
    openPath: String?,
    savePath: String?,
    options: PhotoCraftConvertOptions,
): PhotoCraftConvertPlan {
    require(app.id == CraftApps.PHOTOCRAFT) { "convert 仅适用于 PhotoCraft" }
    val open = openPath ?: error("PhotoCraft convert 需要 open 输入路径")
    val save = savePath ?: error("PhotoCraft convert 需要 save 输出路径")
    require((options.width == null) == (options.height == null)) {
        "PhotoCraft convert 的 width 与 height 必须同时提供"
    }
    options.width?.let { require(it in 1..300_000) { "width 必须在 1..300000" } }
    options.height?.let { require(it in 1..300_000) { "height 必须在 1..300000" } }
    options.quality?.let { require(it in 1..100) { "quality 必须在 1..100" } }

    val saveExtension = save.substringAfterLast('.', "").lowercase()
    require(saveExtension.isNotEmpty()) { "save 输出路径必须有扩展名: $save" }
    require(isCraftFormatSupported(app.formatsWrite, saveExtension)) {
        "PhotoCraft 不支持写入 .$saveExtension；可用: ${app.formatsWrite.joinToString(", ")}"
    }
    val format = options.format
        ?.trim()
        ?.removePrefix(".")
        ?.lowercase()
        ?.takeIf { it.isNotEmpty() }
    format?.let {
        require(isCraftFormatSupported(app.formatsWrite, it)) {
            "PhotoCraft 不支持输出格式 .$it；可用: ${app.formatsWrite.joinToString(", ")}"
        }
    }
    val effectiveFormat = format ?: saveExtension
    options.quality?.let {
        require(canonicalCraftFormat(effectiveFormat) in setOf("jpg", "webp")) {
            "quality 只适用于 JPG/JPEG/WebP 输出，当前输出为 .$effectiveFormat"
        }
    }
    options.tiffCompression?.let {
        require(it in setOf("none", "lzw", "zip")) { "tiffCompression 必须是 none/lzw/zip" }
    }
    options.metadata?.let {
        require(it in setOf("all", "none", "scrub")) { "metadata 必须是 all/none/scrub" }
    }
    options.resample?.let {
        require(it in PHOTOCRAFT_RESAMPLE_MODES) {
            "resample 必须是 ${PHOTOCRAFT_RESAMPLE_MODES.joinToString("/")}"
        }
    }
    val colorspace = options.colorspace?.trim()?.lowercase()?.let { value ->
        when (value) {
            "rgb" -> "rgb"
            "gray", "grayscale" -> "grayscale"
            "cmyk" -> "cmyk"
            "lab" -> "lab"
            else -> error("colorspace 必须是 rgb/grayscale/cmyk/lab，收到 $value")
        }
    }
    val profile = options.profile?.trim()?.takeIf { it.isNotEmpty() }
    require(colorspace == null || profile == null) {
        "colorspace 与 profile 只能二选一"
    }
    profile?.let {
        if (it.startsWith("/")) {
            validateWorkspacePath(it, "profile")
        } else {
            require(Regex("^[A-Za-z0-9._-]+$").matches(it)) {
                "profile 必须是内置配置 id 或 /workspace 下的 .icc 路径: $it"
            }
        }
    }

    val outputFlags = buildPhotoCraftOutputArgs(options, format)
    val needsEngineCommands = options.width != null || colorspace != null || profile != null
    if (!needsEngineCommands) {
        return PhotoCraftConvertPlan.Convert(
            buildList {
                add("convert")
                add(open)
                add(save)
                addAll(outputFlags)
                if (open == save) add("--in-place")
            },
        )
    }

    val commands = buildList {
        if (options.width != null && options.height != null) {
            add(
                CraftCommandSpec(
                    id = "image.imageSize",
                    params = buildJsonObject {
                        put("width", options.width)
                        put("height", options.height)
                        options.resample?.let { put("resample", it) }
                    },
                ),
            )
        }
        when {
            colorspace != null -> add(
                CraftCommandSpec(
                    id = "image.mode.$colorspace",
                    params = JsonObject(emptyMap()),
                ),
            )

            profile != null -> add(
                CraftCommandSpec(
                    id = "edit.convertToProfile",
                    params = buildJsonObject { put("profile", profile) },
                ),
            )
        }
    }
    return PhotoCraftConvertPlan.Run(commands = commands, extraOutputArgs = outputFlags)
}

private val PHOTOCRAFT_RESAMPLE_MODES = setOf(
    "automatic", "preserveDetails", "bicubicSmoother", "bicubicSharper",
    "bicubicAutomatic", "bicubic", "nearest", "bilinear", "lanczos", "none",
)

private fun buildPhotoCraftOutputArgs(
    options: PhotoCraftConvertOptions,
    format: String?,
): List<String> = buildList {
    format?.let {
        add("--format")
        add(it)
    }
    options.quality?.let {
        add("--quality")
        add(it.toString())
    }
    if (options.tiffLayers) add("--tiff-layers")
    options.tiffCompression?.let {
        add("--tiff-compression")
        add(it)
    }
    options.metadata?.let {
        add("--metadata")
        add(it)
    }
}

internal data class PhotoCraftBatchOptions(
    val inputDir: String,
    val outputDir: String,
    val recursive: Boolean = false,
    val inPlace: Boolean = false,
    val stopOnError: Boolean = false,
    val naming: String? = null,
    val errorLog: String? = null,
    val format: String? = null,
    val quality: Int? = null,
)

internal fun buildPhotoCraftBatchArgs(
    app: CraftApp,
    actionsPath: String,
    options: PhotoCraftBatchOptions,
): List<String> {
    require(app.id == CraftApps.PHOTOCRAFT) { "batch 仅适用于 PhotoCraft" }
    validateWorkspacePath(actionsPath, "batch.actions")
    validateWorkspaceDirectory(options.inputDir, "batch.in")
    validateWorkspaceDirectory(options.outputDir, "batch.out")
    options.errorLog?.let { validateWorkspacePath(it, "batch.errorLog") }
    options.quality?.let { require(it in 1..100) { "batch.quality 必须在 1..100" } }
    val format = options.format
        ?.trim()
        ?.removePrefix(".")
        ?.lowercase()
        ?.takeIf { it.isNotEmpty() }
    format?.let {
        require(isCraftFormatSupported(app.formatsWrite, it)) {
            "PhotoCraft batch 不支持输出格式 .$it；可用: ${app.formatsWrite.joinToString(", ")}"
        }
    }
    options.quality?.let {
        if (format != null) {
            require(canonicalCraftFormat(format) in setOf("jpg", "webp")) {
                "batch.quality 只适用于 JPG/JPEG/WebP 输出，当前输出为 .$format"
            }
        }
    }
    return buildList {
        add("batch")
        add("--actions")
        add(actionsPath)
        add("--in")
        add(options.inputDir)
        add("--out")
        add(options.outputDir)
        if (options.recursive) add("--recursive")
        if (options.inPlace) add("--in-place")
        if (options.stopOnError) add("--stop-on-error")
        options.naming?.let {
            add("--naming")
            add(it)
        }
        options.errorLog?.let {
            add("--error-log")
            add(it)
        }
        format?.let {
            add("--format")
            add(it)
        }
        options.quality?.let {
            add("--quality")
            add(it.toString())
        }
    }
}

internal fun buildPhotoCraftBatchActions(commands: List<CraftCommandSpec>): String = buildJsonArray {
    commands.forEach { command ->
        add(buildJsonObject {
            put("command", command.id)
            if (command.params !is JsonNull) put("params", command.params)
        })
    }
}.toString()

internal fun validateWorkspaceDirectory(path: String, field: String = "path"): String {
    require(path.startsWith("/workspace/")) { "$field 必须是 /workspace 下的绝对路径: $path" }
    require(path.length > "/workspace/".length && !path.endsWith('/')) {
        "$field 必须是工作区内的目录路径: $path"
    }
    require('\\' !in path) { "$field 只能使用正斜杠: $path" }
    require(path.none { it.code < 32 || it.code == 127 }) { "$field 不能包含控制字符: $path" }
    require(path.removePrefix("/").split('/').none { it.isEmpty() || it == "." || it == ".." }) {
        "$field 不能包含空段、. 或 ..: $path"
    }
    return path
}

private fun JsonElement.paramObject(): JsonObject = this as? JsonObject ?: JsonObject(emptyMap())

internal fun String.shellQuote(): String = "'" + replace("'", "'\\''") + "'"

internal fun validateWorkspacePath(path: String, field: String = "path"): String {
    require(path.startsWith("/workspace/")) { "$field 必须是 /workspace 下的绝对路径: $path" }
    require(path.length > "/workspace/".length && !path.endsWith('/')) { "$field 必须是工作区内的文件路径: $path" }
    require('\\' !in path) { "$field 只能使用正斜杠: $path" }
    require(path.none { it.code < 32 || it.code == 127 }) { "$field 不能包含控制字符: $path" }
    require(path.removePrefix("/").split('/').none { it.isEmpty() || it == "." || it == ".." }) {
        "$field 不能包含空段、. 或 ..: $path"
    }
    return path
}

internal fun validateCraftPath(app: CraftApp, kind: String, path: String): String {
    require(kind in setOf("open", "save", "export")) { "未知 Craft 路径类型: $kind" }
    validateWorkspacePath(path, kind)
    val formats = if (kind == "open") app.formatsRead else app.formatsWrite
    if (formats.isEmpty()) return path
    val extension = path.substringAfterLast('.', "").lowercase()
    require(extension.isNotEmpty() && isCraftFormatSupported(formats, extension)) {
        val hint = if (app.id == CraftApps.WORDCRAFT && extension == "doc" && kind != "open") {
            "；WordCraft 不支持保存旧版 .doc，请改用 .docx"
        } else ""
        "$kind 扩展名 .$extension 不受 ${app.name} 支持; 可用 formats${if (kind == "open") "Read" else "Write"}: ${
            formats.joinToString(", ")
        }（兼容别名 tiff→tif、jpeg→jpg）$hint"
    }
    return path
}

internal fun validateCraftRequestPaths(
    commands: List<CraftCommandSpec>,
    openPath: String?,
    savePath: String?,
    exportPath: String?,
    exportParams: JsonElement?,
) {
    commands.forEach { validatePathParams(it.params, "commands.${it.id}.params") }
    exportParams?.let { validatePathParams(it, "exportParams") }
}

private val PATH_KEYS = setOf(
    "path", "file", "input", "output", "out", "in", "source", "destination", "src", "dest",
    "inputpath", "outputpath", "imagepath", "fontpath",
)

private fun validatePathParams(value: JsonElement, field: String, pathKey: Boolean = false) {
    when (value) {
        is JsonObject -> value.forEach { (key, child) ->
            val normalized = key.lowercase().replace("_", "").replace("-", "")
            validatePathParams(child, "$field.$key", pathKey || normalized in PATH_KEYS)
        }

        is JsonArray -> value.forEachIndexed { index, child ->
            validatePathParams(child, "$field[$index]", pathKey)
        }

        is JsonPrimitive -> validatePathValue(value, field, pathKey)
        is JsonNull -> Unit
    }
}

private fun validatePathValue(value: JsonElement, field: String, pathKey: Boolean) {
    if (value !is JsonPrimitive || !value.isString) return
    val text = value.contentOrNull ?: return
    if (pathKey || text.startsWith('/')) validateWorkspacePath(text, field)
}
