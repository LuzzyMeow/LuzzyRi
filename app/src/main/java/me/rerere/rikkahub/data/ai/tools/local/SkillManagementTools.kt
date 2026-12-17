package me.rerere.rikkahub.data.ai.tools.local

import java.time.Instant
import kotlin.io.encoding.Base64
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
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
import me.rerere.rikkahub.data.skills.SkillFrontmatterParser
import me.rerere.rikkahub.data.skills.SkillManager
import me.rerere.rikkahub.data.skills.SkillMetadata
import me.rerere.rikkahub.data.skills.SkillPackageFiles
import me.rerere.rikkahub.data.skills.SkillPackageSaveResult
import me.rerere.rikkahub.data.skills.SkillRevisionRecord
import me.rerere.rikkahub.data.skills.SkillValidationIssue
import me.rerere.rikkahub.data.skills.SkillValidationSeverity
import me.rerere.rikkahub.data.skills.SkillValidator
import me.rerere.rikkahub.data.skills.sha256Hex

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
}

internal class ManagerSkillToolBackend(
    private val manager: SkillManager,
) : SkillToolBackend {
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
        val bound = all.filter { it.name in owner.enabledSkills }
        val orphaned = owner.enabledSkills.filter { it !in installedNames }.sorted()
        obj(
            "skills" to bound.map {
                it.inventoryJson(
                    bound = true,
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
            "正文、校验结果、附属文件列表和版本历史数量。",
        properties = mapOf(
            "name" to strField("Skill 名称"),
            "include_content" to boolField("是否返回完整 SKILL.md，默认 true"),
            "include_files" to boolField("是否返回附属文件清单，默认 false"),
        ),
        required = listOf("name"),
    ) { args ->
        val context = requireBoundSkillContext(scope, args, backend)
        val files = backend.readFiles(context.skill)
        val content = files["SKILL.md"]?.toString(Charsets.UTF_8)
            ?: toolFailure("not_found", "Skill 缺少 SKILL.md")
        val validation = SkillDocumentValidator.inspect(content)
        val includeContent = args.boolFieldValue("include_content") ?: true
        val includeFiles = args.boolFieldValue("include_files") ?: false
        obj(
            "skill" to context.skill.detailJson(
                backend = backend,
                enabled = true,
                content = if (includeContent) content else null,
                validation = validation,
                files = if (includeFiles) files else null,
                contentLength = content.length,
                references = otherSkillReferences(context.settings, context.owner.id, context.skill.name),
            ),
        )
    },
    jsonTool(
        name = "skill_create",
        description = "新建用户 Skill 并默认绑定到当前角色。可直接给完整 SKILL.md，或给 description/body " +
            "由工具组合 frontmatter。保存前校验 frontmatter 与字段格式；dry_run=true 只返回预览。",
        properties = mapOf(
            "name" to strField("Skill 名称（将写入 frontmatter name 与目录名）"),
            "description" to strField("Skill 描述；不传 content 时必填"),
            "body" to strField("Markdown 正文；不传 content 时可选"),
            "content" to strField("完整 SKILL.md 内容；提供后不再组合 description/body"),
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
            "完整 content、enabled。未传字段不变；content 与 description/body/new_name 互斥。" +
            "每次内容变更前归档版本；expected_revision 与当前修订不一致时返回 code=conflict。" +
            "dry_run=true 返回统一 diff 与校验结果。内置 Skill 只读。",
        properties = mapOf(
            "name" to strField("现有 Skill 名称"),
            "new_name" to strField("新的 Skill 名称（修改 frontmatter name 并同步绑定引用）"),
            "description" to strField("新的 description"),
            "body" to strField("新的 Markdown 正文，保留 frontmatter"),
            "content" to strField("新的完整 SKILL.md（与 description/body/new_name 互斥）"),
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
        description = "兼容接口。当前版本的 Skill 没有独立的停用字段：绑定即启用。" +
            "enabled=false 等同于解绑并保留文件；enabled=true 对已绑定 Skill 是幂等确认。" +
            "未绑定 Skill 不在本工具权限范围内。",
        properties = mapOf(
            "name" to strField("Skill 名称"),
            "enabled" to boolField("true 保持绑定；false 解绑"),
            "dry_run" to boolField("仅预览，默认 false"),
        ),
        required = listOf("name", "enabled"),
    ) { args ->
        val context = requireBoundSkillContext(scope, args, backend)
        val enabled = args.boolFieldValue("enabled")
            ?: toolFailure("invalid_argument", "enabled 必填", "field" to "enabled")
        val dryRun = args.boolFieldValue("dry_run") ?: false
        if (enabled) {
            obj(
                "dry_run" to dryRun,
                "before_enabled" to true,
                "enabled" to true,
                "bound" to true,
                "changed" to false,
                "files_kept" to true,
                "note" to "该 Skill 已绑定并启用；当前模型没有独立于绑定的停用字段。",
            )
        } else {
            val affected = mutableListOf<JsonObject>()
            if (!dryRun) {
                scope.update { settings, owner ->
                    requireSkillBound(owner, context.skill.name)
                    affected += otherSkillReferences(settings, owner.id, context.skill.name)
                    settings.copy(
                        assistants = settings.assistants.map {
                            if (it.id == owner.id) it.copy(enabledSkills = it.enabledSkills - context.skill.name) else it
                        },
                    )
                }
            } else {
                affected += otherSkillReferences(scope.readSettings(), scope.ownerId, context.skill.name)
            }
            obj(
                "dry_run" to dryRun,
                "before_enabled" to true,
                "enabled" to false,
                "bound" to false,
                "changed" to !dryRun,
                "files_kept" to true,
                "still_bound_to" to affected,
                "note" to "停用采用“解绑但保留文件”语义；重新启用需由用户在角色 Skill 列表勾选。",
            )
        }
    },
    jsonTool(
        name = "skill_unbind",
        description = "仅解除当前角色与 Skill 的绑定，不删除磁盘文件，也不影响其他角色绑定。",
        properties = mapOf(
            "name" to strField("Skill 名称"),
            "dry_run" to boolField("仅预览，默认 false"),
        ),
        required = listOf("name"),
    ) { args ->
        val context = requireBoundSkillContext(scope, args, backend)
        val dryRun = args.boolFieldValue("dry_run") ?: false
        val stillBound = otherSkillReferences(scope.readSettings(), scope.ownerId, context.skill.name)
        if (!dryRun) {
            scope.update { settings, owner ->
                requireSkillBound(owner, context.skill.name)
                settings.copy(
                    assistants = settings.assistants.map {
                        if (it.id == owner.id) it.copy(enabledSkills = it.enabledSkills - context.skill.name) else it
                    },
                )
            }
        }
        obj(
            "dry_run" to dryRun,
            "unbound" to !dryRun,
            "bound" to false,
            "files_kept" to true,
            "still_bound_to" to stillBound,
            "skill" to context.skill.inventoryJson(bound = false, backend = backend, references = stillBound),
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
                    requireSkillBound(owner, skill.name)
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
                                it.copy(enabledSkills = it.enabledSkills - skill.name)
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
                            if (skill.name in owner.enabledSkills) {
                                current
                            } else {
                                current.copy(
                                    assistants = current.assistants.map {
                                        if (it.id == owner.id) {
                                            it.copy(enabledSkills = it.enabledSkills + skill.name)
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
            "可同时改写描述；副本会绑定到当前角色。dry_run=true 只预览。",
        properties = mapOf(
            "source_name" to strField("源 Skill 名称（必须已绑定）"),
            "target_name" to strField("新 Skill 名称"),
            "description" to strField("可选的新描述"),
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
            requireSkillBound(owner, sourceName)
            val source = backend.findSkill(sourceName)
                ?: toolFailure("not_found", "未找到源 Skill", "name" to sourceName)
            rejectExistingTarget(backend, targetName)
            val sourceFiles = backend.readFiles(source)
            val sourceContent = sourceFiles["SKILL.md"]?.toString(Charsets.UTF_8)
                ?: toolFailure("not_found", "源 Skill 缺少 SKILL.md")
            val description = args.stringField("description")
            val targetContent = SkillDocumentEditor.patch(
                content = sourceContent,
                name = targetName,
                description = description,
            )
            val validation = SkillDocumentValidator.inspect(targetContent)
            val targetFiles = sourceFiles.toMutableMap().apply {
                put("SKILL.md", targetContent.toByteArray())
            }
            val diff = SkillContentDiffCalculator.diff("", targetContent)
            val dryRun = args.boolFieldValue("dry_run") ?: false
            val baseResult = obj(
                "dry_run" to dryRun,
                "source_name" to sourceName,
                "target_name" to targetName,
                "validation" to validation.toJson(),
                "diff" to diff.toJson(),
                "files" to targetFiles.keys.sorted(),
            )
            if (dryRun) {
                return@withSkillMutation if (validation.valid) {
                    JsonObject(baseResult + ("valid" to JsonPrimitive(true)) + ("would_create" to JsonPrimitive(true)))
                } else {
                    JsonObject(baseResult + ("valid" to JsonPrimitive(false)) + ("would_create" to JsonPrimitive(false)))
                }
            }
            requireValidSkill(validation)
            val saved = backend.savePackage(
                targetName = targetName,
                files = targetFiles,
                replacing = null,
                reason = "copy:$sourceName",
                recordHistory = false,
            ) ?: toolFailure("operation_failed", "Skill 副本保存失败")
            try {
                scope.update { current, currentOwner ->
                    current.copy(
                        assistants = current.assistants.map {
                            if (it.id == currentOwner.id) {
                                it.copy(enabledSkills = it.enabledSkills + targetName)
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
            val finalEnabled = targetName in finalOwner.enabledSkills
            val references = otherSkillReferences(finalSettings, finalOwner.id, targetName)
            JsonObject(
                baseResult +
                    ("saved" to JsonPrimitive(true)) +
                    ("bound" to JsonPrimitive(finalEnabled)) +
                    ("changed_fields" to JsonArray(listOf("name", "description", "content", "files").map(::JsonPrimitive))) +
                    ("before" to JsonNull) +
                    (
                        "after" to saved.skill.detailJson(
                            backend = backend,
                            enabled = finalEnabled,
                            content = targetContent,
                            validation = validation,
                            files = targetFiles,
                            references = references,
                        )
                    ) +
                    (
                        "skill" to saved.skill.detailJson(
                            backend = backend,
                            enabled = finalEnabled,
                            content = targetContent,
                            validation = validation,
                            files = targetFiles,
                            references = references,
                        )
                    )
            )
        }
    },
    jsonTool(
        name = "skill_validate",
        description = "校验一段 SKILL.md 内容，返回 frontmatter、必需字段、YAML 格式与名称规则的字段级错误及行号。",
        properties = mapOf("content" to strField("完整 SKILL.md 内容")),
        required = listOf("content"),
    ) { args ->
        val content = args.stringField("content")
            ?: toolFailure("invalid_argument", "content 必填", "field" to "content")
        val validation = SkillDocumentValidator.inspect(content)
        obj(
            "valid" to validation.valid,
            "validation" to validation.toJson(),
            "name" to validation.name,
            "description" to validation.description,
            "version" to validation.version,
            "body_length" to validation.body.length,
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
            "可直接交给 skill_import。",
        properties = mapOf(
            "name" to strField("Skill 名称"),
            "include_files" to boolField("是否包含 SKILL.md 之外的附属文件，默认 true"),
        ),
        required = listOf("name"),
    ) { args ->
        val context = requireBoundSkillContext(scope, args, backend)
        val includeFiles = args.boolFieldValue("include_files") ?: true
        val files = backend.readFiles(context.skill)
        if ("SKILL.md" !in files) toolFailure("not_found", "Skill 缺少 SKILL.md")
        obj(
            "package" to context.skill.buildSkillPackageJson(files, includeFiles),
        )
    },
    jsonTool(
        name = "skill_import",
        description = "导入 skill_export 生成的 Skill 包（或等价 JSON 对象），校验全部相对路径、大小、" +
            "frontmatter 与必需字段后原子写入用户 Skill 目录，并可绑定到当前角色。" +
            "bind=false 表示不新增绑定，不会自动解绑已有绑定，返回体始终报告实际绑定状态；重复附件路径会被拒绝。",
        properties = mapOf(
            "package" to objectField("skill_export 返回的 package 对象"),
            "target_name" to strField("可选，导入时重命名的目标 Skill 名称"),
            "overwrite" to boolField("已存在同名用户 Skill 时是否覆盖，默认 false"),
            "bind" to boolField("导入后是否绑定到当前角色，默认 true"),
            "dry_run" to boolField("仅校验并预览，默认 false"),
        ),
        required = listOf("package"),
    ) { args ->
        importSkill(scope, backend, args)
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
                    requireSkillBound(owner, skill.name)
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
                                it.copy(enabledSkills = it.enabledSkills - skill.name)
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
                            if (skill.name in owner.enabledSkills) {
                                current
                            } else {
                                current.copy(
                                    assistants = current.assistants.map {
                                        if (it.id == owner.id) {
                                            it.copy(enabledSkills = it.enabledSkills + skill.name)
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
                                if (it.id == owner.id) it.copy(enabledSkills = it.enabledSkills + targetName) else it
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
            val finalBound = targetName in finalOwner.enabledSkills
            val references = otherSkillReferences(finalSettings, finalOwner.id, targetName)
            val after = saved.skill.detailJson(
                backend = backend,
                enabled = finalBound,
                content = restoredMd,
                validation = validation,
                files = restoredFiles,
                references = references,
            )
            obj(
                "restored" to true,
                "archive_id" to archiveId,
                "bound" to finalBound,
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
    requireSkillBound(owner, name)
    val skill = backend.findSkill(name)
        ?: toolFailure("not_found", "未找到 Skill 文件", "name" to name)
    return SkillContext(skill, settings, owner)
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
    val content = if (contentArg != null) {
        if (descriptionArg != null || bodyArg != null) {
            toolFailure("invalid_argument", "content 不能与 description/body 同时使用")
        }
        contentArg
    } else {
        if (descriptionArg.isNullOrBlank()) {
            toolFailure("invalid_argument", "不提供 content 时 description 必填", "field" to "description")
        }
        SkillFrontmatterParser.compose(
            mapOf("name" to name, "description" to descriptionArg),
            bodyArg.orEmpty(),
        )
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
    val files = mapOf("SKILL.md" to content.toByteArray())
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
                        if (it.id == owner.id) it.copy(enabledSkills = it.enabledSkills + name) else it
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
    val finalEnabled = name in finalOwner.enabledSkills
    val references = otherSkillReferences(finalSettings, finalOwner.id, name)
    val after = savedResult.skill.detailJson(
        backend = backend,
        enabled = finalEnabled,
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
        afterEnabled = finalEnabled,
    )
    return obj(
        "dry_run" to false,
        "created" to true,
        "would_create" to false,
        "changed" to true,
        "saved" to true,
        "bound" to finalEnabled,
        "name" to name,
        "before" to null,
        "after" to after,
        "skill" to after,
        "changed_fields" to changedFields,
        "modified_fields" to changedFields,
        "validation" to validation.toJson(),
        "diff" to diff.toJson(),
        "warnings" to if (finalEnabled) emptyList<String>() else listOf("enabled=false：文件已创建，但未绑定到当前角色"),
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
    val contentOverride = args.stringField("content")
    val enabledPatch = args.boolFieldValue("enabled")
    val dryRun = args.boolFieldValue("dry_run") ?: false
    val saveRevision = args.boolFieldValue("save_revision") ?: true
    if (contentOverride != null && (newName != null || description != null || body != null)) {
        toolFailure(
            "invalid_argument",
            "content 为完整替换，不能与 new_name / description / body 同时使用",
        )
    }
    if (newName == null && description == null && body == null && contentOverride == null && enabledPatch == null) {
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
    val bindingWillChange = enabledPatch == false || effectiveName != existing.name
    val modifiedFields = buildList {
        if (effectiveName != existing.name) add("name")
        if (validation.description != beforeValidation.description) add("description")
        if (validation.body != beforeValidation.body) add("body")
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
        content = beforeContent,
        validation = beforeValidation,
        files = beforeFiles,
        references = beforeReferences,
    )
    if (dryRun) {
        val previewEnabled = enabledPatch != false
        val previewSkill = existing.copy(
            name = effectiveName,
            description = validation.description ?: existing.description,
            version = validation.version ?: existing.version,
        )
        val afterPreview = previewSkill.detailJson(
            backend = backend,
            enabled = previewEnabled,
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
        if (renamed || enabledPatch == false) {
            settings = scope.update { current, owner ->
                var assistants = current.assistants
                if (renamed) {
                    assistants = assistants.map { assistant ->
                        if (existing.name in assistant.enabledSkills) {
                            affected += assistantReference(assistant)
                            val next = (assistant.enabledSkills - existing.name) + effectiveName
                            assistant.copy(enabledSkills = next)
                        } else {
                            assistant
                        }
                    }
                }
                if (enabledPatch == false) {
                    assistants = assistants.map {
                        if (it.id == owner.id) it.copy(enabledSkills = it.enabledSkills - effectiveName) else it
                    }
                }
                current.copy(assistants = assistants)
            }
            settingsApplied = true
            renameApplied = renamed
            unbindApplied = enabledPatch == false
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
                            if (effectiveName in assistant.enabledSkills) {
                                assistant.copy(
                                    enabledSkills = (assistant.enabledSkills - effectiveName) + existing.name,
                                )
                            } else {
                                assistant
                            }
                        }
                    }
                    if (unbindApplied) {
                        assistants = assistants.map {
                            if (it.id == owner.id) {
                                it.copy(enabledSkills = it.enabledSkills + existing.name)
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
    val finalEnabled = effectiveName in finalOwner.enabledSkills
    val references = otherSkillReferences(settings, finalOwner.id, effectiveName)
    val after = updatedSkill.detailJson(
        backend = backend,
        enabled = finalEnabled,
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
    files["SKILL.md"] = skillMd.toByteArray()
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
    val normalized = runCatching { SkillPackageFiles.normalizeAndValidate(files) }.getOrElse {
        toolFailure("invalid_argument", it.message ?: "Skill 包路径或大小不合法")
    }
    val providedName = packageObject.stringField("name")
    val inspection = SkillDocumentValidator.inspect(skillMd)
    val targetName = args.nonBlankStringField("target_name")
        ?: inspection.name
        ?: providedName?.takeIf { it.isNotBlank() }
        ?: toolFailure("invalid_argument", "无法确定目标 Skill 名称")
    if (targetName != targetName.trim() || targetName.contains('/') || targetName.contains('\\')) {
        toolFailure("invalid_argument", "target_name 不合法", "field" to "target_name")
    }
    val contentWithName = if (inspection.name != targetName && inspection.frontmatter.isNotEmpty()) {
        SkillDocumentEditor.patch(skillMd, name = targetName)
    } else {
        skillMd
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
            if (targetName !in owner.enabledSkills) {
                toolFailure("permission_denied", "同名未绑定 Skill 不在本工具作用域内")
            }
        }
    }
    val previousFiles = existing?.let { skill ->
        runCatching { backend.readFiles(skill) }.getOrDefault(emptyMap())
    }.orEmpty()
    val currentContent = previousFiles["SKILL.md"]?.toString(Charsets.UTF_8).orEmpty()
    val beforeValidation = currentContent.takeIf { it.isNotEmpty() }?.let(SkillDocumentValidator::inspect)
    val beforeEnabled = targetName in owner.enabledSkills
    val beforeReferences = otherSkillReferences(settings, owner.id, targetName)
    val before = existing?.detailJson(
        backend = backend,
        enabled = beforeEnabled,
        content = currentContent.takeIf { it.isNotEmpty() },
        validation = beforeValidation,
        files = previousFiles,
        references = beforeReferences,
    )
    val diff = SkillContentDiffCalculator.diff(currentContent, contentWithName)
    if (dryRun) {
        val previewEnabled = if (bind) true else beforeEnabled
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
        )
        return obj(
            "dry_run" to true,
            "imported" to false,
            "valid" to validation.valid,
            "would_import" to validation.valid,
            "target_name" to targetName,
            "would_overwrite" to (existing != null),
            "requested_bind" to bind,
            "bound_preview" to previewEnabled,
            "changed_fields" to previewChanged,
            "modified_fields" to previewChanged,
            "validation" to validation.toJson(),
            "diff" to diff.toJson(),
            "files" to filesWithName.keys.sorted(),
            "before" to before,
            "after_preview" to previewSkill?.detailJson(
                backend = backend,
                enabled = previewEnabled,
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
        saved = backend.savePackage(
            targetName = targetName,
            files = filesWithName,
            replacing = replacing,
            reason = if (replacing == null) "import" else "import_overwrite",
            recordHistory = replacing != null,
        ) ?: toolFailure("operation_failed", "Skill 导入失败")
        // bind=false 不新增绑定，也不擅自解绑已有绑定；返回体报告最终实际状态。
        if (bind) {
            scope.update { current, currentOwner ->
                if (targetName in currentOwner.enabledSkills) {
                    current
                } else {
                    current.copy(
                        assistants = current.assistants.map {
                            if (it.id == currentOwner.id) {
                                it.copy(enabledSkills = it.enabledSkills + targetName)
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
    val finalBound = targetName in finalOwner.enabledSkills
    val actualFiles = runCatching { backend.readFiles(savedResult.skill) }.getOrNull()
        ?.takeIf { it.isNotEmpty() }
        ?: filesWithName
    val actualContent = actualFiles["SKILL.md"]?.toString(Charsets.UTF_8) ?: contentWithName
    val actualValidation = SkillDocumentValidator.inspect(actualContent)
    val references = otherSkillReferences(finalSettings, finalOwner.id, targetName)
    val after = savedResult.skill.detailJson(
        backend = backend,
        enabled = finalBound,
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
        afterEnabled = finalBound,
    )
    return obj(
        "dry_run" to false,
        "imported" to true,
        "overwrote" to (existing != null),
        "overwrote_builtin_shadow" to (existing?.builtin == true),
        "name" to targetName,
        "requested_bind" to bind,
        "bound" to finalBound,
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
    .filter { it.id != ownerId && skillName in it.enabledSkills }
    .map(::assistantReference)

private fun SkillMetadata.inventoryJson(
    bound: Boolean,
    backend: SkillToolBackend,
    references: List<JsonObject> = emptyList(),
): JsonObject {
    val files = runCatching { backend.readFiles(this) }.getOrDefault(emptyMap())
    val content = files["SKILL.md"]?.toString(Charsets.UTF_8).orEmpty()
    val validation = content.takeIf { it.isNotEmpty() }?.let(SkillDocumentValidator::inspect)
    return buildJsonObject {
        put("name", name)
        put("description", description)
        put("enabled", bound)
        put("bound", bound)
        put("source", if (builtin) "builtin" else "user")
        put("builtin", builtin)
        put("shared", references.isNotEmpty())
        put("version", version)
        put("revision", revision)
        put("updated_at", updatedAt.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it).toString() })
        put("updated_at_ms", updatedAt.takeIf { it > 0 })
        put("editable", !builtin)
        put("deletable", !builtin && references.isEmpty())
        put("referenced_by", JsonArray(references))
        put("copyable", true)
        put("compatibility", compatibility)
        put("file_count", files.size)
        put("content_hash", content.takeIf { it.isNotEmpty() }?.let { sha256Hex(it.toByteArray()).take(12) })
        put("valid", validation?.valid ?: false)
    }
}

private fun SkillMetadata.detailJson(
    backend: SkillToolBackend,
    enabled: Boolean,
    content: String? = null,
    validation: SkillDocumentValidation? = null,
    files: Map<String, ByteArray>? = null,
    contentLength: Int? = null,
    references: List<JsonObject> = emptyList(),
): JsonObject {
    val actualFiles = files ?: runCatching { backend.readFiles(this) }.getOrDefault(emptyMap())
    val actualContent = content ?: actualFiles["SKILL.md"]?.toString(Charsets.UTF_8)
    val actualValidation = validation ?: actualContent?.let(SkillDocumentValidator::inspect)
    val history = runCatching { backend.listHistory(name, 20) }.getOrDefault(emptyList())
    return buildJsonObject {
        inventoryJson(bound = enabled, backend = backend, references = references).forEach { (key, value) -> put(key, value) }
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
                    actualFiles.toSortedMap().map { (path, bytes) ->
                        obj("path" to path, "size" to bytes.size)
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
        "revision" to revision,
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
        if (!afterValidation?.body.isNullOrEmpty()) changed += "body"
        if (afterFiles != null) {
            changed += "content"
            if (afterFiles.keys.any { it != "SKILL.md" }) changed += "files"
        }
    } else {
        if (beforeValidation?.name != afterValidation?.name) changed += "name"
        if (beforeValidation?.description != afterValidation?.description) changed += "description"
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
    "recoverable" to true,
)
