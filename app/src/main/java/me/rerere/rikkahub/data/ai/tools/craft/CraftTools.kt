package me.rerere.rikkahub.data.ai.tools.craft

import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.craft.CraftAdapter
import me.rerere.rikkahub.data.craft.CraftApp
import me.rerere.rikkahub.data.craft.CraftCapabilityFormats
import me.rerere.rikkahub.data.craft.CraftApps
import me.rerere.rikkahub.data.craft.CraftCatalog
import me.rerere.rikkahub.data.craft.CraftCommandEntry
import me.rerere.rikkahub.data.craft.CraftCommandSpec
import me.rerere.rikkahub.data.craft.CraftRunResult
import me.rerere.rikkahub.data.craft.CraftRunner
import me.rerere.rikkahub.data.craft.CraftStore
import me.rerere.rikkahub.data.craft.PhotoCraftBackendResolver
import me.rerere.rikkahub.data.craft.PhotoCraftBatchOptions
import me.rerere.rikkahub.data.craft.PhotoCraftConvertOptions
import me.rerere.rikkahub.data.craft.PhotoCraftConvertPlan
import me.rerere.rikkahub.data.craft.buildPhotoCraftBatchArgs
import me.rerere.rikkahub.data.craft.buildPhotoCraftArgs
import me.rerere.rikkahub.data.craft.buildPhotoCraftConvertPlan
import me.rerere.rikkahub.data.craft.declaresParam
import me.rerere.rikkahub.data.craft.nearestCraftCommandIds
import me.rerere.rikkahub.data.craft.shellQuote
import me.rerere.rikkahub.data.craft.truncateUtf8
import me.rerere.rikkahub.data.craft.validateCraftPath
import me.rerere.rikkahub.data.craft.validateWorkspacePath
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import android.graphics.BitmapFactory
import androidx.core.net.toUri
import java.io.File
import kotlin.uuid.Uuid

private const val MAX_HELP_RESULTS = 30
private const val MAX_HELP_LIMIT = 80
private const val MAX_PARAM_CHARS = 600
private const val MAX_PHOTO_LAYERS = 500
private const val MAX_PHOTO_JSON_BYTES = 2 * 1024 * 1024
internal const val EMPTY_PAGE_INK_RATIO = 0.0001

internal val readOps: Map<String, Set<String>> = mapOf(
    CraftApps.GRIDCRAFT to setOf("info", "cat", "eval", "render"),
    CraftApps.WORDCRAFT to setOf("info", "text", "render"),
    CraftApps.PDFCRAFT to setOf("info", "text", "render", "inspect", "ocr"),
    CraftApps.DECKCRAFT to setOf("info", "inspect", "render"),
    CraftApps.FILMCRAFT to setOf("probe", "inspect"),
    CraftApps.SOUNDCRAFT to setOf("info", "probe"),
    CraftApps.PHOTOCRAFT to setOf("info", "layer.list", "render", "preview"),
)

internal val craftDecisionTable: List<String> = listOf(
    "用户要 Word/docx/rtf/odt/md/tex → wordcraft",
    "用户要 Excel/xlsx/csv/tsv → gridcraft",
    "用户要 PPT/pptx/演示文稿 → deckcraft",
    "用户要 PDF 合并/拆分/批注/渲染 → pdfcraft",
    "用户要 图片/PSD/PNG/JPG/TIFF → photocraft",
    "用户要 视频/剪辑/字幕/导出 → filmcraft",
    "用户要 音频/混音/bounce → soundcraft",
    "不确定时先调 craft_help（不传 app）看全部能力。",
)

class CraftTools(
    private val store: CraftStore,
    private val runner: CraftRunner,
    private val catalog: CraftCatalog,
    private val workspaceRepository: WorkspaceRepository,
    private val preferredWorkspaceId: String?,
    private val enabledAppIds: List<String>,
) {
    private val enabledApps: List<CraftApp> = enabledAppIds.mapNotNull { id ->
        store.manifest.value.apps.firstOrNull { it.id == id && !it.experimental }
    }
    private val apps: List<CraftApp> = enabledAppIds.mapNotNull { store.installedApp(it) }
    private val photoCraftResolver = PhotoCraftBackendResolver(store, workspaceRepository)

    /** 配置为 Rootfs 内自定义 PhotoCraft 后端时优先使用它；其余情况用 Craft 安装目录。 */
    private suspend fun cliOverride(workspaceId: String, app: CraftApp): String? {
        if (app.id != CraftApps.PHOTOCRAFT) return null
        return runCatching { photoCraftResolver.resolve(workspaceId).selectedCustomCliPath }.getOrNull()
    }

    private suspend fun resolveWorkspace(): String {
        val preferred = preferredWorkspaceId
            ?.takeIf { it.isNotBlank() }
            ?.let { workspaceRepository.getById(it) }
        if (preferred != null &&
            preferred.shellStatus == me.rerere.workspace.WorkspaceShellStatus.READY.name &&
            preferred.capabilities().rootfs
        ) {
            return preferred.id
        }
        return workspaceRepository.listFlow().first()
            .firstOrNull {
                it.shellStatus == me.rerere.workspace.WorkspaceShellStatus.READY.name &&
                    it.capabilities().rootfs
            }
            ?.id
            ?: error("Craft 需要先安装并启动一个本地工作区 Rootfs。请到 工作区 → 基本信息 安装 Rootfs 后重试。")
    }

    fun build(): List<Tool> {
        if (enabledApps.isEmpty()) return emptyList()
        return buildList {
            add(helpTool())
            if (apps.isNotEmpty()) {
                add(runTool())
                add(readTool())
            }
        }
    }

    private fun helpTool(): Tool = Tool(
        name = "craft_help",
        description = """
            查询本地 Craft 创作工具的命令表。
            覆盖 Word/Excel/PPT/PDF/图片/视频/音频七类文档。不知道用哪个 app 时先不传 app 调用本工具。
            先用它确认命令 id 与参数, 再用 craft_run 执行。永远不要猜命令 id。
        """.trimIndent().replace("\n", " "),
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    putAppProperty()
                    put("query", buildJsonObject {
                        put("type", "string")
                        put("description", "单个关键词或空格分隔多词模糊检索（支持同义词匹配 id/label/params）; 不传 app 时跨应用搜索。省略时返回前 $MAX_HELP_RESULTS 条。")
                    })
                    put("queries", buildJsonObject {
                        put("type", "array")
                        put("items", buildJsonObject { put("type", "string") })
                        put("description", "批量关键词数组，一次查询多个主题（如 [\"column width\", \"fill color\", \"border\", \"merge\"]），大幅减少调用轮次。")
                    })
                    put("command", buildJsonObject {
                        put("type", "string")
                        put("description", "指定单个命令 id, 返回完整参数说明。")
                    })
                    put("limit", buildJsonObject {
                        put("type", "integer")
                        put("description", "最多返回条数，默认 $MAX_HELP_RESULTS，最大 $MAX_HELP_LIMIT。")
                    })
                },
                required = emptyList(),
            )
        },
        systemPrompt = { _, _ -> buildCatalogPrompt() },
        execute = tool@ { input ->
            val args = input.jsonObject
            val appId = args["app"]?.jsonPrimitive?.contentOrNull?.trim()
            val query = args["query"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val queries = args["queries"]?.let { el ->
                (el as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }?.filter { it.isNotEmpty() }
            }.orEmpty()
            val command = args["command"]?.jsonPrimitive?.contentOrNull?.trim()
            val limit = (args["limit"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: MAX_HELP_RESULTS)
                .coerceIn(1, MAX_HELP_LIMIT)
            if (appId.isNullOrEmpty()) {
                if (query.isEmpty() && queries.isEmpty() && command.isNullOrEmpty()) {
                    return@tool listOf(UIMessagePart.Text(capabilityCatalog().toString()))
                }
                val workspaceId = resolveWorkspace()
                val allMatches = apps.flatMap { app ->
                    val entries = commandsOrThrow(workspaceId, app)
                    val matched = when {
                        !command.isNullOrEmpty() -> entries.filter { it.id == command }
                        queries.isNotEmpty() -> queries.flatMap { q -> searchCraftCommands(entries, q, 8) }.distinctBy { it.id }
                        else -> searchCraftCommands(entries, query, limit)
                    }
                    matched.map { entry -> app to entry }
                }
                val matches = allMatches.take(MAX_HELP_RESULTS)
                val examples = if (matches.isEmpty()) {
                    apps.flatMap { app -> commandsOrThrow(workspaceId, app).map { app to it } }.take(8)
                } else {
                    emptyList()
                }
                return@tool listOf(UIMessagePart.Text(buildJsonObject {
                    put("status", if (matches.isEmpty()) "not_found" else "ok")
                    put("query", if (!command.isNullOrEmpty()) command else query)
                    if (matches.isEmpty()) {
                        putJsonArray("examples") {
                            examples.forEach { (app, entry) -> add("${app.id}: ${entry.id}  ${entry.label}") }
                        }
                    }
                    putJsonArray("commands") {
                        matches.forEach { (app, entry) ->
                            add(commandJson(app, entry, fullParams = !command.isNullOrEmpty() || matches.size <= 3))
                        }
                    }
                }.toString()))
            }
            val app = apps.firstOrNull { it.id == appId }
            if (app == null) {
                val manifestApp = store.manifest.value.apps.firstOrNull { it.id == appId }
                    ?: error("未知的 Craft app: $appId, 可选: ${store.manifest.value.apps.joinToString { it.id }}")
                val workspace = runCatching { resolveWorkspace() }.getOrNull()
                val backend = if (appId == CraftApps.PHOTOCRAFT) {
                    runCatching { photoCraftResolver.resolve(workspace) }.getOrNull()
                } else {
                    null
                }
                return@tool listOf(UIMessagePart.Text(buildJsonObject {
                    put("status", "not_installed")
                    put("app", appId)
                    put("name", manifestApp.name)
                    put("version", manifestApp.version)
                    put(
                        "reason",
                        backend?.reason
                            ?: "$manifestApp.name 未安装或未在当前角色启用；请到角色的 Craft 工具页安装并勾选。",
                    )
                    put("enabled", false)
                    backend?.let {
                        put("backendSource", it.selectedSource.name.lowercase())
                        put("backendDirectory", it.configuredDirectory)
                        put("backendIssue", it.issue.name.lowercase())
                    }
                }.toString()))
            }
            val entries = commandsOrThrow(resolveWorkspace(), app)
            val selected = when {
                !command.isNullOrEmpty() -> entries.filter { it.id == command }
                queries.isNotEmpty() -> {
                    val perQuery = (limit / queries.size).coerceAtLeast(4)
                    queries.flatMap { q -> searchCraftCommands(entries, q, perQuery) }
                        .distinctBy { it.id }
                        .take(limit)
                }
                query.isEmpty() -> entries.take(limit)
                else -> searchCraftCommands(entries, query, limit)
            }
            val payload = if (selected.isEmpty()) {
                buildJsonObject {
                    put("status", "not_found")
                    put("app", app.id)
                    put("hint", "命令表共 ${entries.size} 条，可尝试更短的英文词根或用 queries 批量查询")
                    putJsonArray("examples") {
                        entries.take(10).forEach { add("${it.id}  ${it.label}") }
                    }
                }
            } else {
                buildJsonObject {
                    put("status", "ok")
                    put("app", app.id)
                    put("totalCommands", entries.size)
                    put("returned", selected.size)
                    craftAppTips(app.id)?.let { put("tips", it) }
                    putJsonArray("commands") {
                        selected.forEach { entry ->
                            add(commandJson(app, entry, fullParams = !command.isNullOrEmpty() || selected.size <= 3))
                        }
                    }
                }
            }
            listOf(UIMessagePart.Text(payload.toString()))
        },
    )

    private fun runTool(): Tool = Tool(
        name = "craft_run",
        description = """
            在本地 Rootfs 里执行 Craft 命令, 真实读写 docx/xlsx/pptx/pdf/图片/视频/音频。
            命令来自 craft_help; 输入输出路径必须是 /workspace 下的绝对路径。成功写出文件后应再用 craft_read 回读校验。
            注意: WordCraft 不能保存旧版 .doc（请保存为 .docx 等 formatsWrite 格式）；
            PDFCraft 生成含中文文本的 PDF 时必须显式指定 /usr/share/fonts/android 下的中文字体；
            DeckCraft 的 file.new 默认包含第 1 页空白幻灯片，请先写入或删除再新增页面。
        """.trimIndent().replace("\n", " "),
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    putAppProperty()
                    put("commands", buildJsonObject {
                        put("type", "array")
                        put("description", "按顺序执行的命令, craft_help 返回的 id 与参数。")
                        put("items", buildJsonObject {
                            put("type", "object")
                            putJsonObject("properties") {
                                putJsonObject("id") { put("type", "string") }
                                putJsonObject("params") {
                                    put("type", "object")
                                    put("description", "命令参数对象, 没有参数时省略。")
                                }
                            }
                            put("required", buildJsonArray { add("id") })
                        })
                    })
                    put("open", buildJsonObject {
                        put("type", "string")
                        put("description", "可选, 输入文件绝对路径, 必须在 /workspace 下且扩展名受 app 支持。")
                    })
                    put("save", buildJsonObject {
                        put("type", "string")
                        put("description", "可选, 保存结果绝对路径, 必须在 /workspace 下且扩展名受 app 支持。")
                    })
                    put("export", buildJsonObject {
                        put("type", "string")
                        put("description", "可选, 导出媒体/PDF/GIF 的绝对路径, 必须在 /workspace 下且扩展名受 app 支持。")
                    })
                    put("exportParams", buildJsonObject {
                        put("type", "object")
                        put("description", "可选, 导出参数, 只用于支持导出的 app。")
                    })
                    put("print", buildJsonObject {
                        put("type", "string")
                        put("description", "可选, 执行后打印的单元格区域或键, 例如 used 或 A1:D10。")
                    })
                    put("timeoutSeconds", buildJsonObject {
                        put("type", "integer")
                        put("description", "超时秒数, 默认取 app 的建议值, 最大 900。")
                    })
                },
                required = listOf("app", "commands"),
            )
        },
        execute = run@ { input ->
            val args = input.jsonObject
            val app = argApp(args)
            val specs = parseCommands(args["commands"])
            if (specs.isEmpty()) error("commands 不能为空")
            val open = pathArg(args, "open")?.let { validateCraftPath(app, "open", it) }
            val save = pathArg(args, "save")?.let { validateCraftPath(app, "save", it) }
            val export = pathArg(args, "export")?.let { validateCraftPath(app, "export", it) }
            val print = args["print"]?.jsonPrimitive?.contentOrNull
            val exportParams = args["exportParams"]?.takeUnless { it is JsonNull }
            val timeout = args["timeoutSeconds"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
                ?: app.timeoutSeconds
            val workspaceId = resolveWorkspace()
            if (app.id == CraftApps.PHOTOCRAFT) {
                val special = specs.singleOrNull()?.takeIf { it.id == "convert" || it.id == "batch" }
                if (special != null) {
                    return@run photoCraftRunOperation(
                        workspaceId = workspaceId,
                        app = app,
                        operation = special.id,
                        params = special.params as? JsonObject ?: JsonObject(emptyMap()),
                        open = open,
                        save = save,
                        timeout = timeout,
                        cliPathOverride = cliOverride(workspaceId, app),
                    )
                }
            }
            val known = validate(workspaceId, app, specs)
            validateCraftCommandExtensions(app, specs)
            val pdfDocCommands = if (app.adapter == CraftAdapter.Pdf) {
                known.filter { it.declaresParam("doc") }.mapTo(HashSet()) { it.id }
            } else {
                emptySet()
            }
            listOfNotNull(save, export).distinct().forEach { path ->
                workspaceRepository.ensureParentDir(workspaceId, path)
            }
            val result = runner.runScript(
                workspaceId = workspaceId,
                app = app,
                commands = specs,
                openPath = open,
                savePath = save,
                exportPath = export,
                exportParams = exportParams,
                printRange = print,
                timeoutSeconds = timeout,
                pdfDocCommands = pdfDocCommands,
                cliPathOverride = cliOverride(workspaceId, app),
            )
            val outputPaths = listOfNotNull(save, export).distinct()
            if (result.exitCode == 0) {
                outputPaths.forEach { path ->
                    check(workspaceRepository.resolveAbsoluteFile(workspaceId, path)?.isFile == true) {
                        "${app.name} 执行成功但未生成文件: $path"
                    }
                }
            }
            formatResult(workspaceId, app, result, outputPaths)
        },
    )

    private fun readTool(): Tool = Tool(
        name = "craft_read",
        description = """
            只读查看 Craft 能处理的文件: info 看结构, text 抽正文, cat 读表格, probe 看媒体参数,
            inspect 看工程树, render 把 PDF/PPT/文档页面渲成图片, eval 计算公式。不修改任何文件。
        """.trimIndent().replace("\n", " "),
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    putAppProperty()
                    put("op", buildJsonObject {
                        put("type", "string")
                        put(
                            "description",
            "info | text | inspect | cat | probe | render | eval | layer.list；每个 app 支持的不同：" +
                                "gridcraft=info/cat/eval/render, wordcraft=info/text/render, " +
                                "pdfcraft=info/text/render/inspect/ocr, deckcraft=info/inspect/render, filmcraft=probe/inspect, " +
                "soundcraft=info/probe, photocraft=info/layer.list/render/preview。",
                        )
                    })
                    put("path", buildJsonObject {
                        put("type", "string")
                        put("description", "要读取的文件绝对路径, 必须在 /workspace 下。")
                    })
                    put("page", buildJsonObject {
                        put("type", "integer")
                        put("description", "render 时的页码, 从 1 开始。")
                    })
                    put("range", buildJsonObject {
                        put("type", "string")
                        put("description", "cat 时的区域, 如 A1:D20。")
                    })
                    put("formula", buildJsonObject {
                        put("type", "string")
                        put("description", "eval 时直接计算的公式, 如 =SUM(1,2,3)。")
                    })
                },
                required = listOf("app", "op"),
            )
        },
        execute = read@ { input ->
            val args = input.jsonObject
            val app = argApp(args)
            val op = args["op"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val supported = readOps[app.id].orEmpty()
            if (op !in supported) {
                return@read listOf(UIMessagePart.Text(buildJsonObject {
                    put("status", "unsupported_operation")
                    put("app", app.id)
                    put("op", op)
                    putJsonArray("supported") { supported.forEach { add(it) } }
                }.toString()))
            }
            val path = pathArg(args, "path")
            val page = args["page"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 1
            require(page >= 1) { "page 必须从 1 开始" }
            val workspaceId = resolveWorkspace()
            if (app.id == CraftApps.PHOTOCRAFT && op in setOf("layer.list", "render", "preview")) {
                val source = path ?: error("$op 需要 path")
                val validated = validateCraftPath(app, "open", source)
                return@read if (op == "layer.list") {
                    photoLayers(workspaceId, app, validated, cliOverride(workspaceId, app))
                } else {
                    val rendered = renderPhotoPreview(workspaceId, app, validated, cliOverride(workspaceId, app))
                    listOf(
                        UIMessagePart.Image(rendered.file.toUri().toString()),
                        UIMessagePart.Text(buildJsonObject {
                            put("status", "ok")
                            put("op", op)
                            put("path", rendered.workspacePath)
                            put("source", source)
                            put("fileMtime", rendered.file.lastModified())
                        }.toString()),
                    )
                }
            }
            val result = when (op) {
                "eval" -> {
                    val formula = args["formula"]?.jsonPrimitive?.contentOrNull
                        ?: error("eval 需要 formula")
                    val argsList = buildList {
                        add("eval"); add(formula)
                        path?.let { add("--in"); add(validateCraftPath(app, "open", it)) }
                    }
                    runner.runRead(workspaceId, app, argsList, app.timeoutSeconds)
                }

                "render" -> {
                    val source = path ?: error("render 需要 path")
                    render(workspaceId, app, validateCraftPath(app, "open", source), page)
                }

                else -> {
                    val source = path ?: error("$op 需要 path")
                    readFile(
                        workspaceId,
                        app,
                        op,
                        validateCraftPath(app, "open", source),
                        args,
                        cliOverride(workspaceId, app),
                    )
                }
            }
            if (result is RenderOutput) {
                val ink = measureRenderInk(result.file)
                listOf(
                    UIMessagePart.Image(result.file.toUri().toString()),
                    UIMessagePart.Text(buildJsonObject {
                        put("status", "ok")
                        put("path", result.workspacePath)
                        put("fileMtime", result.file.lastModified())
                        if (ink != null && ink.blank) {
                            put("warning", "EMPTY_RENDER")
                            put("inkRatio", ink.ratio)
                            put("hint", if (app.id == CraftApps.DECKCRAFT) {
                                "渲染结果墨迹占比低于 0.01%。DeckCraft 的 file.new 默认自带 1 页空白首页；请先写入或删除第 1 页后再 slide.new，并用 craft_read(op='inspect') 核对页序。"
                            } else {
                                "渲染结果墨迹占比低于 0.01%，可能为空页、打印区域为空或字体缺失（如 GridCraft 含中文时请同时用 craft_read(op='cat') 校验内容；PDFCraft 生成中文请指定 /usr/share/fonts/android 字体）。"
                            })
                        }
                    }.toString()),
                )
            } else {
                formatResult(workspaceId, app, result as CraftRunResult, listOfNotNull(path))
            }
        },
    )

    private suspend fun readFile(
        workspaceId: String,
        app: CraftApp,
        op: String,
        source: String,
        args: JsonObject,
        cliPathOverride: String? = null,
    ): CraftRunResult {
        val supported = readOps[app.id].orEmpty()
        require(op in supported) {
            "${app.name} 不支持 $op; 可用: ${supported.joinToString(", ")}"
        }
        if (app.id == CraftApps.FILMCRAFT && op == "inspect") {
            return runner.runRead(
                workspaceId, app, listOf("--project", source, "inspect"), app.timeoutSeconds, cliPathOverride,
            )
        }
        val extra = when (op) {
            "cat" -> args["range"]?.jsonPrimitive?.contentOrNull?.let { listOf("--range", it) }.orEmpty()
            "text" -> args["page"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
                ?.takeIf { it > 0 }?.let { listOf("--page", it.toString()) }.orEmpty()
            else -> emptyList()
        }
        return runner.runRead(workspaceId, app, listOf(op, source) + extra, app.timeoutSeconds, cliPathOverride)
    }

    private suspend fun render(workspaceId: String, app: CraftApp, source: String, page: Int): RenderOutput {
        val relative = ".craft/render/${Uuid.random()}.png"
        val target = "/workspace/$relative"
        workspaceRepository.ensureParentDir(workspaceId, target)
        val result = when (app.id) {
            CraftApps.PDFCRAFT -> runner.runRead(
                workspaceId, app,
                listOf("render", source, "--page", page.toString(), "--dpi", "150", "--out", target),
                app.timeoutSeconds,
            )

            CraftApps.DECKCRAFT -> runner.runRead(
                workspaceId, app,
                listOf("render", source, "--slide", (page - 1).toString(), target),
                app.timeoutSeconds,
            )

            CraftApps.WORDCRAFT -> runner.runRead(
                workspaceId, app,
                listOf("render", source, target, "--page", page.toString()),
                app.timeoutSeconds,
            )

            CraftApps.GRIDCRAFT -> {
                val pdfApp = store.manifest.value.apps.firstOrNull { it.id == CraftApps.PDFCRAFT }
                    ?.takeIf { store.state.value.isInstalled(CraftApps.PDFCRAFT) }
                    ?: error("GridCraft 渲染预览需要已安装 PdfCraft，请先在工具列表中安装 PdfCraft")
                val tempPdf = "/workspace/.craft/render/${Uuid.random()}.pdf"
                val exportSpecs = listOf(
                    CraftCommandSpec("file.open", buildJsonObject { put("path", source) }),
                    CraftCommandSpec("file.saveAs", buildJsonObject { put("path", tempPdf) }),
                )
                val exportResult = runner.runScript(workspaceId, app, exportSpecs, openPath = null, savePath = null, exportPath = null, exportParams = null, printRange = null, timeoutSeconds = app.timeoutSeconds)
                check(exportResult.exitCode == 0) {
                    "GridCraft 导出临时 PDF 失败: ${exportResult.stderr.ifBlank { exportResult.stdout }.take(400)}"
                }
                runner.runRead(
                    workspaceId, pdfApp,
                    listOf("render", tempPdf, "--page", page.toString(), "--dpi", "150", "--out", target),
                    pdfApp.timeoutSeconds,
                )
            }

            else -> error("${app.name} 不支持 render")
        }
        check(result.exitCode == 0) {
            "渲染失败: ${result.stderr.ifBlank { result.stdout }.take(400)}"
        }
        val file = workspaceRepository.resolveAbsoluteFile(workspaceId, target)
            ?: error("渲染输出不在本机工作区")
        return RenderOutput(file, target)
    }

    /**
     * PhotoCraft 没有独立的 `layer.list` CLI 子命令：`info` 输出的 JSON 就带完整图层树。
     * 这里把图层树压平成方便模型阅读的列表，保留组层级路径。
     */
    private suspend fun photoLayers(
        workspaceId: String,
        app: CraftApp,
        source: String,
        cliPathOverride: String?,
    ): List<UIMessagePart> {
        val result = runner.runRead(
            workspaceId,
            app,
            listOf("info", source, "--compact"),
            app.timeoutSeconds,
            cliPathOverride,
            maxStdoutBytes = MAX_PHOTO_JSON_BYTES,
        )
        check(result.exitCode == 0) {
            "读取 PhotoCraft 图层失败: ${result.stderr.ifBlank { result.stdout }.take(400)}"
        }
        check(!result.truncated) {
            "PhotoCraft info JSON 超过 $MAX_PHOTO_JSON_BYTES 字节，无法完整解析图层树。"
        }
        val info = runCatching {
            Json.parseToJsonElement(result.stdout.trim()) as? JsonObject
        }.getOrNull()
        if (info == null) {
            return listOf(UIMessagePart.Text(buildJsonObject {
                put("status", "invalid_info_json")
                put("path", source)
                put("stdout", result.stdout.take(600))
                put("stderr", result.stderr.take(300))
            }.toString()))
        }
        val flat = mutableListOf<JsonObject>()
        var truncated = false
        fun visit(array: JsonArray?, prefix: String) {
            array?.forEach { element ->
                val layer = element as? JsonObject ?: return@forEach
                if (flat.size >= MAX_PHOTO_LAYERS) {
                    truncated = true
                    return
                }
                val name = layer.string("name").orEmpty()
                val path = if (prefix.isEmpty()) name else "$prefix/$name"
                flat += buildJsonObject {
                    put("path", path)
                    put("name", name)
                    put("id", layer["id"]?.jsonPrimitive?.contentOrNull.orEmpty())
                    put("kind", layer.string("kind").orEmpty())
                    put("visible", layer["visible"]?.jsonPrimitive?.booleanOrNull ?: true)
                    put("blend", layer.string("blend").orEmpty())
                    put("opacity", layer["opacity"]?.jsonPrimitive?.contentOrNull.orEmpty())
                    put("clipped", layer["clipped"]?.jsonPrimitive?.booleanOrNull ?: false)
                    put("hasMask", layer["hasMask"]?.jsonPrimitive?.booleanOrNull ?: false)
                    (layer["bounds"] as? JsonArray)?.let { bounds ->
                        putJsonArray("bounds") { bounds.forEach { add(it.jsonPrimitive.contentOrNull ?: "0") } }
                    }
                }
                visit(layer["children"] as? JsonArray, path)
            }
        }
        visit(info["layers"] as? JsonArray, "")
        val payload = buildJsonObject {
            put("status", "ok")
            put("path", source)
            put("width", info["width"]?.jsonPrimitive?.intOrNull ?: 0)
            put("height", info["height"]?.jsonPrimitive?.intOrNull ?: 0)
            put("depth", info["depth"]?.jsonPrimitive?.intOrNull ?: 0)
            put("mode", info.string("mode").orEmpty())
            put("resolution", info["resolution"]?.jsonPrimitive?.contentOrNull.orEmpty())
            put("layerCount", flat.size)
            put("truncated", truncated)
            putJsonArray("layers") { flat.forEach { add(it) } }
        }
        return listOf(UIMessagePart.Text(payload.toString()))
    }

    private suspend fun renderPhotoPreview(
        workspaceId: String,
        app: CraftApp,
        source: String,
        cliPathOverride: String?,
    ): RenderOutput {
        val relative = ".craft/render/${Uuid.random()}.png"
        val target = "/workspace/$relative"
        workspaceRepository.ensureParentDir(workspaceId, target)
        val result = runner.runRead(
            workspaceId,
            app,
            listOf("convert", source, target, "--format", "png"),
            app.timeoutSeconds,
            cliPathOverride,
        )
        check(result.exitCode == 0) {
            "PhotoCraft 预览渲染失败: ${result.stderr.ifBlank { result.stdout }.take(400)}"
        }
        val file = workspaceRepository.resolveAbsoluteFile(workspaceId, target)
            ?: error("渲染输出不在本机工作区")
        return RenderOutput(file, target)
    }

    /**
     * PhotoCraft 的 convert/batch 是 CLI 子命令而非引擎命令，单列一套参数映射，
     * 避免把它们混进 `commands` 引擎表后被误当成不存在的命令 id。
     */
    private suspend fun photoCraftRunOperation(
        workspaceId: String,
        app: CraftApp,
        operation: String,
        params: JsonObject,
        open: String?,
        save: String?,
        timeout: Int,
        cliPathOverride: String?,
    ): List<UIMessagePart> {
        val outputs: List<String>
        val result: CraftRunResult
        when (operation) {
            "convert" -> {
                val input = open ?: error("PhotoCraft convert 需要 open 输入路径")
                val output = save ?: error("PhotoCraft convert 需要 save 输出路径")
                val options = PhotoCraftConvertOptions(
                    format = params.string("format"),
                    quality = params.int("quality"),
                    width = params.int("width"),
                    height = params.int("height"),
                    colorspace = params.string("colorspace"),
                    profile = params.string("profile"),
                    tiffLayers = params.boolean("tiffLayers") ?: false,
                    tiffCompression = params.string("tiffCompression"),
                    metadata = params.string("metadata"),
                    resample = params.string("resample"),
                )
                when (val plan = buildPhotoCraftConvertPlan(app, input, output, options)) {
                    is PhotoCraftConvertPlan.Convert -> {
                        result = runner.runRead(workspaceId, app, plan.args, timeout, cliPathOverride)
                    }

                    is PhotoCraftConvertPlan.Run -> {
                        validateCraftCommands(app, commandsOrThrow(workspaceId, app), plan.commands)
                        val argv = buildPhotoCraftArgs(app, plan.commands, input, output, plan.extraOutputArgs)
                        result = runner.runRead(workspaceId, app, argv, timeout, cliPathOverride)
                    }
                }
                outputs = listOf(output)
            }

            "batch" -> {
                val actions = params.string("actions") ?: error("PhotoCraft batch 需要 params.actions")
                val inputDir = params.string("in") ?: error("PhotoCraft batch 需要 params.in")
                val outputDir = params.string("out") ?: error("PhotoCraft batch 需要 params.out")
                val options = PhotoCraftBatchOptions(
                    inputDir = inputDir,
                    outputDir = outputDir,
                    recursive = params.boolean("recursive") ?: false,
                    inPlace = params.boolean("inPlace") ?: false,
                    stopOnError = params.boolean("stopOnError") ?: false,
                    naming = params.string("naming"),
                    errorLog = params.string("errorLog"),
                    format = params.string("format"),
                    quality = params.int("quality"),
                )
                val argv = buildPhotoCraftBatchArgs(app, actions, options)
                result = runner.runRead(workspaceId, app, argv, timeout, cliPathOverride)
                outputs = if (result.exitCode == 0) {
                    listPhotoCraftOutputs(workspaceId, outputDir)
                } else {
                    emptyList()
                }
            }

            else -> error("不支持的 PhotoCraft 操作: $operation")
        }
        if (result.exitCode == 0) {
            outputs.forEach { path ->
                check(workspaceRepository.resolveAbsoluteFile(workspaceId, path)?.isFile == true) {
                    "PhotoCraft $operation 执行成功但未生成文件: $path"
                }
            }
        }
        return formatResult(workspaceId, app, result, outputs)
    }

    private suspend fun listPhotoCraftOutputs(workspaceId: String, directory: String): List<String> {
        val listing = runCatching {
            workspaceRepository.executeCommand(
                id = workspaceId,
                command = "ls -1 ${directory.trimEnd('/').shellQuote()} 2>/dev/null | head -n 200",
                timeoutMillis = 15_000,
            )
        }.getOrNull() ?: return emptyList()
        if (listing.exitCode != 0) return emptyList()
        val prefix = directory.trimEnd('/')
        return listing.stdout.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && '/' !in it }
            .map { "$prefix/$it" }
            .toList()
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()

    private fun JsonObject.boolean(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.booleanOrNull

    private suspend fun commandsOrThrow(workspaceId: String, app: CraftApp): List<CraftCommandEntry> {
        val entries = catalog.commands(workspaceId, app, cliOverride(workspaceId, app))
            .let { if (app.id == CraftApps.PHOTOCRAFT) it + photoCraftCliEntries() else it }
        check(entries.isNotEmpty()) {
            "无法读取 ${app.name} 的命令表; 请先确认工作区 Rootfs 可用, 或调用 craft_help 查看 ${app.id}"
        }
        return entries
    }

    /**
     * PhotoCraft 的 `info/convert/batch` 是 CLI 子命令，不在 `commands` 引擎命令表里。
     * 这里补成 craft_help 可检索的条目，id 与 craft_run 的伪操作保持一致。
     */
    private fun photoCraftCliEntries(): List<CraftCommandEntry> = listOf(
        CraftCommandEntry(
            id = "info",
            label = "读取图片/PSD 元信息与图层树（CLI 子命令；craft_read(op='info') 更直接）",
            params = """{"file":"/workspace/in.psd"}""",
        ),
        CraftCommandEntry(
            id = "layer.list",
            label = "列出 PSD 图层（craft_read(op='layer.list') 从 info JSON 解析；CLI 没有独立子命令）",
            params = """{"file":"/workspace/in.psd"}""",
        ),
        CraftCommandEntry(
            id = "convert",
            label = "格式转换/缩放/质量/色彩空间（伪操作：craft_run commands=[{id:'convert',params:{...}}]，需 open+save）",
            params = """{"format":"png|jpg|tif|webp|psd|pcraft","quality":1-100,"width":1,"height":1,"colorspace":"rgb|grayscale|cmyk|lab","profile":"内置id或/workspace/*.icc","tiffLayers":false,"tiffCompression":"none|lzw|zip","metadata":"all|none|scrub","resample":"bicubic"}""",
        ),
        CraftCommandEntry(
            id = "batch",
            label = "批量转换目录（伪操作：craft_run commands=[{id:'batch',params:{actions,in,out,...}}]）",
            params = """{"actions":"/workspace/actions.json","in":"/workspace/raw","out":"/workspace/graded","recursive":false,"format":"png","quality":90}""",
        ),
        CraftCommandEntry(
            id = "run",
            label = "打开图片执行引擎命令并保存（craft_run 默认走这里；命令 id 从本表查询）",
            params = """{"open":"/workspace/in.psd","commands":[{"id":"filter.sharpen.smartSharpen","params":{"amount":80}}],"save":"/workspace/out.png"}""",
        ),
    )

    private suspend fun validate(
        workspaceId: String,
        app: CraftApp,
        specs: List<CraftCommandSpec>,
    ): List<CraftCommandEntry> {
        val known = commandsOrThrow(workspaceId, app)
        validateCraftCommands(app, known, specs)
        return known
    }

    private suspend fun formatResult(
        workspaceId: String,
        app: CraftApp,
        result: CraftRunResult,
        outputs: List<String>,
    ): List<UIMessagePart> {
        val allOutputs = (outputs + result.outputs).distinct()
        val body = buildJsonObject {
            put("app", app.id)
            put("exitCode", result.exitCode)
            put("durationMs", result.durationMillis)
            put("stdout", result.stdout)
            put("stderr", result.stderr)
            putJsonArray("outputs") { allOutputs.forEach { add(it) } }
            putJsonArray("files") {
                allOutputs.forEach { path ->
                    val file = workspaceRepository.resolveAbsoluteFile(workspaceId, path)
                    add(buildJsonObject {
                        put("path", path)
                        put("size", file?.takeIf { it.isFile }?.length() ?: 0L)
                        put("exists", file?.isFile == true)
                        file?.takeIf { it.isFile }?.let { put("fileMtime", it.lastModified()) }
                    })
                }
            }
            put("truncated", result.truncated)
            result.outputPath?.let { put("outputPath", it) }
            craftFailureHint(app, result)?.let { put("hint", it) }
        }
        return listOf(UIMessagePart.Text(body.toString()))
    }

    private fun buildCatalogPrompt(): String = buildCraftCatalogPrompt(apps)

    private fun capabilityCatalog() = buildJsonObject {
        put("status", "ok")
        putJsonArray("apps") {
            enabledApps.forEach { app ->
                add(buildJsonObject {
                    put("id", app.id)
                    put("name", app.name)
                    put("version", app.version)
                    put("summary", app.summary)
                    put("installed", apps.any { it.id == app.id })
                    put("experimental", app.experimental)
                    put("supportsStdin", app.supportsStdin)
                    put("openCommand", app.openCommand.let { value -> if (value == null) JsonNull else kotlinx.serialization.json.JsonPrimitive(value) })
                    put("saveCommand", app.saveCommand.let { value -> if (value == null) JsonNull else kotlinx.serialization.json.JsonPrimitive(value) })
                    put("exportCommand", app.exportCommand.let { value -> if (value == null) JsonNull else kotlinx.serialization.json.JsonPrimitive(value) })
                    putJsonArray("capabilities") { app.capabilities.forEach { add(it) } }
                    putJsonArray("formatsRead") {
                        app.formatsRead.ifEmpty { app.capabilities.flatMap { CraftCapabilityFormats[it].orEmpty() } }
                            .distinct().forEach { add(it) }
                    }
                    putJsonArray("formatsWrite") {
                        app.formatsWrite.ifEmpty { app.capabilities.flatMap { CraftCapabilityFormats[it].orEmpty() } }
                            .distinct().forEach { add(it) }
                    }
                    putJsonArray("commonCommands") { app.commonCommands.forEach { add(it) } }
                })
            }
        }
    }

    private fun JsonObjectBuilder.putAppProperty() {
        put("app", buildJsonObject {
            put("type", "string")
            put("description", "要使用的 Craft app。")
            put("enum", buildJsonArray { enabledApps.forEach { add(it.id) } })
        })
    }

    private fun commandJson(app: CraftApp, entry: CraftCommandEntry, fullParams: Boolean): JsonObject = buildJsonObject {
        put("app", app.id)
        put("id", entry.id)
        put("label", entry.label)
        val paramsText = if (fullParams || entry.params.length <= MAX_PARAM_CHARS) {
            entry.params
        } else {
            entry.params.take(MAX_PARAM_CHARS) + "… (调用 craft_help(app='${app.id}', command='${entry.id}') 查看完整参数)"
        }
        put("params", paramsText)
    }

    private fun argApp(args: JsonObject): CraftApp {
        val id = args["app"]?.jsonPrimitive?.contentOrNull
            ?: error("app 必填, 可选: ${apps.joinToString { it.id }}")
        return apps.firstOrNull { it.id == id }
            ?: error("app $id 未启用或未安装, 可选: ${apps.joinToString { it.id }}")
    }

    private fun pathArg(args: JsonObject, key: String): String? {
        val raw = args[key]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (raw.isEmpty()) return null
        return validateWorkspacePath(raw, key)
    }

    private fun parseCommands(value: JsonElement?): List<CraftCommandSpec> {
        val array = value as? JsonArray ?: error("commands 必须是数组")
        return array.map { item ->
            val obj = item as? JsonObject ?: error("commands 每项必须是对象")
            val id = obj["id"]?.jsonPrimitive?.contentOrNull?.trim()
                ?: error("commands 每项必须包含 id")
            require(id.isNotEmpty()) { "commands id 不能为空" }
            val params = obj["params"] ?: JsonNull
            require(params is JsonNull || params is JsonObject) { "commands $id 的 params 必须是对象" }
            CraftCommandSpec(id = id, params = params)
        }
    }

    private data class RenderOutput(val file: File, val workspacePath: String)
}

internal fun validateCraftCommands(
    app: CraftApp,
    known: List<CraftCommandEntry>,
    specs: List<CraftCommandSpec>,
) {
    check(known.isNotEmpty()) {
        "无法读取 ${app.name} 的命令表; 请先确认工作区 Rootfs 可用, 或调用 craft_help 查看 ${app.id}"
    }
    val ids = known.mapTo(HashSet()) { it.id }
    val unknown = specs.filterNot { it.id in ids }
    if (unknown.isEmpty()) return
    val suggestions = unknown.take(3).joinToString("; ") { spec ->
        val near = nearestCraftCommandIds(spec.id, known).joinToString(", ")
        "${spec.id}${if (near.isEmpty()) "" else " → 相近: $near"}"
    }
    error("${app.name} 没有这些命令: $suggestions。可先用 craft_help 查询。")
}

/**
 * Validate path-like command parameters (e.g. `file.save` with `{"path": "...doc"}`) against the
 * app's declared read/write formats. The top-level save/export fields were already validated, but
 * command params previously reached the binary and failed with low-level errors such as
 * `can't save as .doc`.
 */
internal fun validateCraftCommandExtensions(app: CraftApp, specs: List<CraftCommandSpec>) {
    if (app.formatsRead.isEmpty() && app.formatsWrite.isEmpty()) return
    specs.forEach { spec ->
        val lowerId = spec.id.lowercase()
        val isRead = lowerId.contains("open") || lowerId == "doc_open"
        val isWrite = lowerId.contains("save") || lowerId.contains("export") ||
            lowerId.contains("write") || lowerId.contains("convert") || lowerId.contains("new")
        if (!isRead && !isWrite) return@forEach
        val formats = (if (isRead) app.formatsRead else app.formatsWrite).map { it.lowercase() }
        if (formats.isEmpty()) return@forEach
        val params = spec.params as? JsonObject ?: return@forEach
        fun visit(element: JsonElement, keyHint: String?) {
            when (element) {
                is JsonObject -> element.forEach { (key, value) ->
                    val normalizedKey = key.lowercase().replace("_", "").replace("-", "")
                    visit(value, normalizedKey)
                }
                is JsonArray -> element.forEach { visit(it, keyHint) }
                is kotlinx.serialization.json.JsonPrimitive -> {
                    if (!element.isString) return
                    val value = element.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: return
                    val pathLike = value.startsWith("/workspace/") ||
                        keyHint?.let { key ->
                            key in setOf("path", "file", "filepath", "output", "outputpath", "out", "dest", "destination", "save", "saveas", "export", "exportpath", "filename")
                        } == true
                    if (!pathLike) return
                    val filePart = value.substringAfterLast('/').substringAfterLast('\\')
                    val ext = filePart.substringAfterLast('.', "").lowercase()
                    if (ext.isEmpty() || ext.length > 8) return
                    if (ext !in formats) {
                        val hint = if (app.id == CraftApps.WORDCRAFT && ext == "doc") {
                            " WordCraft 不支持保存旧版 .doc，请改用 .docx（或 .odt/.rtf/.pdf/.md）。"
                        } else {
                            ""
                        }
                        error(
                            "${app.name} 的 ${spec.id} 不支持 ${if (isRead) "读取" else "写入"} .$ext；" +
                                "可用 formats${if (isRead) "Read" else "Write"}: ${formats.joinToString(", ")}。$hint"
                        )
                    }
                }
                else -> Unit
            }
        }
        visit(params, null)
    }
}

private fun craftFailureHint(app: CraftApp, result: CraftRunResult): String? {
    if (result.exitCode == 0) return null
    val stderr = result.stderr.ifBlank { result.stdout }
    return when (app.id) {
        CraftApps.PDFCRAFT -> if (
            listOf("can draw", "Helvetica", "Inter", "font", "字体").any { stderr.contains(it, ignoreCase = true) }
        ) {
            "PDFCraft 默认字体无法绘制中文；请在创建文本的命令参数中显式指定中文字体路径，例如 /usr/share/fonts/android 下的 .ttf/.otf（先 craft_help 查看命令支持的 font/font_path 参数）。"
        } else null
        CraftApps.WORDCRAFT -> if (stderr.contains(".doc") && stderr.contains("save", ignoreCase = true)) {
            "WordCraft 不支持保存为 .doc；请将 save/命令 path 改为 .docx。"
        } else null
        else -> null
    }
}

internal fun buildCraftCatalogPrompt(apps: List<CraftApp>): String {
    if (apps.isEmpty()) return ""
    val prompt = buildString {
        appendLine("**Craft 本地创作工具**")
        appendLine("本地已安装的离线创作工具。需要具体命令时先调 craft_help（支持 queries 批量查询与模糊匹配），不要猜命令 id；写出文件后用 craft_read 回读或 render 预览校验，完成后调用 present_file 交付给用户。系统字体位于 /usr/share/fonts/android，可写自定义字体目录为 /usr/local/share/fonts。")
        craftDecisionTable.forEach { appendLine(it) }
        appendLine("<craft_apps>")
        apps.forEach { app ->
            append("- ${app.id} ${app.version}: ${app.summary}")
            if (app.experimental) append("（experimental，契约可能变化）")
            if (app.capabilities.isNotEmpty()) append("。能力: ${app.capabilities.joinToString(", ")}")
            if (app.formatsRead.isNotEmpty()) append("。可读: ${app.formatsRead.joinToString(", ")}")
            if (app.formatsWrite.isNotEmpty()) append("。可写: ${app.formatsWrite.joinToString(", ")}")
            append("。常用 ${app.commonCommands.joinToString("/")}。")
            appendLine()
        }
        append("</craft_apps>")
    }
    return truncateUtf8(prompt, 2400)
}

private val CRAFT_SYNONYMS: Map<String, Set<String>> = mapOf(
    "add" to setOf("insert", "new", "create", "append"),
    "insert" to setOf("add", "new", "create"),
    "delete" to setOf("remove", "clear", "drop"),
    "remove" to setOf("delete", "clear"),
    "align" to setOf("alignment", "center", "left", "right", "middle", "top", "bottom"),
    "alignment" to setOf("align", "center", "left", "right", "middle"),
    "color" to setOf("fill", "background", "font", "tint", "colour"),
    "background" to setOf("fill", "color", "bg"),
    "style" to setOf("format", "font", "bold", "italic", "border", "fill"),
    "format" to setOf("style", "font", "number", "align"),
    "width" to setOf("column", "col", "size", "autofit"),
    "height" to setOf("row", "size", "autofit"),
    "export" to setOf("save", "saveas", "pdf", "render", "convert"),
    "sheet" to setOf("worksheet", "tab"),
    "text" to setOf("wrap", "font", "value", "string"),
)

internal fun searchCraftCommands(
    entries: List<CraftCommandEntry>,
    query: String,
    limit: Int = MAX_HELP_RESULTS,
): List<CraftCommandEntry> {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return entries.take(limit)
    val tokens = q.split(Regex("[\\s,;/|_-]+")).filter { it.isNotEmpty() }
    if (tokens.isEmpty()) return entries.take(limit)

    val scored = entries.mapNotNull { entry ->
        val idLower = entry.id.lowercase()
        val labelLower = entry.label.lowercase()
        val paramsLower = entry.params.lowercase()
        val haystack = "$idLower $labelLower $paramsLower"

        var score = 0
        if (idLower == q) score += 100
        if (idLower.contains(q)) score += 60
        if (labelLower.contains(q)) score += 45

        var matchedTokens = 0
        for (token in tokens) {
            val directId = idLower.contains(token)
            val directLabel = labelLower.contains(token)
            val directParams = paramsLower.contains(token)
            if (directId) {
                score += 25
                matchedTokens++
            } else if (directLabel) {
                score += 18
                matchedTokens++
            } else if (directParams) {
                score += 8
                matchedTokens++
            } else {
                val syns = CRAFT_SYNONYMS[token].orEmpty()
                if (syns.any { haystack.contains(it) }) {
                    score += 10
                    matchedTokens++
                }
            }
        }
        if (matchedTokens == 0) return@mapNotNull null
        if (matchedTokens == tokens.size) score += 30
        entry to score
    }

    return scored
        .sortedByDescending { it.second }
        .take(limit)
        .map { it.first }
}

private fun craftAppTips(appId: String): String? = when (appId) {
    CraftApps.GRIDCRAFT -> "提示: columnWidth/rowHeight/fillColor/fontColor 等样式命令成功时可能无回显（exitCode=0 即生效）；home.formatCells 的 style 在当前版本可能被静默忽略且无 ignored 回执，排版请优先用原子命令（alignTop/wrapText/bold/fillColor），其中 fillColor 接受 \"#RRGGBB\"、formatCells 的 fill 只接受 {\"Rgb\":<u32>}；file.saveAs 导出 PDF 作用于当前活动工作表；当前版本 render/PDF 导出可能无法渲染部分中文字体，请务必配合 craft_read(op='cat') 校验数据，并避免与 craft_run 并发调用 craft_read。"
    CraftApps.WORDCRAFT -> "提示: edit.goto 只接受 page/pageBy/bookmark/paragraph，text 参数会被静默忽略；行距 LineSpacing 格式为 {\"rule\":\"multiple\",\"value\":1.5}（可选 multiple/atLeast/exactly）；纸张请用 layout.size（如 {\"name\":\"A4\"}）；可用 craft_read(op='render') 预览每页排版；系统字体位于 /usr/share/fonts/android。WordCraft 只能保存为 formatsWrite（docx/odt/rtf/pdf/html/md/tex/txt/png），不支持保存旧版 .doc；读取 .doc 可用 file.open/convert 转成 .docx。"
    CraftApps.DECKCRAFT -> "提示: 可用 craft_read(op='render', page=1) 预览每页幻灯片；中文字体已挂载至 /usr/share/fonts/android，可写自定义字体目录为 /usr/local/share/fonts。file.new 默认自带 1 页空白首页：请先用 slide.update/写入内容或 slide.delete 处理第 1 页，再 slide.new，避免首页空白。"
    CraftApps.PDFCRAFT -> "提示: craft_run 请直接使用 craft_help 返回的工具名（如 doc_open、doc_save、page_insert_blank）；render 会自动创建输出目录并返回预览图；含中文文本的 PDF 必须显式指定 /usr/share/fonts/android 下的中文字体（font/font_path 等参数，先 craft_help 查看），否则默认 Helvetica/Inter 无法绘制中文而失败；完成后可用 present_file 将 PDF 交付给用户。"
    CraftApps.PHOTOCRAFT -> "提示: PhotoCraft 仅支持 save 参数（不支持 export）；常规编辑用引擎命令走 craft_run(open+commands+save)，格式转换/缩放用 commands=[{id:'convert',params:{...}}]，批量处理用 commands=[{id:'batch',params:{actions,in,out}}]；craft_read(op='info'/'layer.list') 读图层树，op='render'/'preview' 生成 PNG 预览；颜色请使用 #RRGGBB 或 #RRGGBBAA 十六进制格式；如需保留可编辑图层请保存为 .pcraft。"
    else -> "提示: 生成最终文件后，请调用 present_file 交付给用户以便前端预览、保存或分享。"
}

private data class RenderInk(val ratio: Double) {
    val blank: Boolean get() = ratio < EMPTY_PAGE_INK_RATIO
}

private fun measureRenderInk(file: File): RenderInk? = runCatching {
    if (!file.isFile) return null
    val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
    val bitmap = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
    try {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 0 || height <= 0) return null
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        RenderInk(inkRatio(pixels))
    } finally {
        bitmap.recycle()
    }
}.getOrNull()

internal fun inkRatio(pixels: IntArray): Double {
    if (pixels.isEmpty()) return 0.0
    var ink = 0
    for (pixel in pixels) {
        val alpha = (pixel ushr 24) and 0xFF
        if (alpha <= 10) continue
        val red = (pixel ushr 16) and 0xFF
        val green = (pixel ushr 8) and 0xFF
        val blue = pixel and 0xFF
        if (red < 248 || green < 248 || blue < 248) ink++
    }
    return ink.toDouble() / pixels.size
}
