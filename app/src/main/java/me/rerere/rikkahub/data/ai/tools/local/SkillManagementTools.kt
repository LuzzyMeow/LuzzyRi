package me.rerere.rikkahub.data.ai.tools.local

import android.content.Context
import java.time.Instant
import kotlin.io.encoding.Base64
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlin.uuid.Uuid
import me.rerere.ai.core.Tool
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.skills.SkillContentDiff
import me.rerere.rikkahub.data.skills.SkillContentDiffCalculator
import me.rerere.rikkahub.data.skills.SkillArchiveRecord
import me.rerere.rikkahub.data.skills.SkillDocumentEditor
import me.rerere.rikkahub.data.skills.SkillDocumentValidation
import me.rerere.rikkahub.data.skills.SkillDocumentValidator
import me.rerere.rikkahub.data.skills.SkillFileChange
import me.rerere.rikkahub.data.skills.SkillFileChunk
import me.rerere.rikkahub.data.skills.SkillFileEntry
import me.rerere.rikkahub.data.skills.SkillFrontmatterParser
import me.rerere.rikkahub.data.skills.SkillManager
import me.rerere.rikkahub.data.skills.SkillMetadata
import me.rerere.rikkahub.data.skills.SkillPackageFiles
import me.rerere.rikkahub.data.skills.SkillPackageLimits
import me.rerere.rikkahub.data.skills.SkillOrigins
import me.rerere.rikkahub.data.skills.SkillPackageSaveResult
import me.rerere.rikkahub.data.skills.SkillRevisionRecord
import me.rerere.rikkahub.data.skills.SkillValidationIssue
import me.rerere.rikkahub.data.skills.SkillValidationSeverity
import me.rerere.rikkahub.data.skills.SkillValidator
import me.rerere.rikkahub.data.skills.hasSkillBinding
import me.rerere.rikkahub.data.skills.normalizedSkillBindingSets
import me.rerere.rikkahub.data.skills.withNormalizedSkillBinding
import me.rerere.rikkahub.data.skills.withNormalizedSkillEnabled
import me.rerere.rikkahub.data.skills.InlineSkillPackageLimits
import me.rerere.rikkahub.data.skills.DiskSkillPackageLimits
import me.rerere.rikkahub.data.skills.SKILL_INLINE_PACKAGE_MAX_FILES
import me.rerere.rikkahub.data.skills.SKILL_INLINE_PACKAGE_MAX_TOTAL_BYTES
import me.rerere.rikkahub.data.skills.sha256Hex
import me.rerere.rikkahub.data.repository.WorkspaceRepository

private const val SKILL_PACKAGE_FORMAT = "luzzyri-skill-package-v1"
private const val MAX_SKILL_PATCH_REPORT_CHARS = 24_000
private val skillMutationMutex = Mutex()

internal interface SkillToolBackend {
    fun listInstalled(): List<SkillMetadata>
    fun findSkill(name: String): SkillMetadata?
    fun userDirectoryExists(name: String): Boolean
    fun readFiles(skill: SkillMetadata): Map<String, ByteArray>
    fun savePackage(
        targetName: String,
        files: Map<String, ByteArray>,
        replacing: SkillMetadata?,
        reason: String,
        recordHistory: Boolean,
    ): SkillPackageSaveResult?
    fun saveImportedPackage(
        targetName: String,
        files: Map<String, ByteArray>,
        replacing: SkillMetadata?,
        reason: String,
        recordHistory: Boolean,
        sourceLabel: String?,
    ): SkillPackageSaveResult? = savePackage(
        targetName = targetName,
        files = files,
        replacing = replacing,
        reason = reason,
        recordHistory = recordHistory,
    )
    suspend fun loadLocalSkillPackage(path: String, entryPath: String?): ExternalSkillPackage =
        toolFailure("not_supported", "当前后端不支持本地 Skill 导入")
    suspend fun loadGitHubSkillPackage(
        url: String,
        branch: String?,
        entryPath: String?,
    ): ExternalSkillPackage = toolFailure("not_supported", "当前后端不支持 GitHub Skill 导入")
    suspend fun deleteSkill(skill: SkillMetadata): Boolean
    fun listHistory(name: String, limit: Int): List<SkillRevisionRecord>
    fun readRevision(name: String, revision: String): Map<String, ByteArray>?
    fun restoreRevision(skill: SkillMetadata, revision: String, reason: String): SkillPackageSaveResult?
    fun archivePackage(
        skill: SkillMetadata,
        reason: String,
        boundAssistantIds: List<String>,
    ): SkillArchiveRecord?
    fun createArchivePackage(
        skill: SkillMetadata,
        reason: String,
        boundAssistantIds: List<String>,
    ): SkillArchiveRecord? = archivePackage(skill, reason, boundAssistantIds)
    suspend fun removeSkillDirectory(skill: SkillMetadata): Boolean = deleteSkill(skill)
    fun discardArchive(archiveId: String): Boolean = false
    fun listArchives(): List<SkillArchiveRecord>
    fun readArchiveFiles(archiveId: String): Map<String, ByteArray>?

    fun listFiles(skill: SkillMetadata): List<SkillFileEntry> =
        readFiles(skill).map { (path, bytes) ->
            SkillFileEntry(
                relativePath = path,
                size = bytes.size.toLong(),
                isText = SkillPackageFiles.isTextPath(path),
            )
        }

    fun readText(skill: SkillMetadata, relativePath: String, maxBytes: Int = 2 * 1024 * 1024): String? {
        val path = runCatching { SkillPackageFiles.normalizePath(relativePath) }.getOrNull() ?: return null
        if (!SkillPackageFiles.isTextPath(path)) return null
        val bytes = readFiles(skill)[path] ?: return null
        if (bytes.size > maxBytes) return null
        return SkillPackageFiles.decodeUtf8Strict(bytes)
    }

    fun readFileChunk(
        skill: SkillMetadata,
        relativePath: String,
        offset: Long,
        maxBytes: Int,
    ): SkillFileChunk? {
        val path = runCatching { SkillPackageFiles.normalizePath(relativePath) }.getOrNull() ?: return null
        val bytes = readFiles(skill)[path] ?: return null
        val safeOffset = offset.coerceAtLeast(0).coerceAtMost(bytes.size.toLong())
        val count = (bytes.size - safeOffset).coerceAtMost(maxBytes.coerceAtLeast(0).toLong()).toInt()
        return SkillFileChunk(
            relativePath = path,
            size = bytes.size.toLong(),
            offset = safeOffset,
            bytes = bytes.copyOfRange(safeOffset.toInt(), safeOffset.toInt() + count),
            truncated = safeOffset + count < bytes.size,
        )
    }

    fun applyFileChanges(
        skill: SkillMetadata,
        changes: List<SkillFileChange>,
        expectedRevision: String?,
        reason: String,
    ): SkillPackageSaveResult? {
        val files = readFiles(skill).toMutableMap()
        changes.forEach { change ->
            if (change.delete) files.remove(change.path) else change.bytes?.let { files[change.path] = it }
        }
        return savePackage(
            targetName = skill.name,
            files = SkillPackageFiles.normalizeAndValidate(files),
            replacing = skill,
            reason = reason,
            recordHistory = true,
        )
    }

    fun copyPackage(
        source: SkillMetadata,
        targetName: String,
        targetContent: String,
        reason: String,
        origin: String = SkillOrigins.USER,
        sourceLabel: String? = null,
    ): SkillPackageSaveResult? {
        val files = readFiles(source).toMutableMap().apply {
            put("SKILL.md", targetContent.toByteArray(Charsets.UTF_8))
        }
        return savePackage(
            targetName = targetName,
            files = SkillPackageFiles.normalizeAndValidate(files),
            replacing = null,
            reason = reason,
            recordHistory = false,
        )
    }
}

internal class ManagerSkillToolBackend(
    private val manager: SkillManager,
    private val context: Context? = null,
    private val workspaceRepository: WorkspaceRepository? = null,
    private val preferredWorkspaceId: String? = null,
) : SkillToolBackend {
    private val sourceLoader: SkillPackageSourceLoader? by lazy {
        context?.let { SkillPackageSourceLoader(it, workspaceRepository, preferredWorkspaceId) }
    }

    override fun listInstalled(): List<SkillMetadata> = manager.listSkills()

    override fun findSkill(name: String): SkillMetadata? = manager.findSkill(name)

    override fun userDirectoryExists(name: String): Boolean {
        val dir = SkillPackageFiles.normalizePath(name)
        return runCatching {
            java.io.File(manager.getSkillsDir(), dir).exists()
        }.getOrDefault(false)
    }

    override fun readFiles(skill: SkillMetadata): Map<String, ByteArray> =
        manager.readSkillFiles(skill)

    override fun savePackage(
        targetName: String,
        files: Map<String, ByteArray>,
        replacing: SkillMetadata?,
        reason: String,
        recordHistory: Boolean,
    ): SkillPackageSaveResult? = manager.saveSkillPackage(
        targetName = targetName,
        files = files,
        replacing = replacing,
        reason = reason,
        recordHistory = recordHistory,
    )

    override fun saveImportedPackage(
        targetName: String,
        files: Map<String, ByteArray>,
        replacing: SkillMetadata?,
        reason: String,
        recordHistory: Boolean,
        sourceLabel: String?,
    ): SkillPackageSaveResult? = manager.saveSkillPackage(
        targetName = targetName,
        files = files,
        replacing = replacing,
        reason = reason,
        recordHistory = recordHistory,
        origin = SkillOrigins.IMPORT,
        source = sourceLabel,
    )

    override suspend fun loadLocalSkillPackage(
        path: String,
        entryPath: String?,
    ): ExternalSkillPackage = sourceLoader?.loadLocal(path, entryPath)
        ?: toolFailure("not_supported", "当前运行环境不支持本地 Skill 导入")

    override suspend fun loadGitHubSkillPackage(
        url: String,
        branch: String?,
        entryPath: String?,
    ): ExternalSkillPackage = sourceLoader?.loadGitHub(url, branch, entryPath)
        ?: toolFailure("not_supported", "当前运行环境不支持 GitHub Skill 导入")

    override suspend fun deleteSkill(skill: SkillMetadata): Boolean = manager.deleteSkill(skill)

    override fun listHistory(name: String, limit: Int): List<SkillRevisionRecord> =
        manager.listSkillHistory(name, limit)

    override fun readRevision(name: String, revision: String): Map<String, ByteArray>? =
        manager.readSkillRevision(name, revision)

    override fun restoreRevision(
        skill: SkillMetadata,
        revision: String,
        reason: String,
    ): SkillPackageSaveResult? = manager.restoreSkillRevision(skill, revision, reason)

    override fun archivePackage(
        skill: SkillMetadata,
        reason: String,
        boundAssistantIds: List<String>,
    ): SkillArchiveRecord? = manager.archiveSkill(skill, reason, boundAssistantIds)

    override fun createArchivePackage(
        skill: SkillMetadata,
        reason: String,
        boundAssistantIds: List<String>,
    ): SkillArchiveRecord? = manager.createSkillArchive(skill, reason, boundAssistantIds)

    override suspend fun removeSkillDirectory(skill: SkillMetadata): Boolean =
        manager.removeSkillDirectory(skill)

    override fun discardArchive(archiveId: String): Boolean =
        manager.discardSkillArchive(archiveId)

    override fun listArchives(): List<SkillArchiveRecord> = manager.listSkillArchives()

    override fun readArchiveFiles(archiveId: String): Map<String, ByteArray>? =
        manager.readSkillArchiveFiles(archiveId)

    override fun listFiles(skill: SkillMetadata): List<SkillFileEntry> = manager.listSkillFiles(skill)

    override fun readText(skill: SkillMetadata, relativePath: String, maxBytes: Int): String? =
        manager.readSkillText(skill, relativePath, maxBytes)

    override fun readFileChunk(
        skill: SkillMetadata,
        relativePath: String,
        offset: Long,
        maxBytes: Int,
    ): SkillFileChunk? = manager.readSkillFileChunk(skill, relativePath, offset, maxBytes)

    override fun applyFileChanges(
        skill: SkillMetadata,
        changes: List<SkillFileChange>,
        expectedRevision: String?,
        reason: String,
    ): SkillPackageSaveResult? = manager.applySkillFileChanges(skill, changes, expectedRevision, reason)

    override fun copyPackage(
        source: SkillMetadata,
        targetName: String,
        targetContent: String,
        reason: String,
        origin: String,
        sourceLabel: String?,
    ): SkillPackageSaveResult? = manager.copySkillPackageWithContent(
        sourceName = source.name,
        targetName = targetName,
        targetContent = targetContent,
        sourceLabel = sourceLabel,
        origin = origin,
        source = sourceLabel,
        reason = reason,
    )
}

internal fun skillTools(
    scope: SelfResourceStore,
    backend: SkillToolBackend,
): List<Tool> = listOf(
    jsonTool(
        name = "skill_list",
        description = "列出当前角色可见的完整 Skill 清单，包含名称、描述、启用/绑定状态、来源、" +
            "版本、更新时间、修订哈希、是否可编辑与删除；同时报告失效绑定。",
    ) {
        val settings = scope.readSettings()
        val owner = scope.owner(settings)
        val all = backend.listInstalled()
        val installedNames = all.mapTo(mutableSetOf()) { it.name }
        val (boundNames, enabledNames) = owner.normalizedSkillBindingSets()
        val bound = all.filter { it.name in boundNames }
        val orphaned = (boundNames + owner.enabledSkills).filter { it !in installedNames }.sorted()
        obj(
            "skills" to bound.map {
                it.inventoryJson(
                    bound = true,
                    enabled = it.name in enabledNames,
                    backend = backend,
                    references = otherSkillReferences(settings, owner.id, it.name),
                )
            },
            "count" to bound.size,
            "orphaned_bindings" to orphaned,
            "granted_write_scope" to "仅当前角色已绑定的 Skill",
        )
    },
    jsonTool(
        name = "skill_get",
        description = "读取当前角色已绑定 Skill 的完整清单详情：元数据、SKILL.md 全文、frontmatter、" +
            "正文、校验结果、附属文件列表和版本历史数量。只读取 SKILL.md 与文件元信息，不把全部附件载入内存。",
        properties = mapOf(
            "name" to strField("Skill 名称"),
            "include_content" to boolField("是否返回完整 SKILL.md，默认 true"),
            "include_files" to boolField("是否返回附属文件清单，默认 false"),
        ),
        required = listOf("name"),
    ) { args ->
        val context = requireBoundSkillContext(scope, args, backend)
        val content = backend.readText(context.skill, "SKILL.md")
            ?: toolFailure("not_found", "Skill 缺少 SKILL.md")
        val validation = SkillDocumentValidator.inspect(content)
        val includeContent = args.boolFieldValue("include_content") ?: true
        val includeFiles = args.boolFieldValue("include_files") ?: false
        obj(
            "skill" to context.skill.detailJson(
                backend = backend,
                enabled = true,
                activeEnabled = context.skill.name in context.owner.normalizedSkillBindingSets().second,
                content = if (includeContent) content else null,
                validation = validation,
                includeFileList = includeFiles,
                contentLength = content.length,
                references = otherSkillReferences(context.settings, context.owner.id, context.skill.name),
            ),
        )
    },
    jsonTool(
        name = "skill_create",
        description = "新建用户 Skill 并默认绑定到当前角色。可直接给完整 SKILL.md，或给 description/body " +
            "与 license/compatibility/category/tags/metadata 由工具组合 frontmatter；可同时附带 files 附属文件。" +
            "保存前校验 frontmatter、metadata 类型/深度/大小与路径；dry_run=true 只返回预览。",
        properties = mapOf(
            "name" to strField("Skill 名称（将写入 frontmatter name 与目录名）"),
            "description" to strField("Skill 描述；不传 content 时必填"),
            "body" to strField("Markdown 正文；不传 content 时可选"),
            "license" to strField("可选 license 字段"),
            "compatibility" to strField("可选 compatibility 字段"),
            "category" to strField("可选 category 字段"),
            "tags" to arrayField("可选标签字符串数组", strField("标签")),
            "metadata" to objectField("可选任意嵌套 metadata 对象；version 会作为 version 回退"),
            "files" to arrayField(
                "可选附属文件数组：{path, content, encoding?: utf8|base64}；路径必须为相对路径",
                objectField("附属文件"),
            ),
            "content" to strField("完整 SKILL.md 内容；提供后不再组合其他 frontmatter 字段"),
            "enabled" to boolField("是否同时绑定到当前角色，默认 true"),
            "dry_run" to boolField("仅校验并预览，默认 false"),
        ),
        required = listOf("name"),
    ) { args ->
        createSkill(scope, backend, args)
    },
    jsonTool(
        name = "skill_update",
        description = "对当前角色已绑定的用户 Skill 做字段级补丁：name（new_name）、description、body、" +
            "license/compatibility/category/tags、metadata 深度合并（null 删除键）、replace_metadata 整块替换、" +
            "完整 content、enabled。未传字段与未知顶层字段原样保留；content 与字段补丁互斥。" +
            "每次内容变更前归档版本；expected_revision 与当前修订不一致时返回 code=conflict。" +
            "dry_run=true 返回统一 diff 与校验结果。内置 Skill 只读。",
        properties = mapOf(
            "name" to strField("现有 Skill 名称"),
            "new_name" to strField("新的 Skill 名称（修改 frontmatter name 并同步绑定引用）"),
            "description" to strField("新的 description"),
            "body" to strField("新的 Markdown 正文，保留 frontmatter"),
            "license" to strField("新的 license；空字符串表示删除"),
            "compatibility" to strField("新的 compatibility；空字符串表示删除"),
            "category" to strField("新的 category；空字符串表示删除"),
            "tags" to arrayField("新的标签列表；空数组表示删除", strField("标签")),
            "metadata" to objectField("metadata 深度合并补丁；键值为 null 时删除该键"),
            "replace_metadata" to objectField("整块替换 metadata（不能与 metadata 同时使用）"),
            "content" to strField("新的完整 SKILL.md（与字段补丁互斥）"),
            "enabled" to boolField("false 会解除当前角色绑定但保留文件；文件与绑定语义见返回说明"),
            "expected_revision" to strField("可选的当前修订哈希；与磁盘当前 revision 不一致时拒绝并返回 code=conflict"),
            "dry_run" to boolField("仅返回 diff 和校验预览，默认 false"),
            "save_revision" to boolField("保存前是否归档旧版本，默认 true"),
        ),
        required = listOf("name"),
    ) { args ->
        updateSkill(scope, backend, args)
    },
    jsonTool(
        name = "skill_save",
        description = "兼容旧接口：创建 Skill，或编辑当前角色已绑定的用户 Skill。" +
            "新版更推荐用 skill_create / skill_update 做字段级修改；本接口保存完整 SKILL.md，支持 dry_run。",
        properties = mapOf(
            "name" to strField("Skill 名称"),
            "content" to strField("完整 SKILL.md 内容"),
            "expected_revision" to strField("编辑时可选；与当前 revision 不一致时返回 code=conflict"),
            "dry_run" to boolField("仅预览，默认 false"),
            "save_revision" to boolField("编辑时归档旧版本，默认 true"),
        ),
        required = listOf("name", "content"),
    ) { args ->
        val name = args.requireSkillName("name")
        val content = args.stringField("content")
            ?: toolFailure("invalid_argument", "content 必填", "field" to "content")
        val expectedRevision = parseSkillExpectedRevision(args)
        withSkillMutation {
            val existing = backend.findSkill(name)
            if (existing == null) {
                if (expectedRevision != null) {
                    toolFailure(
                        "conflict",
                        "Skill 不存在，无法匹配 expected_revision",
                        "field" to "expected_revision",
                        "expected_revision" to expectedRevision,
                        "current_revision" to null,
                    )
                }
                val createArgs = buildJsonObject {
                    put("name", name)
                    put("content", content)
                    args.boolFieldValue("dry_run")?.let { put("dry_run", it) }
                }
                createSkillLocked(scope, backend, createArgs)
            } else {
                val updateArgs = buildJsonObject {
                    put("name", name)
                    put("content", content)
                    expectedRevision?.let { put("expected_revision", it) }
                    args.boolFieldValue("dry_run")?.let { put("dry_run", it) }
                    args.boolFieldValue("save_revision")?.let { put("save_revision", it) }
                }
                updateSkillLocked(scope, backend, updateArgs)
            }
        }
    },
    jsonTool(
        name = "skill_set_enabled",
        description = "绑定即启用：enabled=true 可将任意已安装（含当前未绑定）Skill 绑定到当前角色，" +
            "enabled=false 等同于解绑并保留文件。重复操作幂等，支持 dry_run 预览。",
        properties = mapOf(
            "name" to strField("Skill 名称"),
            "enabled" to boolField("true 保持绑定；false 解绑"),
            "dry_run" to boolField("仅预览，默认 false"),
        ),
        required = listOf("name", "enabled"),
    ) { args ->
        val name = args.requireSkillName("name")
        val skill = backend.findSkill(name)
            ?: toolFailure("not_found", "未找到 Skill", "name" to name)
        val enabled = args.boolFieldValue("enabled")
            ?: toolFailure("invalid_argument", "enabled 必填", "field" to "enabled")
        val dryRun = args.boolFieldValue("dry_run") ?: false
        val settings = scope.readSettings()
        val owner = scope.owner(settings)
        val beforeBound = owner.hasSkillBinding(name)
        val beforeEnabled = name in owner.normalizedSkillBindingSets().second
        val willChange = if (enabled) !beforeBound || !beforeEnabled else beforeBound
        if (!dryRun && willChange) {
            scope.update { current, currentOwner ->
                current.copy(
                    assistants = current.assistants.map {
                        if (it.id == currentOwner.id) {
                            it.withNormalizedSkillBinding(name, bound = enabled)
                        } else {
                            it
                        }
                    },
                )
            }
        }
        val finalSettings = if (dryRun) settings else scope.readSettings()
        val finalOwner = scope.owner(finalSettings)
        val finalBound = finalOwner.hasSkillBinding(name)
        val finalEnabled = name in finalOwner.normalizedSkillBindingSets().second
        val displayedBound = if (dryRun) enabled else finalBound
        val displayedEnabled = if (dryRun) enabled else finalEnabled
        val affected = if (!enabled || dryRun) {
            otherSkillReferences(finalSettings, finalOwner.id, name)
        } else {
            emptyList()
        }
        obj(
            "dry_run" to dryRun,
            "name" to name,
            "before_enabled" to beforeEnabled,
            "before_bound" to beforeBound,
            "enabled" to displayedEnabled,
            "bound" to displayedBound,
            "changed" to (willChange && !dryRun),
            "would_change" to willChange,
            "files_kept" to true,
            "still_bound_to" to affected,
            "skill" to skill.inventoryJson(
                bound = displayedBound,
                enabled = displayedEnabled,
                backend = backend,
                references = affected,
            ),
            "note" to "绑定即启用；停用只解绑并保留文件。",
        )
    },
    jsonTool(
        name = "skill_unbind",
        description = "仅解除当前角色与已安装 Skill 的绑定，不删除磁盘文件，也不影响其他角色绑定；" +
            "未绑定时幂等返回 changed=false，支持 dry_run。",
        properties = mapOf(
            "name" to strField("Skill 名称"),
            "dry_run" to boolField("仅预览，默认 false"),
        ),
        required = listOf("name"),
    ) { args ->
        val name = args.requireSkillName("name")
        val skill = backend.findSkill(name)
            ?: toolFailure("not_found", "未找到 Skill", "name" to name)
        val dryRun = args.boolFieldValue("dry_run") ?: false
        val settings = scope.readSettings()
        val owner = scope.owner(settings)
        val wasBound = owner.hasSkillBinding(name)
        if (!dryRun && wasBound) {
            scope.update { current, currentOwner ->
                current.copy(
                    assistants = current.assistants.map {
                        if (it.id == currentOwner.id) {
                            it.withNormalizedSkillBinding(name, bound = false)
                        } else {
                            it
                        }
                    },
                )
            }
        }
        val finalSettings = if (dryRun) settings else scope.readSettings()
        val finalOwner = scope.owner(finalSettings)
        val stillBound = otherSkillReferences(finalSettings, finalOwner.id, name)
        obj(
            "dry_run" to dryRun,
            "unbound" to (wasBound && !dryRun),
            "was_bound" to wasBound,
            "would_unbind" to wasBound,
            "bound" to false,
            "changed" to (wasBound && !dryRun),
            "files_kept" to true,
            "still_bound_to" to stillBound,
            "skill" to skill.inventoryJson(bound = false, enabled = false, backend = backend, references = stillBound),
        )
    },
    jsonTool(
        name = "skill_delete",
        description = "删除当前角色已绑定的用户 Skill 包。若仍被其他角色引用则返回引用列表并拒绝删除；" +
            "内置 Skill 只读；实际删除会先写入包含全部附件的归档并返回 archive_id 与可直接导入的 snapshot，" +
            "再移除活动包和当前绑定。dry_run=true 只预览并返回完整快照。",
        properties = mapOf(
            "name" to strField("Skill 名称"),
            "dry_run" to boolField("仅预览，默认 false"),
        ),
        required = listOf("name"),
    ) { args ->
        withSkillMutation {
            val context = requireBoundSkillContext(scope, args, backend)
            val skill = context.skill
            if (skill.builtin) {
                toolFailure("read_only", "内置 Skill 只读，不能删除", "name" to skill.name)
            }
            val references = otherSkillReferences(context.settings, context.owner.id, skill.name)
            if (references.isNotEmpty()) {
                toolFailure(
                    "resource_in_use",
                    "Skill 仍被其他角色引用，无法删除",
                    "name" to skill.name,
                    "referenced_by" to references,
                )
            }
            val dryRun = args.boolFieldValue("dry_run") ?: false
            val files = backend.readFiles(skill)
            val snapshot = skill.importableSnapshotJson(backend, bound = true, files = files, references = references)
            if (dryRun) {
                return@withSkillMutation obj(
                    "dry_run" to true,
                    "deleted" to false,
                    "would_delete" to true,
                    "recoverable" to true,
                    "archive_id" to null,
                    "name" to skill.name,
                    "bound" to true,
                    "snapshot" to snapshot,
                    "before" to snapshot,
                    "after" to null,
                    "changed_fields" to emptyList<String>(),
                    "modified_fields" to emptyList<String>(),
                )
            }
            val record = backend.createArchivePackage(
                skill = skill,
                reason = "delete",
                boundAssistantIds = listOf(context.owner.id.toString()),
            ) ?: toolFailure("operation_failed", "Skill 删除前归档失败，未移除活动包", "name" to skill.name)
            // 兼容旧后端：archivePackage 可能已经移除了活动目录，此时只更新绑定，绝不能再次删除。
            val activeDeletedByBackend = backend.findSkill(skill.name)?.skillDir?.canonicalFile !=
                skill.skillDir.canonicalFile
            try {
                scope.update { current, owner ->
                    requireSkillBinding(owner, skill.name)
                    val currentRefs = otherSkillReferences(current, owner.id, skill.name)
                    if (currentRefs.isNotEmpty()) {
                        toolFailure(
                            "resource_in_use",
                            "Skill 仍被其他角色引用，无法删除",
                            "name" to skill.name,
                            "referenced_by" to currentRefs,
                            "archive_id" to record.id,
                        )
                    }
                    current.copy(
                        assistants = current.assistants.map {
                            if (it.id == owner.id) {
                                it.withNormalizedSkillBinding(skill.name, bound = false)
                            } else {
                                it
                            }
                        },
                    )
                }
            } catch (error: Throwable) {
                if (activeDeletedByBackend) {
                    runCatching {
                        backend.savePackage(
                            targetName = skill.name,
                            files = files,
                            replacing = null,
                            reason = "rollback:delete",
                            recordHistory = false,
                        )
                    }
                }
                backend.discardArchive(record.id)
                throw error
            }
            val activeStillPresent = backend.findSkill(skill.name)?.skillDir?.canonicalFile ==
                skill.skillDir.canonicalFile
            if (activeStillPresent) {
                val removed = runCatching { backend.removeSkillDirectory(skill) }.getOrDefault(false)
                if (!removed) {
                    runCatching {
                        scope.update { current, owner ->
                            if (owner.hasSkillBinding(skill.name)) {
                                current
                            } else {
                                current.copy(
                                    assistants = current.assistants.map {
                                        if (it.id == owner.id) {
                                            it.withNormalizedSkillBinding(skill.name, bound = true)
                                        } else {
                                            it
                                        }
                                    },
                                )
                            }
                        }
                    }
                    backend.discardArchive(record.id)
                    toolFailure("operation_failed", "Skill 删除失败，已恢复绑定", "name" to skill.name)
                }
            }
            obj(
                "dry_run" to false,
                "deleted" to true,
                "would_delete" to false,
                "recoverable" to true,
                "archive_id" to record.id,
                "archive" to record.toJson(),
                "name" to skill.name,
                "bound" to false,
                "snapshot" to snapshot,
                "before" to snapshot,
                "after" to null,
                "changed_fields" to listOf("deleted"),
                "modified_fields" to listOf("deleted"),
            )
        }
    },
    jsonTool(
        name = "skill_copy",
        description = "复制当前角色已绑定的 Skill（包括内置只读 Skill 和全部附属文件）为新用户 Skill，" +
            "可同时改写 description/license/compatibility/category/tags 与 metadata；副本会绑定到当前角色。" +
            "大包通过流式目录复制保存，dry_run=true 只预览。",
        properties = mapOf(
            "source_name" to strField("源 Skill 名称（必须已绑定）"),
            "target_name" to strField("新 Skill 名称"),
            "description" to strField("可选的新描述"),
            "license" to strField("可选的新 license；空字符串表示删除"),
            "compatibility" to strField("可选的新 compatibility；空字符串表示删除"),
            "category" to strField("可选的新 category；空字符串表示删除"),
            "tags" to arrayField("可选的新标签列表；空数组表示删除", strField("标签")),
            "metadata" to objectField("metadata 深度合并补丁；null 删除键"),
            "replace_metadata" to objectField("整块替换 metadata"),
            "dry_run" to boolField("仅预览，默认 false"),
        ),
        required = listOf("source_name", "target_name"),
    ) { args ->
        val sourceName = args.requireSkillName("source_name")
        val targetName = args.requireSkillName("target_name")
        if (sourceName == targetName) {
            toolFailure("invalid_argument", "source_name 与 target_name 不能相同")
        }
        withSkillMutation {
            val settings = scope.readSettings()
            val owner = scope.owner(settings)
            requireSkillBinding(owner, sourceName)
            val source = backend.findSkill(sourceName)
                ?: toolFailure("not_found", "未找到源 Skill", "name" to sourceName)
            rejectExistingTarget(backend, targetName)
            val sourceContent = backend.readText(source, "SKILL.md")
                ?: toolFailure("not_found", "源 Skill 缺少 SKILL.md")
            val description = args.stringField("description")
            val metadataPatch = args.jsonMapField("metadata")
            val replaceMetadata = args.jsonMapField("replace_metadata")
            if (metadataPatch != null && replaceMetadata != null) {
                toolFailure("invalid_argument", "metadata 与 replace_metadata 不能同时使用")
            }
            val targetContent = SkillDocumentEditor.patch(
                content = sourceContent,
                name = targetName,
                description = description,
                license = args.stringField("license"),
                compatibility = args.stringField("compatibility"),
                category = args.stringField("category"),
                tags = args.stringListField("tags"),
                metadataPatch = metadataPatch,
                replaceMetadata = replaceMetadata,
            )
            val validation = SkillDocumentValidator.inspect(targetContent)
            val sourceFilePaths = backend.listFiles(source).map { it.relativePath }
            val targetFiles = (sourceFilePaths + "SKILL.md").distinct().sorted()
            val diff = SkillContentDiffCalculator.diff("", targetContent)
            val dryRun = args.boolFieldValue("dry_run") ?: false
            val baseResult = obj(
                "dry_run" to dryRun,
                "source_name" to sourceName,
                "target_name" to targetName,
                "validation" to validation.toJson(),
                "diff" to diff.toJson(),
                "files" to targetFiles,
            )
            if (dryRun) {
                return@withSkillMutation if (validation.valid) {
                    JsonObject(baseResult + ("valid" to JsonPrimitive(true)) + ("would_create" to JsonPrimitive(true)))
                } else {
                    JsonObject(baseResult + ("valid" to JsonPrimitive(false)) + ("would_create" to JsonPrimitive(false)))
                }
            }
            requireValidSkill(validation)
            val saved = backend.copyPackage(
                source = source,
                targetName = targetName,
                targetContent = targetContent,
                reason = "copy:$sourceName",
                origin = SkillOrigins.USER,
                sourceLabel = "copy:$sourceName",
            ) ?: toolFailure("operation_failed", "Skill 副本保存失败")
            try {
                scope.update { current, currentOwner ->
                    current.copy(
                        assistants = current.assistants.map {
                            if (it.id == currentOwner.id) {
                                it.withNormalizedSkillBinding(targetName, bound = true)
                            } else {
                                it
                            }
                        },
                    )
                }
            } catch (error: Throwable) {
                runCatching { backend.removeSkillDirectory(saved.skill) }
                throw error
            }
            val finalSettings = scope.readSettings()
            val finalOwner = scope.owner(finalSettings)
            val finalBound = targetName in finalOwner.normalizedSkillBindingSets().first
            val finalEnabled = targetName in finalOwner.normalizedSkillBindingSets().second
            val references = otherSkillReferences(finalSettings, finalOwner.id, targetName)
            JsonObject(
                baseResult +
                    ("saved" to JsonPrimitive(true)) +
                    ("bound" to JsonPrimitive(finalBound)) +
                    ("enabled" to JsonPrimitive(finalEnabled)) +
                    (
                        "changed_fields" to JsonArray(
                            validation.let { after ->
                                buildList {
                                    add("name")
                                    add("content")
                                    add("files")
                                    if (description != null) add("description")
                                    if (args.stringField("license") != null) add("license")
                                    if (args.stringField("compatibility") != null) add("compatibility")
                                    if (args.stringField("category") != null) add("category")
                                    if (args.stringListField("tags") != null) add("tags")
                                    if (metadataPatch != null || replaceMetadata != null) add("metadata")
                                    if (after.version != SkillDocumentValidator.inspect(sourceContent).version) add("version")
                                }.map(::JsonPrimitive)
                            }
                        )
                    ) +
                    ("before" to JsonNull) +
                    (
                        "after" to saved.skill.detailJson(
                            backend = backend,
                            enabled = finalBound,
                            activeEnabled = finalEnabled,
                            content = targetContent,
                            validation = validation,
                            includeFileList = true,
                            references = references,
                        )
                    ) +
                    (
                        "skill" to saved.skill.detailJson(
                            backend = backend,
                            enabled = finalBound,
                            activeEnabled = finalEnabled,
                            content = targetContent,
                            validation = validation,
                            includeFileList = true,
                            references = references,
                        )
                    )
            )
        }
    },
    jsonTool(
        name = "skill_validate",
        description = "校验一段 SKILL.md 内容，返回 frontmatter、必需字段、YAML 格式、metadata 限制与名称规则的字段级错误及行号。" +
            "profile=luzzy-distill 时追加原生可复刻的蒸馏技能检查；Python 脚本不在此执行并标记 NOT_RUN。",
        properties = mapOf(
            "content" to strField("完整 SKILL.md 内容"),
            "profile" to strField(
                "校验配置，默认 default",
                enumValues = listOf("default", "agent-skills", "luzzy-distill"),
            ),
        ),
        required = listOf("content"),
    ) { args ->
        val content = args.stringField("content")
            ?: toolFailure("invalid_argument", "content 必填", "field" to "content")
        val profile = args.stringField("profile") ?: "default"
        if (profile !in setOf("default", "agent-skills", "luzzy-distill")) {
            toolFailure("invalid_argument", "不支持的 profile：$profile", "field" to "profile")
        }
        val baseValidation = SkillDocumentValidator.inspect(content)
        val profileResult = validateSkillProfile(profile, content, baseValidation)
        val allIssues = baseValidation.issues + profileResult.issues
        val validation = baseValidation.copy(
            valid = allIssues.none { it.severity == SkillValidationSeverity.ERROR },
            issues = allIssues,
        )
        obj(
            "valid" to validation.valid,
            "validation" to validation.toJson(),
            "profile" to profile,
            "profile_checks" to profileResult.checks,
            "name" to validation.name,
            "description" to validation.description,
            "version" to validation.version,
            "license" to validation.license,
            "compatibility" to validation.compatibility,
            "category" to validation.category,
            "tags" to validation.tags,
            "metadata" to validation.metadata,
            "body_length" to validation.body.length,
            "python_scripts_run" to false,
            "python_scripts_status" to if (profile == "luzzy-distill") "NOT_RUN" else null,
            "notes" to profileResult.notes,
        )
    },
    jsonTool(
        name = "skill_history",
        description = "列出当前角色已绑定 Skill 的历史版本（最多 20 个，按时间倒序）。",
        properties = mapOf(
            "name" to strField("Skill 名称"),
            "limit" to intField("最多返回条数，1-20", minimum = 1, maximum = 20),
        ),
        required = listOf("name"),
    ) { args ->
        val context = requireBoundSkillContext(scope, args, backend)
        val limit = (args.intFieldValue("limit") ?: 20).coerceIn(1, 20)
        val revisions = backend.listHistory(context.skill.name, limit)
        obj(
            "name" to context.skill.name,
            "revisions" to revisions.map { it.toJson() },
            "count" to revisions.size,
            "history_editable" to !context.skill.builtin,
        )
    },
    jsonTool(
        name = "skill_restore",
        description = "把当前角色已绑定的用户 Skill 恢复到指定历史版本（包含附属文件）。" +
            "恢复前会再归档当前版本；dry_run=true 只返回差异预览。",
        properties = mapOf(
            "name" to strField("Skill 名称"),
            "revision" to strField("skill_history 返回的 revision"),
            "dry_run" to boolField("仅预览，默认 false"),
        ),
        required = listOf("name", "revision"),
    ) { args ->
        withSkillMutation {
            val context = requireBoundSkillContext(scope, args, backend)
            if (context.skill.builtin) toolFailure("read_only", "内置 Skill 只读")
            val revision = args.nonBlankStringField("revision")
                ?: toolFailure("invalid_argument", "revision 必填", "field" to "revision")
            val beforeFiles = backend.readFiles(context.skill)
            val currentContent = beforeFiles["SKILL.md"]?.toString(Charsets.UTF_8).orEmpty()
            val beforeValidation = currentContent.takeIf { it.isNotEmpty() }?.let(SkillDocumentValidator::inspect)
            val references = otherSkillReferences(context.settings, context.owner.id, context.skill.name)
            val before = context.skill.detailJson(
                backend = backend,
                enabled = true,
                activeEnabled = context.skill.name in context.owner.normalizedSkillBindingSets().second,
                content = currentContent,
                validation = beforeValidation,
                files = beforeFiles,
                references = references,
            )
            val archivedFiles = backend.readRevision(context.skill.name, revision)
                ?: toolFailure("not_found", "未找到指定历史版本", "revision" to revision)
            val archivedContent = archivedFiles["SKILL.md"]?.toString(Charsets.UTF_8)
                ?: toolFailure("not_found", "历史版本缺少 SKILL.md", "revision" to revision)
            val archivedValidation = SkillDocumentValidator.inspect(archivedContent)
            val restoredContent = if (
                archivedValidation.name != context.skill.name &&
                archivedValidation.frontmatter.isNotEmpty()
            ) {
                SkillDocumentEditor.patch(archivedContent, name = context.skill.name)
            } else {
                archivedContent
            }
            val restoredFiles = archivedFiles.toMutableMap().apply {
                put("SKILL.md", restoredContent.toByteArray())
            }
            val validation = SkillDocumentValidator.inspect(restoredContent)
            val diff = SkillContentDiffCalculator.diff(currentContent, restoredContent)
            val dryRun = args.boolFieldValue("dry_run") ?: false
            if (dryRun) {
                return@withSkillMutation obj(
                    "dry_run" to true,
                    "restored" to false,
                    "would_restore" to validation.valid,
                    "valid" to validation.valid,
                    "validation" to validation.toJson(),
                    "diff" to diff.toJson(),
                    "revision" to revision,
                    "would_restore_files" to restoredFiles.keys.sorted(),
                    "changed_fields" to skillChangedFields(
                        beforeFiles = beforeFiles,
                        afterFiles = restoredFiles,
                        beforeValidation = beforeValidation,
                        afterValidation = validation,
                        beforeEnabled = true,
                        afterEnabled = true,
                    ),
                    "before" to before,
                    "after" to context.skill.detailJson(
                        backend = backend,
                        enabled = true,
                        activeEnabled = context.skill.name in context.owner.normalizedSkillBindingSets().second,
                        content = restoredContent,
                        validation = validation,
                        files = restoredFiles,
                        references = references,
                    ),
                )
            }
            requireValidSkill(validation)
            val saved = backend.restoreRevision(context.skill, revision, "restore:$revision")
                ?: toolFailure("operation_failed", "恢复历史版本失败")
            val actualFiles = runCatching { backend.readFiles(saved.skill) }.getOrNull()
                ?.takeIf { it.isNotEmpty() }
                ?: restoredFiles
            val actualContent = actualFiles["SKILL.md"]?.toString(Charsets.UTF_8) ?: restoredContent
            val actualValidation = SkillDocumentValidator.inspect(actualContent)
            val actualReferences = otherSkillReferences(
                scope.readSettings(),
                context.owner.id,
                saved.skill.name,
            )
            val after = saved.skill.detailJson(
                backend = backend,
                enabled = true,
                activeEnabled = context.skill.name in context.owner.normalizedSkillBindingSets().second,
                content = actualContent,
                validation = actualValidation,
                files = actualFiles,
                references = actualReferences,
            )
            obj(
                "dry_run" to false,
                "restored" to true,
                "would_restore" to false,
                "revision" to revision,
                "saved_revision" to saved.beforeRevision?.revision,
                "changed_files" to saved.changedFiles,
                "changed_fields" to skillChangedFields(
                    beforeFiles = beforeFiles,
                    afterFiles = actualFiles,
                    beforeValidation = beforeValidation,
                    afterValidation = actualValidation,
                    beforeEnabled = true,
                    afterEnabled = true,
                ),
                "validation" to actualValidation.toJson(),
                "diff" to diff.toJson(),
                "renamed" to (saved.skill.name != context.skill.name),
                "before" to before,
                "after" to after,
                "skill" to after,
            )
        }
    },
    jsonTool(
        name = "skill_export",
        description = "导出当前角色可见 Skill 的完整包（SKILL.md + 附属文件，文本文件为 UTF-8，其余为 Base64），" +
            "可直接交给 skill_import。超过内联包限额的大包返回 requires_file_api=true，改用 skill_file_list / skill_file_read 分页读取。",
        properties = mapOf(
            "name" to strField("Skill 名称"),
            "include_files" to boolField("是否包含 SKILL.md 之外的附属文件，默认 true"),
        ),
        required = listOf("name"),
    ) { args ->
        val context = requireBoundSkillContext(scope, args, backend)
        val includeFiles = args.boolFieldValue("include_files") ?: true
        val entries = backend.listFiles(context.skill)
        val totalBytes = entries.sumOf { it.size }
        val inlineExceeded = includeFiles && (
            entries.size > SKILL_INLINE_PACKAGE_MAX_FILES ||
                totalBytes > SKILL_INLINE_PACKAGE_MAX_TOTAL_BYTES ||
                entries.any { it.size > InlineSkillPackageLimits.maxFileBytes }
            )
        if (inlineExceeded) {
            obj(
                "name" to context.skill.name,
                "exported" to false,
                "requires_file_api" to true,
                "file_count" to entries.size,
                "total_bytes" to totalBytes,
                "revision" to context.skill.revision,
                "reason" to "Skill 包超过内联 JSON 包限额，直接内联会导致模型上下文超限",
                "hint" to "请用 skill_file_list 分页列出文件，并用 skill_file_read 按路径/偏移读取；文件修改使用 skill_files_apply。",
            )
        } else {
            val files = if (includeFiles) {
                backend.readFiles(context.skill)
            } else {
                val skillMd = backend.readText(context.skill, "SKILL.md")
                    ?: toolFailure("not_found", "Skill 缺少 SKILL.md")
                mapOf("SKILL.md" to skillMd.toByteArray(Charsets.UTF_8))
            }
            if ("SKILL.md" !in files) toolFailure("not_found", "Skill 缺少 SKILL.md")
            obj(
                "name" to context.skill.name,
                "exported" to true,
                "requires_file_api" to false,
                "package" to context.skill.buildSkillPackageJson(files, includeFiles),
            )
        }
    },
    jsonTool(
        name = "skill_import",
        description = "导入 skill_export 生成的 Skill 包（或等价 JSON 对象），校验全部相对路径、大小、" +
            "frontmatter（含 license/compatibility/tags/category/嵌套 metadata）与必需字段后原子写入用户 Skill 目录，并可绑定到当前角色。" +
            "bind=false 表示不新增绑定，不会自动解绑已有绑定，返回体始终报告实际绑定状态；重复附件路径会被拒绝。",
        properties = mapOf(
            "package" to objectField("skill_export 返回的 package 对象"),
            "target_name" to strField("可选，导入时重命名的目标 Skill 名称"),
            "license" to strField("可选，导入时覆盖 license"),
            "compatibility" to strField("可选，导入时覆盖 compatibility"),
            "category" to strField("可选，导入时覆盖 category"),
            "tags" to arrayField("可选，导入时覆盖 tags", strField("标签")),
            "metadata" to objectField("可选，导入时深度合并 metadata；null 删除键"),
            "replace_metadata" to objectField("可选，导入时整块替换 metadata"),
            "overwrite" to boolField("已存在同名用户 Skill 时是否覆盖，默认 false"),
            "bind" to boolField("导入后是否绑定到当前角色，默认 true"),
            "dry_run" to boolField("仅校验并预览，默认 false"),
        ),
        required = listOf("package"),
    ) { args ->
        importSkill(scope, backend, args)
    },
    jsonTool(
        name = "skill_import_github",
        description = "从 GitHub 公共仓库或其子目录导入 Skill（支持仓库 URL 与 /tree/<分支>/<目录> 链接）。" +
            "自动下载仓库归档，校验全部相对路径、文件数/大小、frontmatter 与必需字段后原子写入用户 Skill 目录，并可绑定到当前角色。" +
            "多技能仓库需通过 entry_path 指定目录；仅访问 github.com / codeload.github.com，不读取仓库外的地址。",
        properties = mapOf(
            "url" to strField("GitHub 仓库链接，例如 https://github.com/owner/repo 或 /tree/main/skills/my-skill"),
            "entry_path" to strField("可选：仓库内的 Skill 目录（多技能仓库时必填）"),
            "branch" to strField("可选：分支、标签或提交；默认使用仓库默认分支"),
            "target_name" to strField("可选，导入时重命名的目标 Skill 名称"),
            "license" to strField("可选，导入时覆盖 license"),
            "compatibility" to strField("可选，导入时覆盖 compatibility"),
            "category" to strField("可选，导入时覆盖 category"),
            "tags" to arrayField("可选，导入时覆盖 tags", strField("标签")),
            "metadata" to objectField("可选，导入时深度合并 metadata；null 删除键"),
            "replace_metadata" to objectField("可选，导入时整块替换 metadata"),
            "overwrite" to boolField("已存在同名用户 Skill 时是否覆盖，默认 false"),
            "bind" to boolField("导入后是否绑定到当前角色，默认 true"),
            "dry_run" to boolField("仅校验并预览，默认 false"),
        ),
        required = listOf("url"),
    ) { args ->
        val url = args.nonBlankStringField("url")
            ?: toolFailure("invalid_argument", "url 必填", "field" to "url")
        val packageResult = backend.loadGitHubSkillPackage(
            url = url,
            branch = args.nonBlankStringField("branch"),
            entryPath = args.nonBlankStringField("entry_path"),
        )
        importExternalSkill(
            scope = scope,
            backend = backend,
            args = args,
            packageResult = packageResult,
            sourceKind = "github",
        )
    },
    jsonTool(
        name = "skill_import_local",
        description = "从当前聊天上传文件、可用工作区、本地 file:// 或 content:// 路径导入 Skill 包。" +
            "支持单个 SKILL.md 与 ZIP（含多技能 ZIP，需用 entry_path 指定目录）；校验全部相对路径、文件数/大小、" +
            "frontmatter 与必需字段后原子写入用户 Skill 目录，并可绑定到当前角色。",
        properties = mapOf(
            "path" to strField("本地 SKILL.md 或 ZIP 路径：工作区相对路径、/workspace/...、上传文件名、file:// 或 content://"),
            "entry_path" to strField("可选：ZIP 内 Skill 目录（多技能包时必填）"),
            "target_name" to strField("可选，导入时重命名的目标 Skill 名称"),
            "license" to strField("可选，导入时覆盖 license"),
            "compatibility" to strField("可选，导入时覆盖 compatibility"),
            "category" to strField("可选，导入时覆盖 category"),
            "tags" to arrayField("可选，导入时覆盖 tags", strField("标签")),
            "metadata" to objectField("可选，导入时深度合并 metadata；null 删除键"),
            "replace_metadata" to objectField("可选，导入时整块替换 metadata"),
            "overwrite" to boolField("已存在同名用户 Skill 时是否覆盖，默认 false"),
            "bind" to boolField("导入后是否绑定到当前角色，默认 true"),
            "dry_run" to boolField("仅校验并预览，默认 false"),
        ),
        required = listOf("path"),
    ) { args ->
        val path = args.nonBlankStringField("path")
            ?: toolFailure("invalid_argument", "path 必填", "field" to "path")
        val packageResult = backend.loadLocalSkillPackage(
            path = path,
            entryPath = args.nonBlankStringField("entry_path"),
        )
        importExternalSkill(
            scope = scope,
            backend = backend,
            args = args,
            packageResult = packageResult,
            sourceKind = "local",
        )
    },
    jsonTool(
        name = "skill_archive",
        description = "归档当前角色已绑定的用户 Skill：保存完整包与来源/绑定快照、仅解除当前角色绑定。" +
            "若仍被其他角色引用则拒绝归档，不修改活动包或其他角色；可从 archive_list 查看并通过 skill_restore_archive 恢复。",
        properties = mapOf(
            "name" to strField("Skill 名称"),
            "reason" to strField("归档原因"),
            "dry_run" to boolField("仅预览影响，默认 false"),
        ),
        required = listOf("name"),
    ) { args ->
        withSkillMutation {
            val context = requireBoundSkillContext(scope, args, backend)
            val skill = context.skill
            if (skill.builtin) toolFailure("read_only", "内置 Skill 只读，不可归档")
            val references = otherSkillReferences(context.settings, context.owner.id, skill.name)
            if (references.isNotEmpty()) {
                toolFailure(
                    "resource_in_use",
                    "Skill 仍被其他角色引用，无法归档",
                    "name" to skill.name,
                    "referenced_by" to references,
                )
            }
            val files = backend.readFiles(skill)
            val snapshot = skill.importableSnapshotJson(backend, bound = true, files = files, references = references)
            val dryRun = args.boolFieldValue("dry_run") ?: false
            if (dryRun) {
                return@withSkillMutation obj(
                    "dry_run" to true,
                    "would_archive" to true,
                    "archived" to false,
                    "name" to skill.name,
                    "bound_to" to listOf(assistantReference(context.owner)),
                    "affected_assistants" to listOf(assistantReference(context.owner)),
                    "recoverable" to true,
                    "snapshot" to snapshot,
                )
            }
            val record = backend.createArchivePackage(
                skill = skill,
                reason = args.stringField("reason").orEmpty().take(500),
                boundAssistantIds = listOf(context.owner.id.toString()),
            ) ?: toolFailure("operation_failed", "Skill 归档失败")
            val activeDeletedByBackend = backend.findSkill(skill.name)?.skillDir?.canonicalFile !=
                skill.skillDir.canonicalFile
            try {
                scope.update { current, owner ->
                    requireSkillBinding(owner, skill.name)
                    val currentRefs = otherSkillReferences(current, owner.id, skill.name)
                    if (currentRefs.isNotEmpty()) {
                        toolFailure(
                            "resource_in_use",
                            "Skill 仍被其他角色引用，无法归档",
                            "name" to skill.name,
                            "referenced_by" to currentRefs,
                            "archive_id" to record.id,
                        )
                    }
                    current.copy(
                        assistants = current.assistants.map {
                            if (it.id == owner.id) {
                                it.withNormalizedSkillBinding(skill.name, bound = false)
                            } else {
                                it
                            }
                        },
                    )
                }
            } catch (error: Throwable) {
                if (activeDeletedByBackend) {
                    runCatching {
                        backend.savePackage(
                            targetName = skill.name,
                            files = files,
                            replacing = null,
                            reason = "rollback:archive",
                            recordHistory = false,
                        )
                    }
                }
                backend.discardArchive(record.id)
                throw error
            }
            val activeStillPresent = backend.findSkill(skill.name)?.skillDir?.canonicalFile ==
                skill.skillDir.canonicalFile
            if (activeStillPresent) {
                val removed = runCatching { backend.removeSkillDirectory(skill) }.getOrDefault(false)
                if (!removed) {
                    runCatching {
                        scope.update { current, owner ->
                            if (owner.hasSkillBinding(skill.name)) {
                                current
                            } else {
                                current.copy(
                                    assistants = current.assistants.map {
                                        if (it.id == owner.id) {
                                            it.withNormalizedSkillBinding(skill.name, bound = true)
                                        } else {
                                            it
                                        }
                                    },
                                )
                            }
                        }
                    }
                    backend.discardArchive(record.id)
                    toolFailure("operation_failed", "Skill 归档失败，已恢复绑定", "name" to skill.name)
                }
            }
            obj(
                "dry_run" to false,
                "archived" to true,
                "would_archive" to false,
                "recoverable" to true,
                "archive_id" to record.id,
                "archive" to record.toJson(),
                "snapshot" to snapshot,
                "affected_assistants" to listOf(assistantReference(context.owner)),
                "before" to snapshot,
                "after" to null,
                "changed_fields" to listOf("archived", "bound"),
            )
        }
    },
    jsonTool(
        name = "skill_archive_list",
        description = "列出当前角色可恢复的 Skill 归档快照（鹿溪可见全部；其他角色仅可见曾绑定给自己的）。",
    ) {
        val ownerId = scope.ownerId.toString()
        val records = backend.listArchives().filter { record ->
            ownerId == me.rerere.rikkahub.data.model.DefaultAssistant.id.toString() ||
                ownerId in record.bound_assistant_ids
        }
        obj(
            "archives" to records.map { it.toJson() },
            "count" to records.size,
            "can_see_all_archives" to (ownerId == me.rerere.rikkahub.data.model.DefaultAssistant.id.toString()),
        )
    },
    jsonTool(
        name = "skill_restore_archive",
        description = "从 Skill 归档恢复完整包。目标名称已存在时拒绝覆盖；dry_run=true 仅校验预览。" +
            "restore 后可按需绑定到当前角色。",
        properties = mapOf(
            "archive_id" to strField("skill_archive_list 返回的归档 archive_id"),
            "target_name" to strField("可选，恢复时重命名"),
            "bind" to boolField("恢复后是否绑定到当前角色，默认 true"),
            "dry_run" to boolField("仅预览，默认 false"),
        ),
        required = listOf("archive_id"),
    ) { args ->
        withSkillMutation {
            val archiveId = args.nonBlankStringField("archive_id")
                ?: toolFailure("invalid_argument", "archive_id 必填", "field" to "archive_id")
            val record = backend.listArchives().firstOrNull { it.id == archiveId }
                ?: toolFailure("not_found", "Skill 归档不存在", "archive_id" to archiveId)
            val ownerId = scope.ownerId.toString()
            if (ownerId != me.rerere.rikkahub.data.model.DefaultAssistant.id.toString() &&
                ownerId !in record.bound_assistant_ids
            ) {
                toolFailure("permission_denied", "该 Skill 归档不属于当前角色")
            }
            val files = backend.readArchiveFiles(archiveId)
                ?: toolFailure("not_found", "归档包文件缺失", "archive_id" to archiveId)
            val targetName = args.nonBlankStringField("target_name") ?: record.skill_name
            rejectExistingTarget(backend, targetName)
            val skillMd = files["SKILL.md"]?.toString(Charsets.UTF_8)
                ?: toolFailure("not_found", "归档包缺少 SKILL.md")
            val inspection = SkillDocumentValidator.inspect(skillMd)
            val restoredMd = if (inspection.name != targetName && inspection.frontmatter.isNotEmpty()) {
                SkillDocumentEditor.patch(skillMd, name = targetName)
            } else {
                skillMd
            }
            val validation = SkillDocumentValidator.inspect(restoredMd)
            val restoredFiles = files.toMutableMap().apply { put("SKILL.md", restoredMd.toByteArray()) }
            val dryRun = args.boolFieldValue("dry_run") ?: false
            val bind = args.boolFieldValue("bind") ?: true
            if (dryRun) {
                return@withSkillMutation obj(
                    "dry_run" to true,
                    "valid" to validation.valid,
                    "would_restore" to validation.valid,
                    "archive_id" to archiveId,
                    "target_name" to targetName,
                    "validation" to validation.toJson(),
                    "files" to restoredFiles.keys.sorted(),
                    "changed_fields" to skillChangedFields(
                        beforeFiles = null,
                        afterFiles = restoredFiles,
                        beforeValidation = null,
                        afterValidation = validation,
                        beforeEnabled = false,
                        afterEnabled = bind,
                    ),
                    "before" to null,
                )
            }
            requireValidSkill(validation)
            val saved = backend.savePackage(
                targetName = targetName,
                files = restoredFiles,
                replacing = null,
                reason = "restore_archive:$archiveId",
                recordHistory = false,
            ) ?: toolFailure("operation_failed", "Skill 归档恢复失败")
            if (bind) {
                try {
                    scope.update { settings, owner ->
                        settings.copy(
                            assistants = settings.assistants.map {
                                if (it.id == owner.id) {
                                    it.withNormalizedSkillBinding(targetName, bound = true)
                                } else {
                                    it
                                }
                            },
                        )
                    }
                } catch (error: Throwable) {
                    runCatching { backend.removeSkillDirectory(saved.skill) }
                    throw error
                }
            }
            val finalSettings = scope.readSettings()
            val finalOwner = scope.owner(finalSettings)
            val finalBound = targetName in finalOwner.normalizedSkillBindingSets().first
            val finalEnabled = targetName in finalOwner.normalizedSkillBindingSets().second
            val references = otherSkillReferences(finalSettings, finalOwner.id, targetName)
            val after = saved.skill.detailJson(
                backend = backend,
                enabled = finalBound,
                activeEnabled = finalEnabled,
                content = restoredMd,
                validation = validation,
                files = restoredFiles,
                references = references,
            )
            obj(
                "restored" to true,
                "archive_id" to archiveId,
                "bound" to finalBound,
                "enabled" to finalEnabled,
                "validation" to validation.toJson(),
                "changed_fields" to skillChangedFields(
                    beforeFiles = null,
                    afterFiles = restoredFiles,
                    beforeValidation = null,
                    afterValidation = validation,
                    beforeEnabled = false,
                    afterEnabled = finalBound,
                ),
                "before" to null,
                "after" to after,
                "skill" to after,
            )
        }
    },
    jsonTool(
        name = "skill_file_list",
        description = "分页列出当前角色已绑定 Skill 的附属文件元信息（不读取文件内容），支持按路径关键词检索。" +
            "用于大型 Skill 包（数百/数千文件）浏览与导出定位。",
        properties = mapOf(
            "name" to strField("Skill 名称"),
            "query" to strField("可选：按相对路径包含的关键词过滤"),
            "offset" to intField("分页偏移，默认 0", minimum = 0),
            "limit" to intField("每页数量 1-500，默认 100", minimum = 1, maximum = 500),
        ),
        required = listOf("name"),
    ) { args ->
        val context = requireBoundSkillContext(scope, args, backend)
        val query = args.stringField("query").orEmpty().trim()
        val offset = (args.intFieldValue("offset") ?: 0).coerceAtLeast(0)
        val limit = (args.intFieldValue("limit") ?: 100).coerceIn(1, 500)
        val all = backend.listFiles(context.skill).sortedBy { it.relativePath }
        val filtered = if (query.isEmpty()) {
            all
        } else {
            all.filter { it.relativePath.contains(query, ignoreCase = true) }
        }
        val page = filtered.drop(offset).take(limit)
        obj(
            "name" to context.skill.name,
            "revision" to context.skill.revision,
            "file_count" to all.size,
            "total_bytes" to all.sumOf { it.size },
            "matched_count" to filtered.size,
            "offset" to offset,
            "limit" to limit,
            "has_more" to (offset + page.size < filtered.size),
            "files" to page.map { entry ->
                obj(
                    "path" to entry.relativePath,
                    "size" to entry.size,
                    "is_text" to entry.isText,
                )
            },
        )
    },
    jsonTool(
        name = "skill_file_read",
        description = "按路径读取当前角色已绑定 Skill 的单个文件，支持 offset/max_bytes 分片；" +
            "文本按 UTF-8 返回，二进制按 Base64 返回。只读访问，不加载整个 Skill 包。",
        properties = mapOf(
            "name" to strField("Skill 名称"),
            "path" to strField("Skill 内相对路径"),
            "offset" to intField("起始字节偏移，默认 0", minimum = 0),
            "max_bytes" to intField("本次最多读取字节数 1-262144，默认 65536", minimum = 1, maximum = 262144),
        ),
        required = listOf("name", "path"),
    ) { args ->
        val context = requireBoundSkillContext(scope, args, backend)
        val rawPath = args.nonBlankStringField("path")
            ?: toolFailure("invalid_argument", "path 必填", "field" to "path")
        val path = runCatching { SkillPackageFiles.normalizePath(rawPath) }.getOrElse {
            toolFailure("invalid_argument", it.message ?: "path 不合法", "field" to "path")
        }
        val offset = (args.intFieldValue("offset") ?: 0).coerceAtLeast(0).toLong()
        val maxBytes = (args.intFieldValue("max_bytes") ?: 65_536).coerceIn(1, 262_144)
        val chunk = backend.readFileChunk(context.skill, path, offset, maxBytes)
            ?: toolFailure("not_found", "文件不存在：$path", "path" to path)
        val strictText = if (SkillPackageFiles.isTextPath(path)) {
            SkillPackageFiles.decodeUtf8Strict(chunk.bytes)
        } else {
            null
        }
        val isUtf8 = strictText != null || (SkillPackageFiles.isTextPath(path) && chunk.truncated)
        val content = when {
            strictText != null -> strictText
            isUtf8 -> chunk.bytes.toString(Charsets.UTF_8)
            else -> Base64.encode(chunk.bytes)
        }
        obj(
            "name" to context.skill.name,
            "revision" to context.skill.revision,
            "path" to chunk.relativePath,
            "size" to chunk.size,
            "offset" to chunk.offset,
            "next_offset" to (chunk.offset + chunk.bytes.size),
            "returned_bytes" to chunk.bytes.size,
            "truncated" to chunk.truncated,
            "encoding" to if (isUtf8) "utf8" else "base64",
            "content" to content,
        )
    },
    jsonTool(
        name = "skill_files_apply",
        description = "对当前角色已绑定的用户 Skill 原子应用多项文件变更（写入/删除），支持 dry_run 预览、" +
            "expected_revision 并发校验；修改前写入内容寻址历史快照，失败时自动回滚。" +
            "SKILL.md 变更会做完整 frontmatter 校验；内置 Skill 只读。",
        properties = mapOf(
            "name" to strField("Skill 名称"),
            "changes" to arrayField(
                "变更数组：{path, content?, encoding?: utf8|base64, delete?: bool}",
                objectField("文件变更"),
            ),
            "expected_revision" to strField("可选：当前 revision，不一致返回 code=conflict"),
            "dry_run" to boolField("仅校验并预览，默认 false"),
        ),
        required = listOf("name", "changes"),
    ) { args ->
        withSkillMutation {
            val context = requireBoundSkillContext(scope, args, backend)
            if (context.skill.builtin) toolFailure("read_only", "内置 Skill 只读，不能修改文件")
            val rawChanges = args["changes"] as? JsonArray
                ?: toolFailure("invalid_argument", "changes 必须是数组", "field" to "changes")
            if (rawChanges.isEmpty()) toolFailure("invalid_argument", "changes 不能为空", "field" to "changes")
            val expectedRevision = parseSkillExpectedRevision(args)
            if (expectedRevision != null && expectedRevision != context.skill.revision) {
                toolFailure(
                    "conflict",
                    "Skill 已在读取后发生变化，请重新读取当前 revision 后再修改",
                    "field" to "expected_revision",
                    "expected_revision" to expectedRevision,
                    "current_revision" to context.skill.revision,
                )
            }
            val fileChanges = mutableListOf<SkillFileChange>()
            val seen = mutableSetOf<String>()
            rawChanges.forEachIndexed { index, element ->
                val item = element as? JsonObject
                    ?: toolFailure("invalid_argument", "changes[$index] 必须是对象", "field" to "changes[$index]")
                val rawPath = item.nonBlankStringField("path")
                    ?: toolFailure("invalid_argument", "changes[$index].path 必填", "field" to "changes[$index].path")
                val path = runCatching { SkillPackageFiles.normalizePath(rawPath) }.getOrElse {
                    toolFailure("invalid_argument", it.message ?: "changes[$index].path 不合法")
                }
                if (!seen.add(path)) {
                    toolFailure("invalid_argument", "changes 存在重复路径：$path", "path" to path)
                }
                val delete = item.boolFieldValue("delete") ?: false
                if (delete) {
                    if (path == "SKILL.md") {
                        toolFailure("invalid_argument", "changes 不能删除 SKILL.md", "path" to path)
                    }
                    fileChanges += SkillFileChange(path = path, bytes = null, delete = true)
                } else {
                    val encoded = item.stringField("content")
                        ?: toolFailure("invalid_argument", "changes[$index].content 必填")
                    val encoding = item.stringField("encoding")?.lowercase() ?: "utf8"
                    val bytes = when (encoding) {
                        "utf8", "text" -> encoded.toByteArray(Charsets.UTF_8)
                        "base64" -> runCatching { Base64.decode(encoded) }.getOrElse {
                            toolFailure("invalid_argument", "changes[$index].content 的 Base64 无效")
                        }
                        else -> toolFailure("invalid_argument", "不支持的 encoding：$encoding")
                    }
                    fileChanges += SkillFileChange(path = path, bytes = bytes, delete = false)
                }
            }

            val entries = backend.listFiles(context.skill).associateBy { it.relativePath }
            var nextCount = entries.size
            var nextTotal = entries.values.sumOf { it.size }
            fileChanges.forEach { change ->
                val old = entries[change.path]
                if (change.delete) {
                    if (old != null) {
                        nextCount--
                        nextTotal -= old.size
                    }
                } else {
                    val size = change.bytes!!.size.toLong()
                    if (old == null) {
                        nextCount++
                        nextTotal += size
                    } else {
                        nextTotal += size - old.size
                    }
                }
            }
            if (nextCount <= 0 || "SKILL.md" !in entries && fileChanges.none { it.path == "SKILL.md" && !it.delete }) {
                toolFailure("invalid_argument", "Skill 包必须保留 SKILL.md")
            }
            val beforeContent = backend.readText(context.skill, "SKILL.md").orEmpty()
            var afterContent = beforeContent
            var validation: SkillDocumentValidation? = null
            fileChanges.firstOrNull { it.path == "SKILL.md" && !it.delete }?.let { change ->
                val content = SkillPackageFiles.decodeUtf8Strict(change.bytes!!)
                    ?: toolFailure("validation_failed", "SKILL.md 必须是有效 UTF-8 文本")
                validation = SkillDocumentValidator.inspect(content)
                if (!validation!!.valid || validation!!.name != context.skill.name) {
                    toolFailure(
                        "validation_failed",
                        validation!!.issues.firstOrNull { it.severity == SkillValidationSeverity.ERROR }?.message
                            ?: "SKILL.md 的 name 必须保持为 ${context.skill.name}",
                        "validation" to validation!!.toJson(),
                    )
                }
                afterContent = content
            }
            val dryRun = args.boolFieldValue("dry_run") ?: false
            if (dryRun) {
                return@withSkillMutation obj(
                    "dry_run" to true,
                    "applied" to false,
                    "would_apply" to true,
                    "valid" to true,
                    "name" to context.skill.name,
                    "current_revision" to context.skill.revision,
                    "expected_revision" to expectedRevision,
                    "file_count" to nextCount,
                    "total_bytes" to nextTotal,
                    "changed_files" to fileChanges.map { it.path }.sorted(),
                    "changes" to fileChanges.map { change ->
                        obj(
                            "path" to change.path,
                            "action" to when {
                                change.delete -> "delete"
                                change.path in entries -> "modify"
                                else -> "add"
                            },
                            "size" to change.bytes?.size,
                        )
                    },
                    "validation" to validation?.toJson(),
                    "diff" to if (validation != null) {
                        SkillContentDiffCalculator.diff(beforeContent, afterContent).toJson()
                    } else {
                        null
                    },
                )
            }
            val result = backend.applyFileChanges(
                skill = context.skill,
                changes = fileChanges,
                expectedRevision = expectedRevision,
                reason = "skill_files_apply",
            ) ?: toolFailure("operation_failed", "Skill 文件变更保存失败")
            val finalContent = backend.readText(result.skill, "SKILL.md").orEmpty()
            val finalValidation = SkillDocumentValidator.inspect(finalContent)
            val after = result.skill.detailJson(
                backend = backend,
                enabled = true,
                activeEnabled = context.skill.name in context.owner.normalizedSkillBindingSets().second,
                content = finalContent,
                validation = finalValidation,
                includeFileList = true,
                references = otherSkillReferences(
                    scope.readSettings(),
                    context.owner.id,
                    context.skill.name,
                ),
            )
            obj(
                "dry_run" to false,
                "applied" to true,
                "would_apply" to false,
                "name" to context.skill.name,
                "current_revision" to context.skill.revision,
                "expected_revision" to expectedRevision,
                "saved_revision" to result.beforeRevision?.revision,
                "new_revision" to result.skill.revision,
                "changed_files" to result.changedFiles,
                "validation" to finalValidation.toJson(),
                "diff" to if (validation != null) {
                    SkillContentDiffCalculator.diff(beforeContent, afterContent).toJson()
                } else {
                    null
                },
                "before" to context.skill.inventoryJson(
                    bound = true,
                    enabled = context.skill.name in context.owner.normalizedSkillBindingSets().second,
                    backend = backend,
                ),
                "after" to after,
                "skill" to after,
            )
        }
    },
)

private data class SkillContext(
    val skill: SkillMetadata,
    val settings: Settings,
    val owner: Assistant,
)

private suspend fun requireBoundSkillContext(
    scope: SelfResourceStore,
    args: JsonObject,
    backend: SkillToolBackend,
): SkillContext {
    val name = args.requireSkillName("name")
    val settings = scope.readSettings()
    val owner = scope.owner(settings)
    requireSkillBinding(owner, name)
    val skill = backend.findSkill(name)
        ?: toolFailure("not_found", "未找到 Skill 文件", "name" to name)
    return SkillContext(skill, settings, owner)
}

private fun requireSkillBinding(owner: Assistant, name: String) {
    if (!owner.hasSkillBinding(name)) toolFailure("permission_denied", "Skill 未绑定到当前角色")
}

private fun JsonObject.requireSkillName(key: String): String {
    val raw = stringField(key)
    if (raw.isNullOrBlank()) toolFailure("invalid_argument", "$key 必填", "field" to key)
    if (raw != raw.trim()) toolFailure("invalid_argument", "$key 前后不能有空白", "field" to key)
    return raw
}

private fun parseSkillExpectedRevision(args: JsonObject): String? {
    if (!args.containsKey("expected_revision") || args["expected_revision"] is JsonNull) return null
    return args.nonBlankStringField("expected_revision")
        ?: toolFailure("invalid_argument", "expected_revision 不能为空", "field" to "expected_revision")
}

private suspend fun <T> withSkillMutation(block: suspend () -> T): T =
    skillMutationMutex.withLock {
        withContext(NonCancellable) {
            block()
        }
    }

private suspend fun createSkill(
    scope: SelfResourceStore,
    backend: SkillToolBackend,
    args: JsonObject,
): JsonObject = withSkillMutation {
    createSkillLocked(scope, backend, args)
}

private suspend fun createSkillLocked(
    scope: SelfResourceStore,
    backend: SkillToolBackend,
    args: JsonObject,
): JsonObject {
    val name = args.requireSkillName("name")
    rejectExistingTarget(backend, name)
    val contentArg = args.stringField("content")
    val descriptionArg = args.stringField("description")
    val bodyArg = args.stringField("body")
    val licenseArg = args.stringField("license")
    val compatibilityArg = args.stringField("compatibility")
    val categoryArg = args.stringField("category")
    val tagsArg = args.stringListField("tags")
    val metadataArg = args.jsonMapField("metadata")
    val content = if (contentArg != null) {
        if (
            descriptionArg != null ||
            bodyArg != null ||
            licenseArg != null ||
            compatibilityArg != null ||
            categoryArg != null ||
            tagsArg != null ||
            metadataArg != null
        ) {
            toolFailure("invalid_argument", "content 不能与 description/body/元数据补丁同时使用")
        }
        contentArg
    } else {
        if (descriptionArg.isNullOrBlank()) {
            toolFailure("invalid_argument", "不提供 content 时 description 必填", "field" to "description")
        }
        val frontmatter = linkedMapOf<String, Any?>(
            "name" to name,
            "description" to descriptionArg,
        )
        licenseArg?.takeIf { it.isNotBlank() }?.let { frontmatter["license"] = it }
        compatibilityArg?.takeIf { it.isNotBlank() }?.let { frontmatter["compatibility"] = it }
        categoryArg?.takeIf { it.isNotBlank() }?.let { frontmatter["category"] = it }
        tagsArg?.map { it.trim() }?.filter(String::isNotEmpty)?.distinct()?.takeIf { it.isNotEmpty() }
            ?.let { frontmatter["tags"] = it }
        metadataArg?.takeIf { it.isNotEmpty() }?.let { frontmatter["metadata"] = it }
        SkillFrontmatterParser.compose(
            frontmatter,
            bodyArg.orEmpty(),
        )
    }
    val attachments = parseInlineFileArray(args["files"], "files", existingPaths = setOf("SKILL.md"))
    val rawFiles = linkedMapOf<String, ByteArray>().apply {
        put("SKILL.md", content.toByteArray())
        putAll(attachments)
    }
    val normalizedFiles = runCatching {
        SkillPackageFiles.normalizeAndValidate(rawFiles, limits = InlineSkillPackageLimits)
    }.getOrElse {
        toolFailure("invalid_argument", it.message ?: "Skill 包路径或大小不合法")
    }
    val validation = SkillDocumentValidator.inspect(content)
    val nameMatchesTarget = validation.name == name
    val previewValid = validation.valid && nameMatchesTarget
    val diff = SkillContentDiffCalculator.diff("", content)
    val dryRun = args.boolFieldValue("dry_run") ?: false
    val enabled = args.boolFieldValue("enabled") ?: true
    val base = obj(
        "dry_run" to dryRun,
        "name" to name,
        "valid" to previewValid,
        "document_valid" to validation.valid,
        "name_matches_target" to nameMatchesTarget,
        "validation" to validation.toJson(),
        "diff" to diff.toJson(),
        "files" to normalizedFiles.keys.sorted(),
    )
    if (dryRun) {
        val warnings = if (nameMatchesTarget) {
            emptyList<String>()
        } else {
            listOf("SKILL.md 的 name（${validation.name}）与目标名称（$name）不一致")
        }
        return JsonObject(
            base +
                ("would_create" to JsonPrimitive(previewValid)) +
                (
                    "preview" to obj(
                        "name" to validation.name,
                        "description" to validation.description,
                        "version" to validation.version,
                        "license" to validation.license,
                        "compatibility" to validation.compatibility,
                        "category" to validation.category,
                        "tags" to validation.tags,
                        "metadata" to validation.metadata,
                        "files" to normalizedFiles.keys.sorted(),
                        "content" to content,
                    )
                ) +
                ("warnings" to JsonArray(warnings.map(::JsonPrimitive))),
        )
    }
    requireValidSkill(validation)
    if (validation.name != name) {
        toolFailure(
            "validation_failed",
            "SKILL.md 的 name（${validation.name}）与目标名称（$name）不一致",
            "field" to "name",
        )
    }
    val files = normalizedFiles
    var saved: SkillPackageSaveResult? = null
    try {
        saved = backend.savePackage(
            targetName = name,
            files = files,
            replacing = null,
            reason = "create",
            recordHistory = false,
        ) ?: toolFailure("operation_failed", "Skill 保存失败")
        if (enabled) {
            scope.update { settings, owner ->
                settings.copy(
                    assistants = settings.assistants.map {
                        if (it.id == owner.id) {
                            it.withNormalizedSkillBinding(name, bound = true)
                        } else {
                            it
                        }
                    },
                )
            }
        }
    } catch (error: Throwable) {
        saved?.let { runCatching { backend.removeSkillDirectory(it.skill) } }
        throw SelfResourceToolException(
            code = "operation_failed",
            message = "Skill 更新失败，文件与绑定已回滚：${error.message ?: error.javaClass.simpleName}",
        )
    }
    val savedResult = checkNotNull(saved)
    val finalSettings = scope.readSettings()
    val finalOwner = scope.owner(finalSettings)
    val finalBound = finalOwner.hasSkillBinding(name)
    val finalEnabled = name in finalOwner.normalizedSkillBindingSets().second
    val references = otherSkillReferences(finalSettings, finalOwner.id, name)
    val after = savedResult.skill.detailJson(
        backend = backend,
        enabled = finalBound,
        activeEnabled = finalEnabled,
        content = content,
        validation = validation,
        files = files,
        references = references,
    )
    val changedFields = skillChangedFields(
        beforeFiles = null,
        afterFiles = files,
        beforeValidation = null,
        afterValidation = validation,
        beforeEnabled = false,
        afterEnabled = finalBound,
    )
    return obj(
        "dry_run" to false,
        "created" to true,
        "would_create" to false,
        "changed" to true,
        "saved" to true,
        "bound" to finalBound,
        "enabled" to finalEnabled,
        "name" to name,
        "before" to null,
        "after" to after,
        "skill" to after,
        "changed_fields" to changedFields,
        "modified_fields" to changedFields,
        "validation" to validation.toJson(),
        "diff" to diff.toJson(),
        "warnings" to if (finalBound) emptyList<String>() else listOf("enabled=false：文件已创建，但未绑定到当前角色"),
    )
}

private suspend fun updateSkill(
    scope: SelfResourceStore,
    backend: SkillToolBackend,
    args: JsonObject,
): JsonObject = withSkillMutation {
    updateSkillLocked(scope, backend, args)
}

private suspend fun updateSkillLocked(
    scope: SelfResourceStore,
    backend: SkillToolBackend,
    args: JsonObject,
): JsonObject {
    val context = requireBoundSkillContext(scope, args, backend)
    val existing = context.skill
    if (existing.builtin) {
        toolFailure("read_only", "内置 Skill 只读，不能编辑", "name" to existing.name)
    }
    val expectedRevision = parseSkillExpectedRevision(args)
    if (expectedRevision != null && expectedRevision != existing.revision) {
        toolFailure(
            "conflict",
            "Skill 已在读取后发生变化，请重新读取当前 revision 后再修改",
            "field" to "expected_revision",
            "expected_revision" to expectedRevision,
            "current_revision" to existing.revision,
        )
    }
    val beforeFiles = backend.readFiles(existing)
    val beforeContent = beforeFiles["SKILL.md"]?.toString(Charsets.UTF_8)
        ?: toolFailure("not_found", "Skill 缺少 SKILL.md")
    val newName = args.stringField("new_name")?.also {
        if (it.isBlank() || it != it.trim()) {
            toolFailure("invalid_argument", "new_name 不能为空或包含首尾空白", "field" to "new_name")
        }
    }
    val description = args.stringField("description")
    val body = args.stringField("body")
    val license = args.stringField("license")
    val compatibility = args.stringField("compatibility")
    val category = args.stringField("category")
    val tags = args.stringListField("tags")
    val metadataPatch = args.jsonMapField("metadata")
    val replaceMetadata = args.jsonMapField("replace_metadata")
    val contentOverride = args.stringField("content")
    val enabledPatch = args.boolFieldValue("enabled")
    val dryRun = args.boolFieldValue("dry_run") ?: false
    val saveRevision = args.boolFieldValue("save_revision") ?: true
    if (metadataPatch != null && replaceMetadata != null) {
        toolFailure("invalid_argument", "metadata 与 replace_metadata 不能同时使用")
    }
    if (
        contentOverride != null &&
        (
            newName != null ||
                description != null ||
                body != null ||
                license != null ||
                compatibility != null ||
                category != null ||
                tags != null ||
                metadataPatch != null ||
                replaceMetadata != null
            )
    ) {
        toolFailure(
            "invalid_argument",
            "content 为完整替换，不能与字段级补丁同时使用",
        )
    }
    if (
        newName == null &&
        description == null &&
        body == null &&
        license == null &&
        compatibility == null &&
        category == null &&
        tags == null &&
        metadataPatch == null &&
        replaceMetadata == null &&
        contentOverride == null &&
        enabledPatch == null
    ) {
        toolFailure("invalid_argument", "至少提供一个要修改的字段")
    }
    val beforeValidation = SkillDocumentValidator.inspect(beforeContent)
    val afterContent = when {
        contentOverride != null -> contentOverride
        else -> SkillDocumentEditor.patch(
            content = beforeContent,
            name = newName,
            description = description,
            body = body,
            license = license,
            compatibility = compatibility,
            category = category,
            tags = tags,
            metadataPatch = metadataPatch,
            replaceMetadata = replaceMetadata,
        )
    }
    val validation = SkillDocumentValidator.inspect(afterContent)
    val effectiveName = validation.name ?: newName ?: existing.name
    if (effectiveName != existing.name) {
        if (validation.name != effectiveName) {
            toolFailure("invalid_argument", "new_name 与 SKILL.md 中的 name 不一致")
        }
        rejectExistingTarget(backend, effectiveName)
    }
    val contentChanged = afterContent != beforeContent
    val diff = SkillContentDiffCalculator.diff(beforeContent, afterContent)
    val beforeEnabled = existing.name in context.owner.normalizedSkillBindingSets().second
    val bindingWillChange = (enabledPatch != null && enabledPatch != beforeEnabled) || effectiveName != existing.name
    val modifiedFields = buildList {
        if (effectiveName != existing.name) add("name")
        if (validation.description != beforeValidation.description) add("description")
        if (validation.body != beforeValidation.body) add("body")
        if (validation.license != beforeValidation.license) add("license")
        if (validation.compatibility != beforeValidation.compatibility) add("compatibility")
        if (validation.category != beforeValidation.category) add("category")
        if (validation.tags != beforeValidation.tags) add("tags")
        if (validation.metadata != beforeValidation.metadata) add("metadata")
        if (validation.version != beforeValidation.version) add("version")
        if (contentOverride != null && contentChanged) add("content")
        if (bindingWillChange) add("enabled")
    }
    val beforeReferences = otherSkillReferences(context.settings, context.owner.id, existing.name)
    val afterFiles = beforeFiles.toMutableMap().apply {
        put("SKILL.md", afterContent.toByteArray())
    }
    val before = existing.detailJson(
        backend = backend,
        enabled = true,
        activeEnabled = beforeEnabled,
        content = beforeContent,
        validation = beforeValidation,
        files = beforeFiles,
        references = beforeReferences,
    )
    if (dryRun) {
        val previewBound = enabledPatch != false
        val previewEnabled = when (enabledPatch) {
            true -> true
            false -> false
            null -> beforeEnabled
        }
        val previewSkill = existing.copy(
            name = effectiveName,
            description = validation.description ?: existing.description,
            version = validation.version ?: existing.version,
            license = validation.license,
            compatibility = validation.compatibility,
            category = validation.category,
            tags = validation.tags,
            metadata = validation.metadata,
            frontmatter = validation.frontmatter,
        )
        val afterPreview = previewSkill.detailJson(
            backend = backend,
            enabled = previewBound,
            activeEnabled = previewEnabled,
            content = afterContent,
            validation = validation,
            files = afterFiles,
            references = beforeReferences,
        )
        return obj(
            "dry_run" to true,
            "updated" to false,
            "changed" to (contentChanged || bindingWillChange),
            "valid" to validation.valid,
            "current_revision" to existing.revision,
            "expected_revision" to expectedRevision,
            "modified_fields" to modifiedFields,
            "changed_fields" to modifiedFields,
            "validation" to validation.toJson(),
            "diff" to diff.toJson(),
            "before" to before,
            "after_preview" to obj(
                "name" to validation.name,
                "description" to validation.description,
                "version" to validation.version,
                "license" to validation.license,
                "compatibility" to validation.compatibility,
                "category" to validation.category,
                "tags" to validation.tags,
                "metadata" to validation.metadata,
                "content" to afterContent,
                "enabled" to previewEnabled,
            ),
            "after" to afterPreview,
            "would_write" to validation.valid,
        )
    }
    requireValidSkill(validation)
    var saved: SkillPackageSaveResult? = null
    val affected = mutableListOf<JsonObject>()
    val renamed = effectiveName != existing.name
    var settings = context.settings
    var settingsApplied = false
    var renameApplied = false
    var unbindApplied = false
    var enableApplied = false
    try {
        if (contentChanged) {
            saved = backend.savePackage(
                targetName = effectiveName,
                files = afterFiles,
                replacing = existing,
                reason = "skill_update",
                recordHistory = saveRevision,
            ) ?: toolFailure("operation_failed", "Skill 保存失败")
        }
        if (renamed || enabledPatch != null) {
            settings = scope.update { current, owner ->
                var assistants = current.assistants
                if (renamed) {
                    assistants = assistants.map { assistant ->
                        val (bound, enabled) = assistant.normalizedSkillBindingSets()
                        if (existing.name in bound || existing.name in enabled) {
                            affected += assistantReference(assistant)
                            val nextBound = if (existing.name in bound) {
                                (bound - existing.name) + effectiveName
                            } else {
                                bound
                            }
                            val nextEnabled = if (existing.name in enabled) {
                                (enabled - existing.name) + effectiveName
                            } else {
                                enabled
                            }
                            assistant.copy(boundSkills = nextBound, enabledSkills = nextEnabled)
                        } else {
                            assistant
                        }
                    }
                }
                assistants = assistants.map {
                    if (it.id != owner.id) return@map it
                    when (enabledPatch) {
                        true -> it.withNormalizedSkillEnabled(effectiveName, true)
                        false -> it.withNormalizedSkillBinding(effectiveName, bound = false)
                        null -> it
                    }
                }
                current.copy(assistants = assistants)
            }
            settingsApplied = true
            renameApplied = renamed
            unbindApplied = enabledPatch == false
            enableApplied = enabledPatch == true && !beforeEnabled
        }
        if (renamed) {
            scope.syncSkillRename(
                affected.mapNotNull { reference ->
                    (reference["assistant_id"] as? JsonPrimitive)?.content?.let {
                        runCatching { Uuid.parse(it) }.getOrNull()
                    }
                },
                existing.name,
                effectiveName,
            )
        }
    } catch (error: Throwable) {
        if (error is SelfResourceToolException && error.code != "operation_failed") throw error
        if (settingsApplied) {
            runCatching {
                scope.update { current, owner ->
                    var assistants = current.assistants
                    if (renameApplied) {
                        assistants = assistants.map { assistant ->
                            val (bound, enabled) = assistant.normalizedSkillBindingSets()
                            if (effectiveName in bound || effectiveName in enabled) {
                                val nextBound = if (effectiveName in bound) {
                                    (bound - effectiveName) + existing.name
                                } else {
                                    bound
                                }
                                val nextEnabled = if (effectiveName in enabled) {
                                    (enabled - effectiveName) + existing.name
                                } else {
                                    enabled
                                }
                                assistant.copy(boundSkills = nextBound, enabledSkills = nextEnabled)
                            } else {
                                assistant
                            }
                        }
                    }
                    if (unbindApplied) {
                        assistants = assistants.map {
                            if (it.id == owner.id) {
                                it.withNormalizedSkillBinding(existing.name, bound = true)
                                    .withNormalizedSkillEnabled(existing.name, beforeEnabled)
                            } else {
                                it
                            }
                        }
                    }
                    if (enableApplied) {
                        assistants = assistants.map {
                            if (it.id == owner.id) {
                                it.withNormalizedSkillEnabled(existing.name, false)
                            } else {
                                it
                            }
                        }
                    }
                    current.copy(assistants = assistants)
                }
            }
        }
        saved?.let { savedResult ->
            runCatching {
                backend.savePackage(
                    targetName = existing.name,
                    files = beforeFiles,
                    replacing = savedResult.skill,
                    reason = "rollback:skill_update",
                    recordHistory = false,
                )
            }
        }
        throw error
    }
    val updatedSkill = saved?.skill ?: backend.findSkill(effectiveName)
        ?: existing.copy(name = effectiveName, description = validation.description.orEmpty())
    if (!settingsApplied) settings = scope.readSettings()
    val finalOwner = scope.owner(settings)
    val finalBound = finalOwner.hasSkillBinding(effectiveName)
    val finalEnabled = effectiveName in finalOwner.normalizedSkillBindingSets().second
    val references = otherSkillReferences(settings, finalOwner.id, effectiveName)
    val after = updatedSkill.detailJson(
        backend = backend,
        enabled = finalBound,
        activeEnabled = finalEnabled,
        content = afterContent,
        validation = validation,
        files = afterFiles,
        references = references,
    )
    return obj(
        "dry_run" to false,
        "updated" to (contentChanged || bindingWillChange),
        "changed" to (contentChanged || bindingWillChange),
        "current_revision" to existing.revision,
        "expected_revision" to expectedRevision,
        "new_revision" to updatedSkill.revision,
        "modified_fields" to modifiedFields,
        "changed_fields" to modifiedFields,
        "validation" to validation.toJson(),
        "diff" to diff.toJson(),
        "before" to before,
        "after" to after,
        "skill" to after,
        "renamed" to (effectiveName != existing.name),
        "saved_revision" to saved?.beforeRevision?.revision,
        "changed_files" to saved?.changedFiles.orEmpty(),
        "affected_assistants" to affected,
        "bound" to finalBound,
        "enabled" to finalEnabled,
        "files_kept" to true,
    )
}

private suspend fun importSkill(
    scope: SelfResourceStore,
    backend: SkillToolBackend,
    args: JsonObject,
): JsonObject = withSkillMutation {
    importSkillLocked(scope, backend, args)
}

private suspend fun importSkillLocked(
    scope: SelfResourceStore,
    backend: SkillToolBackend,
    args: JsonObject,
): JsonObject {
    val packageObject = args["package"] as? JsonObject
        ?: toolFailure("invalid_argument", "package 必须是对象", "field" to "package")
    val format = packageObject.stringField("format")
    if (format != null && format != SKILL_PACKAGE_FORMAT) {
        toolFailure("invalid_argument", "不支持的 Skill 包格式：$format", "field" to "package.format")
    }
    val skillMd = packageObject.stringField("skill_md")
        ?: packageObject.stringField("content")
        ?: toolFailure("invalid_argument", "package.skill_md 必填", "field" to "package.skill_md")
    val files = linkedMapOf<String, ByteArray>()
    files["SKILL.md"] = skillMd.toByteArray(Charsets.UTF_8)
    val seenPaths = mutableSetOf("SKILL.md")
    val rawFiles = packageObject["files"]
    if (rawFiles != null && rawFiles !is JsonNull) {
        val array = rawFiles as? JsonArray
            ?: toolFailure("invalid_argument", "package.files 必须是数组", "field" to "package.files")
        array.forEachIndexed { index, element ->
            val item = element as? JsonObject
                ?: toolFailure(
                    "invalid_argument",
                    "package.files[$index] 必须是对象",
                    "field" to "package.files[$index]",
                )
            val rawPath = item.nonBlankStringField("path")
                ?: toolFailure(
                    "invalid_argument",
                    "package.files[$index].path 必填",
                    "field" to "package.files[$index].path",
                )
            val path = runCatching { SkillPackageFiles.normalizePath(rawPath) }.getOrElse { error ->
                toolFailure(
                    "invalid_argument",
                    error.message ?: "package.files[$index].path 不合法",
                    "field" to "package.files[$index].path",
                )
            }
            if (!seenPaths.add(path)) {
                toolFailure(
                    "invalid_argument",
                    "Skill 包存在重复附件路径：$path",
                    "field" to "package.files[$index].path",
                    "path" to path,
                )
            }
            val encoded = item.stringField("content")
                ?: toolFailure(
                    "invalid_argument",
                    "package.files[$index].content 必填",
                    "field" to "package.files[$index].content",
                )
            val encoding = item.stringField("encoding")?.lowercase() ?: "utf8"
            val bytes = when (encoding) {
                "utf8", "text" -> encoded.toByteArray(Charsets.UTF_8)
                "base64" -> runCatching { Base64.decode(encoded) }.getOrElse {
                    toolFailure("invalid_argument", "package.files[$index] 的 Base64 内容无效")
                }
                else -> toolFailure("invalid_argument", "不支持的编码：$encoding", "field" to "package.files[$index].encoding")
            }
            files[path] = bytes
        }
    }
    return importSkillFilesLocked(
        scope = scope,
        backend = backend,
        args = args,
        rawFiles = files,
        sourceLabel = null,
        sourceKind = "inline",
        limits = InlineSkillPackageLimits,
    )
}

private suspend fun importExternalSkill(
    scope: SelfResourceStore,
    backend: SkillToolBackend,
    args: JsonObject,
    packageResult: ExternalSkillPackage,
    sourceKind: String,
): JsonObject = withSkillMutation {
    importSkillFilesLocked(
        scope = scope,
        backend = backend,
        args = args,
        rawFiles = packageResult.files,
        sourceLabel = packageResult.sourceLabel,
        sourceKind = sourceKind,
        limits = DiskSkillPackageLimits,
    )
}

private fun applySkillImportOverrides(content: String, args: JsonObject): String {
    val metadataPatch = args.jsonMapField("metadata")
    val replaceMetadata = args.jsonMapField("replace_metadata")
    if (metadataPatch != null && replaceMetadata != null) {
        toolFailure("invalid_argument", "metadata 与 replace_metadata 不能同时使用")
    }
    if (
        args.stringField("license") == null &&
        args.stringField("compatibility") == null &&
        args.stringField("category") == null &&
        args.stringListField("tags") == null &&
        metadataPatch == null &&
        replaceMetadata == null
    ) {
        return content
    }
    return runCatching {
        SkillDocumentEditor.patch(
            content = content,
            license = args.stringField("license"),
            compatibility = args.stringField("compatibility"),
            category = args.stringField("category"),
            tags = args.stringListField("tags"),
            metadataPatch = metadataPatch,
            replaceMetadata = replaceMetadata,
        )
    }.getOrElse {
        toolFailure("validation_failed", "无法把元数据覆盖应用到 SKILL.md：${it.message}")
    }
}

private suspend fun importSkillFilesLocked(
    scope: SelfResourceStore,
    backend: SkillToolBackend,
    args: JsonObject,
    rawFiles: Map<String, ByteArray>,
    sourceLabel: String?,
    sourceKind: String,
    limits: SkillPackageLimits,
): JsonObject {
    val suppliedSkillMd = rawFiles["SKILL.md"]?.toString(Charsets.UTF_8)
        ?: toolFailure("invalid_argument", "Skill 包缺少 SKILL.md")
    val patchedSkillMd = applySkillImportOverrides(suppliedSkillMd, args)
    val files = rawFiles.toMutableMap().apply {
        put("SKILL.md", patchedSkillMd.toByteArray(Charsets.UTF_8))
    }
    val normalized = runCatching {
        SkillPackageFiles.normalizeAndValidate(files, limits = limits)
    }.getOrElse {
        toolFailure("invalid_argument", it.message ?: "Skill 包路径或大小不合法")
    }
    val providedName = (args["package"] as? JsonObject)?.stringField("name")
    val inspection = SkillDocumentValidator.inspect(patchedSkillMd)
    val targetName = args.nonBlankStringField("target_name")
        ?: inspection.name
        ?: providedName?.takeIf { it.isNotBlank() }
        ?: toolFailure("invalid_argument", "无法确定目标 Skill 名称")
    if (targetName != targetName.trim() || targetName.contains('/') || targetName.contains('\\')) {
        toolFailure("invalid_argument", "target_name 不合法", "field" to "target_name")
    }
    val contentWithName = if (inspection.name != targetName && inspection.frontmatter.isNotEmpty()) {
        SkillDocumentEditor.patch(patchedSkillMd, name = targetName)
    } else {
        patchedSkillMd
    }
    val filesWithName = normalized.toMutableMap().apply {
        put("SKILL.md", contentWithName.toByteArray())
    }
    val validation = SkillDocumentValidator.inspect(contentWithName)
    val dryRun = args.boolFieldValue("dry_run") ?: false
    val overwrite = args.boolFieldValue("overwrite") ?: false
    val bind = args.boolFieldValue("bind") ?: true
    val settings = scope.readSettings()
    val owner = scope.owner(settings)
    val existing = backend.findSkill(targetName)
    if (existing != null) {
        if (!overwrite) {
            toolFailure("already_exists", "同名 Skill 已存在；如需覆盖请传 overwrite=true", "name" to targetName)
        }
        if (!existing.builtin) {
            if (!owner.hasSkillBinding(targetName)) {
                toolFailure("permission_denied", "同名未绑定 Skill 不在本工具作用域内")
            }
        }
    }
    val previousFiles = existing?.let { skill ->
        runCatching { backend.readFiles(skill) }.getOrDefault(emptyMap())
    }.orEmpty()
    val currentContent = previousFiles["SKILL.md"]?.toString(Charsets.UTF_8).orEmpty()
    val beforeValidation = currentContent.takeIf { it.isNotEmpty() }?.let(SkillDocumentValidator::inspect)
    val beforeBound = owner.hasSkillBinding(targetName)
    val beforeEnabled = targetName in owner.normalizedSkillBindingSets().second
    val beforeReferences = otherSkillReferences(settings, owner.id, targetName)
    val before = existing?.detailJson(
        backend = backend,
        enabled = beforeBound,
        activeEnabled = beforeEnabled,
        content = currentContent.takeIf { it.isNotEmpty() },
        validation = beforeValidation,
        files = previousFiles,
        references = beforeReferences,
    )
    val diff = SkillContentDiffCalculator.diff(currentContent, contentWithName)
    if (dryRun) {
        val previewBound = if (bind) true else beforeBound
        val previewEnabled = if (bind && !beforeBound) true else beforeEnabled
        val previewChanged = skillChangedFields(
            beforeFiles = existing?.let { previousFiles },
            afterFiles = filesWithName,
            beforeValidation = beforeValidation,
            afterValidation = validation,
            beforeEnabled = beforeEnabled,
            afterEnabled = previewEnabled,
        )
        val previewSkill = existing?.copy(
            description = validation.description ?: existing.description,
            version = validation.version ?: existing.version,
            license = validation.license,
            compatibility = validation.compatibility,
            category = validation.category,
            tags = validation.tags,
            metadata = validation.metadata,
            frontmatter = validation.frontmatter,
        )
        return obj(
            "dry_run" to true,
            "imported" to false,
            "source" to sourceLabel,
            "source_kind" to sourceKind,
            "valid" to validation.valid,
            "would_import" to validation.valid,
            "target_name" to targetName,
            "would_overwrite" to (existing != null),
            "requested_bind" to bind,
            "bound_preview" to previewBound,
            "changed_fields" to previewChanged,
            "modified_fields" to previewChanged,
            "validation" to validation.toJson(),
            "diff" to diff.toJson(),
            "files" to filesWithName.keys.sorted(),
            "before" to before,
            "after_preview" to previewSkill?.detailJson(
                backend = backend,
                enabled = previewBound,
                activeEnabled = previewEnabled,
                content = contentWithName,
                validation = validation,
                files = filesWithName,
                references = beforeReferences,
            ),
        )
    }
    requireValidSkill(validation)
    val replacing = existing?.takeUnless { it.builtin }
    var saved: SkillPackageSaveResult? = null
    var settingsChanged = false
    try {
        saved = if (sourceLabel != null) {
            backend.saveImportedPackage(
                targetName = targetName,
                files = filesWithName,
                replacing = replacing,
                reason = if (replacing == null) "import" else "import_overwrite",
                recordHistory = replacing != null,
                sourceLabel = sourceLabel,
            )
        } else {
            backend.savePackage(
                targetName = targetName,
                files = filesWithName,
                replacing = replacing,
                reason = if (replacing == null) "import" else "import_overwrite",
                recordHistory = replacing != null,
            )
        } ?: toolFailure("operation_failed", "Skill 导入失败")
        // bind=false 不新增绑定，也不擅自解绑已有绑定；返回体报告最终实际状态。
        if (bind) {
            scope.update { current, currentOwner ->
                if (currentOwner.hasSkillBinding(targetName)) {
                    current
                } else {
                    current.copy(
                        assistants = current.assistants.map {
                            if (it.id == currentOwner.id) {
                                it.withNormalizedSkillBinding(targetName, bound = true)
                            } else {
                                it
                            }
                        },
                    )
                }
            }
            settingsChanged = true
        }
    } catch (error: Throwable) {
        val savedResult = saved
        if (savedResult != null) {
            runCatching {
                if (replacing != null) {
                    backend.savePackage(
                        targetName = targetName,
                        files = previousFiles,
                        replacing = savedResult.skill,
                        reason = "rollback:import",
                        recordHistory = false,
                    )
                } else {
                    backend.removeSkillDirectory(savedResult.skill)
                }
            }
        }
        throw error
    }
    val savedResult = checkNotNull(saved)
    val finalSettings = if (settingsChanged) scope.readSettings() else settings
    val finalOwner = scope.owner(finalSettings)
    val finalBound = finalOwner.hasSkillBinding(targetName)
    val finalEnabled = targetName in finalOwner.normalizedSkillBindingSets().second
    val actualFiles = runCatching { backend.readFiles(savedResult.skill) }.getOrNull()
        ?.takeIf { it.isNotEmpty() }
        ?: filesWithName
    val actualContent = actualFiles["SKILL.md"]?.toString(Charsets.UTF_8) ?: contentWithName
    val actualValidation = SkillDocumentValidator.inspect(actualContent)
    val references = otherSkillReferences(finalSettings, finalOwner.id, targetName)
    val after = savedResult.skill.detailJson(
        backend = backend,
        enabled = finalBound,
        activeEnabled = finalEnabled,
        content = actualContent,
        validation = actualValidation,
        files = actualFiles,
        references = references,
    )
    val changedFields = skillChangedFields(
        beforeFiles = existing?.let { previousFiles },
        afterFiles = actualFiles,
        beforeValidation = beforeValidation,
        afterValidation = actualValidation,
        beforeEnabled = if (existing != null) beforeEnabled else false,
        afterEnabled = finalEnabled,
    )
    return obj(
        "dry_run" to false,
        "imported" to true,
        "source" to sourceLabel,
        "source_kind" to sourceKind,
        "overwrote" to (existing != null),
        "overwrote_builtin_shadow" to (existing?.builtin == true),
        "name" to targetName,
        "requested_bind" to bind,
        "bound" to finalBound,
        "enabled" to finalEnabled,
        "changed_fields" to changedFields,
        "modified_fields" to changedFields,
        "validation" to actualValidation.toJson(),
        "diff" to diff.toJson(),
        "changed_files" to savedResult.changedFiles,
        "saved_revision" to savedResult.beforeRevision?.revision,
        "before" to before,
        "after" to after,
        "skill" to after,
    )
}

private fun rejectExistingTarget(backend: SkillToolBackend, name: String) {
    if (backend.findSkill(name) != null || backend.userDirectoryExists(name)) {
        toolFailure("already_exists", "同名 Skill 已存在", "name" to name)
    }
}

private fun requireValidSkill(validation: SkillDocumentValidation) {
    if (!validation.valid) {
        toolFailure(
            "validation_failed",
            validation.issues.firstOrNull { it.severity == SkillValidationSeverity.ERROR }?.message
                ?: "SKILL.md 校验失败",
            "issues" to validation.issues.map { it.toJson() },
            "validation" to validation.toJson(),
        )
    }
}

private fun otherSkillReferences(
    settings: Settings,
    ownerId: Uuid,
    skillName: String,
): List<JsonObject> = settings.assistants
    .filter { it.id != ownerId && it.hasSkillBinding(skillName) }
    .map(::assistantReference)

private fun SkillMetadata.inventoryJson(
    bound: Boolean,
    enabled: Boolean = bound,
    backend: SkillToolBackend,
    references: List<JsonObject> = emptyList(),
): JsonObject {
    val fileEntries = runCatching { backend.listFiles(this) }.getOrDefault(emptyList())
    val content = runCatching { backend.readText(this, "SKILL.md") }.getOrNull().orEmpty()
    val validation = content.takeIf { it.isNotEmpty() }?.let(SkillDocumentValidator::inspect)
    return buildJsonObject {
        put("name", name)
        put("description", description)
        put("enabled", enabled)
        put("bound", bound)
        put("source", if (builtin) "builtin" else "user")
        put("builtin", builtin)
        put("shared", references.isNotEmpty())
        put("version", version)
        put("revision", revision)
        put("package_digest", packageDigest.takeIf { it.isNotBlank() })
        put("license", license)
        put("category", category)
        put("tags", JsonArray(tags.map(::JsonPrimitive)))
        put("metadata", metadata.toJsonElementValue())
        put("origin", origin)
        put("source", source)
        put("imported_at", importedAt.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it).toString() })
        put("imported_at_ms", importedAt.takeIf { it > 0 })
        put("prompt_description", promptDescription)
        put("default_enabled_for_default_assistant", defaultEnabledForDefaultAssistant)
        put("updated_at", updatedAt.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it).toString() })
        put("updated_at_ms", updatedAt.takeIf { it > 0 })
        put("editable", !builtin)
        put("deletable", !builtin && references.isEmpty())
        put("referenced_by", JsonArray(references))
        put("copyable", true)
        put("compatibility", compatibility)
        put("file_count", fileEntries.size.coerceAtLeast(fileCount))
        put("total_bytes", fileEntries.sumOf { it.size }.coerceAtLeast(totalBytes))
        put("content_hash", content.takeIf { it.isNotEmpty() }?.let { sha256Hex(it.toByteArray()).take(12) })
        put("valid", validation?.valid ?: false)
    }
}

private fun SkillMetadata.detailJson(
    backend: SkillToolBackend,
    enabled: Boolean,
    activeEnabled: Boolean = enabled,
    content: String? = null,
    validation: SkillDocumentValidation? = null,
    files: Map<String, ByteArray>? = null,
    includeFileList: Boolean = false,
    contentLength: Int? = null,
    references: List<JsonObject> = emptyList(),
): JsonObject {
    val actualContent = content ?: runCatching { backend.readText(this, "SKILL.md") }.getOrNull()
    val actualValidation = validation ?: actualContent?.let(SkillDocumentValidator::inspect)
    val history = runCatching { backend.listHistory(name, 20) }.getOrDefault(emptyList())
    return buildJsonObject {
        inventoryJson(
            bound = enabled,
            enabled = activeEnabled,
            backend = backend,
            references = references,
        ).forEach { (key, value) -> put(key, value) }
        put("history_count", history.size)
        if (actualContent != null) {
            put("content", actualContent)
            put("content_length", contentLength ?: actualContent.length)
            put("body", SkillFrontmatterParser.extractBody(actualContent))
        } else if (contentLength != null) {
            put("content_length", contentLength)
        }
        if (actualValidation != null) put("validation", actualValidation.toJson())
        if (files != null) {
            put(
                "files",
                JsonArray(
                    files.toSortedMap().map { (path, bytes) ->
                        obj(
                            "path" to path,
                            "size" to bytes.size,
                            "is_text" to SkillPackageFiles.isTextPath(path),
                        )
                    },
                ),
            )
        } else if (includeFileList) {
            val fileEntries = runCatching { backend.listFiles(this@detailJson) }.getOrDefault(emptyList())
            put(
                "files",
                JsonArray(
                    fileEntries.sortedBy { it.relativePath }.map { entry ->
                        obj(
                            "path" to entry.relativePath,
                            "size" to entry.size,
                            "is_text" to entry.isText,
                        )
                    },
                ),
            )
        }
    }
}

private fun SkillMetadata.buildSkillPackageJson(
    files: Map<String, ByteArray>,
    includeFiles: Boolean = true,
): JsonObject {
    val skillMd = files["SKILL.md"]?.toString(Charsets.UTF_8)
        ?: toolFailure("not_found", "Skill 缺少 SKILL.md")
    val attachmentArray = if (!includeFiles) {
        emptyList()
    } else {
        files.filterKeys { it != "SKILL.md" }.toSortedMap().map { (path, bytes) ->
            val text = bytes.toString(Charsets.UTF_8)
            val isText = SkillPackageFiles.isTextPath(path) &&
                text.toByteArray(Charsets.UTF_8).contentEquals(bytes)
            obj(
                "path" to path,
                "size" to bytes.size,
                "encoding" to if (isText) "utf8" else "base64",
                "content" to if (isText) text else Base64.encode(bytes),
            )
        }
    }
    return obj(
        "format" to SKILL_PACKAGE_FORMAT,
        "name" to name,
        "description" to description,
        "version" to version,
        "license" to license,
        "compatibility" to compatibility,
        "category" to category,
        "tags" to tags,
        "metadata" to metadata.mapValues { it.value.toJsonFriendly() },
        "revision" to revision,
        "package_digest" to packageDigest.takeIf { it.isNotBlank() },
        "skill_md" to skillMd,
        "files" to attachmentArray,
    )
}

private fun SkillMetadata.importableSnapshotJson(
    backend: SkillToolBackend,
    bound: Boolean,
    files: Map<String, ByteArray>,
    references: List<JsonObject>,
): JsonObject {
    val content = files["SKILL.md"]?.toString(Charsets.UTF_8)
        ?: toolFailure("not_found", "Skill 缺少 SKILL.md", "name" to name)
    val validation = SkillDocumentValidator.inspect(content)
    val detail = detailJson(
        backend = backend,
        enabled = bound,
        content = content,
        validation = validation,
        files = files,
        contentLength = content.length,
        references = references,
    )
    // detail 的 files 只列路径和大小；包字段中的 files 含完整内容，覆盖后可直接交给 skill_import。
    return JsonObject(detail + buildSkillPackageJson(files, includeFiles = true))
}

private fun skillChangedFields(
    beforeFiles: Map<String, ByteArray>?,
    afterFiles: Map<String, ByteArray>?,
    beforeValidation: SkillDocumentValidation?,
    afterValidation: SkillDocumentValidation?,
    beforeEnabled: Boolean,
    afterEnabled: Boolean,
): List<String> {
    val changed = linkedSetOf<String>()
    if (beforeFiles == null) {
        if (afterValidation?.name != null) changed += "name"
        if (!afterValidation?.description.isNullOrEmpty()) changed += "description"
        if (!afterValidation?.license.isNullOrEmpty()) changed += "license"
        if (!afterValidation?.compatibility.isNullOrEmpty()) changed += "compatibility"
        if (!afterValidation?.category.isNullOrEmpty()) changed += "category"
        if (!afterValidation?.tags.isNullOrEmpty()) changed += "tags"
        if (!afterValidation?.metadata.isNullOrEmpty()) changed += "metadata"
        if (!afterValidation?.body.isNullOrEmpty()) changed += "body"
        if (afterFiles != null) {
            changed += "content"
            if (afterFiles.keys.any { it != "SKILL.md" }) changed += "files"
        }
    } else {
        if (beforeValidation?.name != afterValidation?.name) changed += "name"
        if (beforeValidation?.description != afterValidation?.description) changed += "description"
        if (beforeValidation?.license != afterValidation?.license) changed += "license"
        if (beforeValidation?.compatibility != afterValidation?.compatibility) changed += "compatibility"
        if (beforeValidation?.category != afterValidation?.category) changed += "category"
        if (beforeValidation?.tags != afterValidation?.tags) changed += "tags"
        if (beforeValidation?.metadata != afterValidation?.metadata) changed += "metadata"
        if (beforeValidation?.body != afterValidation?.body) changed += "body"
        val beforeMd = beforeFiles["SKILL.md"]
        val afterMd = afterFiles?.get("SKILL.md")
        if (beforeMd == null || afterMd == null || !beforeMd.contentEquals(afterMd)) {
            changed += "content"
        }
        val beforeAttachments = beforeFiles.filterKeys { it != "SKILL.md" }
        val afterAttachments = afterFiles.orEmpty().filterKeys { it != "SKILL.md" }
        val attachmentChanged = (beforeAttachments.keys + afterAttachments.keys).any { path ->
            val old = beforeAttachments[path]
            val new = afterAttachments[path]
            old == null || new == null || !old.contentEquals(new)
        }
        if (attachmentChanged) changed += "files"
    }
    if (beforeEnabled != afterEnabled) changed += "enabled"
    return changed.toList()
}

private fun SkillDocumentValidation.toJson(): JsonObject = obj(
    "valid" to valid,
    "name" to name,
    "description" to description,
    "version" to version,
    "license" to license,
    "compatibility" to compatibility,
    "category" to category,
    "tags" to tags,
    "metadata" to metadata.mapValues { it.value.toJsonFriendly() },
    "frontmatter" to frontmatter.mapValues { it.value.toJsonFriendly() },
    "frontmatter_lines" to frontmatterLines.mapValues { it.value },
    "issues" to issues.map { issue ->
        obj(
            "severity" to issue.severity.name.lowercase(),
            "code" to issue.code,
            "field" to issue.field,
            "line" to issue.line,
            "column" to issue.column,
            "message" to issue.message,
        )
    },
    "error_count" to issues.count { it.severity == SkillValidationSeverity.ERROR },
    "warning_count" to issues.count { it.severity == SkillValidationSeverity.WARNING },
)

private fun SkillValidationIssue.toJson(): JsonObject = obj(
    "severity" to severity.name.lowercase(),
    "code" to code,
    "field" to field,
    "line" to line,
    "column" to column,
    "message" to message,
)

private fun Any?.toJsonFriendly(): Any? = when (this) {
    null, is String, is Number, is Boolean -> this
    is Map<*, *> -> mapValues { it.value.toJsonFriendly() }
    is Iterable<*> -> map { it.toJsonFriendly() }
    else -> toString()
}

private fun Any?.toJsonElementValue(): JsonElement = when (this) {
    null -> JsonNull
    is JsonElement -> this
    is String -> JsonPrimitive(this)
    is Boolean -> JsonPrimitive(this)
    is Number -> {
        val double = toDouble()
        if (double.isFinite()) JsonPrimitive(this) else JsonNull
    }
    is Map<*, *> -> JsonObject(entries.associate { (key, value) -> key.toString() to value.toJsonElementValue() })
    is Iterable<*> -> JsonArray(map { it.toJsonElementValue() })
    is Array<*> -> JsonArray(map { it.toJsonElementValue() })
    else -> JsonPrimitive(toString())
}

private fun SkillContentDiff.toJson(): JsonObject {
    val text = unifiedDiff.take(MAX_SKILL_PATCH_REPORT_CHARS)
    return obj(
        "changed" to changed,
        "added_lines" to addedLines,
        "removed_lines" to removedLines,
        "unified_diff" to text,
        "truncated" to (unifiedDiff.length > MAX_SKILL_PATCH_REPORT_CHARS),
    )
}

private fun SkillRevisionRecord.toJson(): JsonObject = obj(
    "revision" to revision,
    "skill_name" to skill_name,
    "created_at" to Instant.ofEpochMilli(created_at).toString(),
    "created_at_ms" to created_at,
    "reason" to reason,
    "version" to version,
    "revision_hash" to revision_hash,
    "package_digest" to package_digest,
)

private fun SkillArchiveRecord.toJson(): JsonObject = obj(
    "archive_id" to id,
    "name" to skill_name,
    "description" to description,
    "version" to version,
    "archived_at" to Instant.ofEpochMilli(archived_at).toString(),
    "archived_at_ms" to archived_at,
    "reason" to reason,
    "bound_assistant_ids" to bound_assistant_ids,
    "package_digest" to package_digest,
    "recoverable" to true,
)

private fun JsonObject.jsonMapField(key: String): Map<String, Any?>? {
    if (!containsKey(key) || get(key) is JsonNull) return null
    val value = get(key) as? JsonObject
        ?: toolFailure("invalid_argument", "字段 $key 必须是对象", "field" to key)
    return value.mapValues { it.value.jsonToMetadata() }
}

private fun JsonElement.jsonToMetadata(): Any? = when (this) {
    is JsonNull -> null
    is JsonObject -> mapValues { it.value.jsonToMetadata() }
    is JsonArray -> map { it.jsonToMetadata() }
    is JsonPrimitive -> when {
        isString -> content
        booleanOrNull != null -> booleanOrNull
        longOrNull != null -> longOrNull
        doubleOrNull != null -> doubleOrNull
        else -> content
    }
}

private fun parseInlineFileArray(
    raw: JsonElement?,
    fieldPrefix: String,
    existingPaths: Set<String> = emptySet(),
): LinkedHashMap<String, ByteArray> {
    if (raw == null || raw is JsonNull) return linkedMapOf()
    val array = raw as? JsonArray
        ?: toolFailure("invalid_argument", "字段 $fieldPrefix 必须是数组", "field" to fieldPrefix)
    val result = linkedMapOf<String, ByteArray>()
    val seen = existingPaths.toMutableSet()
    array.forEachIndexed { index, element ->
        val item = element as? JsonObject
            ?: toolFailure("invalid_argument", "$fieldPrefix[$index] 必须是对象", "field" to "$fieldPrefix[$index]")
        val rawPath = item.nonBlankStringField("path")
            ?: toolFailure(
                "invalid_argument",
                "$fieldPrefix[$index].path 必填",
                "field" to "$fieldPrefix[$index].path",
            )
        val path = runCatching { SkillPackageFiles.normalizePath(rawPath) }.getOrElse { error ->
            toolFailure(
                "invalid_argument",
                error.message ?: "$fieldPrefix[$index].path 不合法",
                "field" to "$fieldPrefix[$index].path",
            )
        }
        if (!seen.add(path)) {
            toolFailure(
                "invalid_argument",
                "Skill 包存在重复附件路径：$path",
                "field" to "$fieldPrefix[$index].path",
                "path" to path,
            )
        }
        val encoded = item.stringField("content")
            ?: toolFailure(
                "invalid_argument",
                "$fieldPrefix[$index].content 必填",
                "field" to "$fieldPrefix[$index].content",
            )
        val encoding = item.stringField("encoding")?.lowercase() ?: "utf8"
        val bytes = when (encoding) {
            "utf8", "text" -> encoded.toByteArray(Charsets.UTF_8)
            "base64" -> runCatching { Base64.decode(encoded) }.getOrElse {
                toolFailure("invalid_argument", "$fieldPrefix[$index] 的 Base64 内容无效")
            }
            else -> toolFailure(
                "invalid_argument",
                "不支持的编码：$encoding",
                "field" to "$fieldPrefix[$index].encoding",
            )
        }
        result[path] = bytes
    }
    return result
}

private data class ProfileValidationResult(
    val issues: List<SkillValidationIssue>,
    val checks: List<JsonObject>,
    val notes: List<String>,
)

private fun validateSkillProfile(
    profile: String,
    content: String,
    validation: SkillDocumentValidation,
): ProfileValidationResult {
    val issues = mutableListOf<SkillValidationIssue>()
    val checks = mutableListOf<JsonObject>()
    val notes = mutableListOf<String>()

    fun check(id: String, passed: Boolean, detail: String, warning: Boolean = false) {
        checks += obj(
            "id" to id,
            "status" to when {
                passed -> "passed"
                warning -> "warning"
                else -> "failed"
            },
            "detail" to detail,
        )
    }

    if (profile == "default" || profile == "agent-skills") {
        check("frontmatter", validation.frontmatter.isNotEmpty(), "frontmatter 可解析且为 YAML 映射")
        check(
            "required_fields",
            validation.name != null && validation.description != null,
            "name / description 必需字段",
        )
        check(
            "description_limit",
            validation.description == null || validation.description.length <= SkillValidator.MAX_DESCRIPTION_LENGTH,
            "description 建议不超过 ${SkillValidator.MAX_DESCRIPTION_LENGTH} 字符",
            warning = true,
        )
        check(
            "metadata_limits",
            validation.issues.none { it.code.startsWith("metadata_") },
            "metadata 深度、节点数与大小限制",
        )
        return ProfileValidationResult(issues, checks, notes)
    }

    val profilePrefix = "profile_luzzy_"
    val kebab = Regex("^[a-z0-9]+(?:-[a-z0-9]+)*$")
    val name = validation.name.orEmpty()
    val nameKebab = kebab.matches(name)
    if (!nameKebab) {
        issues += SkillValidationIssue(
            severity = SkillValidationSeverity.ERROR,
            code = "${profilePrefix}name_not_kebab",
            field = "name",
            line = validation.frontmatterLines["name"],
            message = "luzzy-distill profile 要求 name 使用 kebab-case",
        )
    }
    check("name_kebab_case", nameKebab, "name 使用 kebab-case")

    val lines = content.split('\n').map { it.removeSuffix("\r") }
    var inFence = false
    var fenceStart = 0
    var fenceChar = ""
    val absWin = Regex("""(?<![A-Za-z0-9_])[A-Za-z]:[\\/][A-Za-z0-9_.\-]""")
    val absPosix = Regex("""(?<![\w.`])/(?:home|Users|root|mnt|media|opt|var|srv)/""")
    val absUnc = Regex("""\\\\[A-Za-z0-9._-]+\\[A-Za-z0-9_$-]+""")
    val urlToken = Regex("""https?://[^\s>)\]]+""")
    val quotedSpan = Regex("""`[^`]*`|"[^"]*"|「[^」]*」|『[^』]*』|“[^”]*”""")
    val secretPatterns = listOf(
        Regex("""gh[pousr]_[A-Za-z0-9]{20,}""") to "GitHub token",
        Regex("""sk-[A-Za-z0-9]{20,}""") to "API key",
        Regex("""AKIA[0-9A-Z]{16}""") to "AWS access key",
        Regex("""-----BEGIN (?:RSA |EC |OPENSSH |PGP )?PRIVATE KEY-----""") to "private key",
    )
    var absolutePathViolations = 0
    var secretViolations = 0
    lines.forEachIndexed { index, line ->
        val trimmed = line.trim()
        val fence = when {
            trimmed.startsWith("```") -> "```"
            trimmed.startsWith("~~~") -> "~~~"
            else -> null
        }
        if (fence != null) {
            if (!inFence) {
                inFence = true
                fenceStart = index + 1
                fenceChar = fence
            } else if (fence == fenceChar) {
                inFence = false
                fenceStart = 0
            }
            return@forEachIndexed
        }
        if (inFence) return@forEachIndexed
        val sanitizedForPath = quotedSpan.replace(urlToken.replace(line, " "), "")
        val pathLabel = when {
            absWin.containsMatchIn(sanitizedForPath) -> "Windows 绝对路径"
            absPosix.containsMatchIn(sanitizedForPath) -> "POSIX 绝对路径"
            absUnc.containsMatchIn(sanitizedForPath) -> "UNC 路径"
            else -> null
        }
        if (pathLabel != null) {
            absolutePathViolations++
            issues += SkillValidationIssue(
                severity = SkillValidationSeverity.ERROR,
                code = "${profilePrefix}absolute_path",
                field = null,
                line = index + 1,
                message = "luzzy-distill profile 检测到$pathLabel",
            )
        }
        secretPatterns.firstOrNull { (pattern, _) -> pattern.containsMatchIn(line) }?.let { (_, label) ->
            secretViolations++
            issues += SkillValidationIssue(
                severity = SkillValidationSeverity.ERROR,
                code = "${profilePrefix}possible_secret",
                field = null,
                line = index + 1,
                message = "luzzy-distill profile 检测到可能的 $label",
            )
        }
    }
    if (inFence) {
        issues += SkillValidationIssue(
            severity = SkillValidationSeverity.ERROR,
            code = "${profilePrefix}unclosed_code_fence",
            field = null,
            line = fenceStart.takeIf { it > 0 },
            message = "luzzy-distill profile 检测到未闭合的代码围栏",
        )
    }
    check("balanced_code_fences", !inFence, "Markdown 代码围栏闭合")
    check("no_absolute_paths", absolutePathViolations == 0, "正文不含明显绝对路径")
    check("no_secret_patterns", secretViolations == 0, "正文不含凭据模式")

    val prerequisitePresent = lines.take(120).any { Regex("""^##\s*前置条件""").containsMatchIn(it.trim()) }
    if (!prerequisitePresent) {
        issues += SkillValidationIssue(
            severity = SkillValidationSeverity.WARNING,
            code = "${profilePrefix}missing_prerequisites_section",
            field = null,
            line = 1,
            message = "建议在开头 120 行内提供“## 前置条件”章节",
        )
    }
    check("prerequisites_section", prerequisitePresent, "前置条件章节", warning = true)

    notes += "原生校验覆盖 name kebab-case、代码围栏、绝对路径、凭据模式与前置条件章节。"
    notes += "scripts/*.py 与上游 Python 检查器未在 Android 内执行，python_scripts_run=false（NOT_RUN）。"
    return ProfileValidationResult(issues, checks, notes)
}
