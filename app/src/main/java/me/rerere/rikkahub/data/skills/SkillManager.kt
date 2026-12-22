package me.rerere.rikkahub.data.skills

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.files.FileFolders
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 兼容旧内存对象：若 boundSkills 为空但 enabledSkills 非空，将 enabledSkills 视为绑定。
 * 归一化后的持久化设置始终以 boundSkills 为绑定真值，enabledSkills 只保存启用子集。
 */
internal fun Assistant.normalizedSkillBindingSets(): Pair<Set<String>, Set<String>> {
    val bound = if (boundSkills.isEmpty() && enabledSkills.isNotEmpty()) enabledSkills else boundSkills
    val enabled = enabledSkills.filterTo(LinkedHashSet()) { it in bound }
    return bound to enabled
}

internal fun Assistant.hasSkillBinding(skillName: String): Boolean =
    skillName in normalizedSkillBindingSets().first

internal fun Assistant.isSkillEnabled(skillName: String): Boolean =
    skillName in normalizedSkillBindingSets().second

/** 仅移除已不存在的 Skill 绑定；已绑定但被工具页关闭的 Skill 继续保留。 */
internal fun Assistant.pruneMissingSkillBindings(existing: Set<String>): Assistant {
    val (bound, enabled) = normalizedSkillBindingSets()
    val prunedBound = bound.filterTo(LinkedHashSet()) { it in existing }
    val prunedEnabled = enabled.filterTo(LinkedHashSet()) { it in prunedBound }
    return if (prunedBound == boundSkills && prunedEnabled == enabledSkills) {
        this
    } else {
        copy(boundSkills = prunedBound, enabledSkills = prunedEnabled)
    }
}

/** 绑定默认启用；解绑同时从 boundSkills 与 enabledSkills 移除，不影响其他角色。 */
internal fun Assistant.withNormalizedSkillBinding(skillName: String, bound: Boolean): Assistant {
    val (currentBound, currentEnabled) = normalizedSkillBindingSets()
    return if (bound) {
        val nextBound = currentBound + skillName
        val nextEnabled = currentEnabled + skillName
        if (nextBound == boundSkills && nextEnabled == enabledSkills) {
            this
        } else {
            copy(boundSkills = nextBound, enabledSkills = nextEnabled)
        }
    } else {
        val nextBound = currentBound - skillName
        val nextEnabled = currentEnabled - skillName
        if (nextBound == boundSkills && nextEnabled == enabledSkills) {
            this
        } else {
            copy(boundSkills = nextBound, enabledSkills = nextEnabled)
        }
    }
}

/** 仅切换已绑定 Skill 的启用状态；未绑定时保持原样。 */
internal fun Assistant.withNormalizedSkillEnabled(skillName: String, enabled: Boolean): Assistant {
    val (currentBound, currentEnabled) = normalizedSkillBindingSets()
    if (skillName !in currentBound) {
        return if (currentBound == boundSkills && currentEnabled == enabledSkills) {
            this
        } else {
            copy(boundSkills = currentBound, enabledSkills = currentEnabled)
        }
    }
    val nextEnabled = if (enabled) currentEnabled + skillName else currentEnabled - skillName
    return if (currentBound == boundSkills && nextEnabled == enabledSkills) {
        this
    } else {
        copy(boundSkills = currentBound, enabledSkills = nextEnabled)
    }
}

enum class SkillImportConflictPolicy {
    REJECT,
    OVERWRITE,
    RENAME,
}

data class SkillFileChange(
    val path: String,
    val bytes: ByteArray? = null,
    val delete: Boolean = false,
)

class SkillOperationException(
    val code: String,
    message: String,
) : IllegalArgumentException(message)

class SkillManager(
    private val context: Context,
    private val settingsStore: SettingsStore,
) {
    companion object {
        private const val TAG = "SkillManager"
        private const val MAX_SKILL_MD_BYTES = 4 * 1024 * 1024
    }

    private val builtinLock = Any()
    private val scanLock = Any()

    @Volatile
    private var builtinExtracted = false

    private val cachedSkillsState = MutableStateFlow<List<SkillMetadata>?>(null)

    /** 已完整扫描过的技能列表缓存；页面先读它立即渲染，再后台刷新。 */
    val cachedSkillsFlow: StateFlow<List<SkillMetadata>?> = cachedSkillsState.asStateFlow()

    fun cachedSkills(): List<SkillMetadata>? = cachedSkillsState.value

    private val blobStore by lazy {
        SkillBlobStore(context.filesDir.resolve("skill_blobs"))
    }

    private val historyStore by lazy {
        SkillHistoryStore(context.filesDir.resolve("skill_history"), blobStore)
    }

    private val archiveStore by lazy {
        SkillArchiveStore(context.filesDir.resolve("skill_archive"), blobStore)
    }

    private val catalogStore by lazy {
        SkillCatalogStore(context.filesDir.resolve("skill_catalog"))
    }

    fun getSkillsDir(): File {
        val dir = context.filesDir.resolve(FileFolders.SKILLS)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getBuiltinSkillsDir(): File {
        val dir = context.filesDir.resolve(FileFolders.BUILTIN_SKILLS)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    /**
     * 确保内置技能已从 assets 解压到 [getBuiltinSkillsDir]。
     * 解压失败时不置完成标记，后续列表/启动会再次重试。
     */
    fun ensureBuiltinSkillsExtracted() {
        if (builtinExtracted) return
        var extractedNow = false
        synchronized(builtinLock) {
            if (builtinExtracted) return
            val result = runCatching {
                BuiltinSkills.extractIfNeeded(context, getBuiltinSkillsDir())
            }
            if (result.isSuccess) {
                builtinExtracted = true
                extractedNow = true
            } else {
                Log.w(TAG, "ensureBuiltinSkillsExtracted: Failed to extract builtin skills", result.exceptionOrNull())
            }
        }
        if (extractedNow && cachedSkillsState.value == null) {
            runCatching { listSkills() }
                .onFailure { Log.w(TAG, "ensureBuiltinSkillsExtracted: Failed to prewarm skill cache", it) }
        }
    }

    private fun readBuiltinManifest(): BuiltinSkillsManifest? =
        runCatching { BuiltinSkills.readManifest(context) }.getOrNull()

    fun builtinDefaultEnabledSkillNames(): Set<String> =
        readBuiltinManifest()?.skills
            ?.filter { it.default_enabled_for_default_assistant }
            ?.mapTo(linkedSetOf()) { it.name }
            .orEmpty()

    /**
     * 列出所有可用技能：用户技能 + 内置技能，同名时用户技能覆盖内置技能。
     */
    fun listSkills(): List<SkillMetadata> = synchronized(scanLock) {
        ensureBuiltinSkillsExtracted()
        val catalog = catalogStore.load()
        val records = mutableListOf<SkillCatalogRecord>()

        val local = skillDirsIn(getSkillsDir()).mapNotNull { dir ->
            parseSkillDir(dir, builtin = false, manifestItem = null, catalogEntries = catalog.entries)
                .getOrNull()
                ?.also { records += it.second }
                ?.first
        }

        val manifest = if (builtinExtracted) readBuiltinManifest() else null
        val manifestByName = manifest?.skills?.associateBy { it.name }.orEmpty()
        val builtin = if (manifest == null) {
            emptyList()
        } else {
            skillDirsIn(getBuiltinSkillsDir()).mapNotNull { dir ->
                val item = manifestByName[dir.name] ?: return@mapNotNull null
                parseSkillDir(dir, builtin = true, manifestItem = item, catalogEntries = catalog.entries)
                    .getOrNull()
                    ?.also { records += it.second }
                    ?.first
            }
        }

        val mergedRecords = records.distinctBy { "${it.origin}:${it.directory_name}" }
            .sortedWith(compareBy({ it.origin }, { it.directory_name }))
        val normalizedExisting = catalog.entries.sortedWith(compareBy({ it.origin }, { it.directory_name }))
        if (!catalog.valid || mergedRecords != normalizedExisting) {
            catalogStore.save(mergedRecords)
        }
        val result = mergeWithBuiltinSkills(local = local, builtin = builtin)
        cachedSkillsState.value = result
        return result
    }

    fun findSkill(name: String): SkillMetadata? = listSkills().firstOrNull { it.name == name }

    fun findUserSkill(name: String): SkillMetadata? =
        listSkills().firstOrNull { !it.builtin && it.name == name }

    private fun findUserSkillMissingBuiltin(name: String): SkillMetadata? {
        val local = skillDirsIn(getSkillsDir()).mapNotNull { dir ->
            parseSkillDir(dir, builtin = false, catalogEntries = catalogStore.load().entries)
                .getOrNull()
                ?.first
        }
        return local.firstOrNull { it.name == name }
    }

    private fun skillDirsIn(root: File): List<File> =
        root.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }.orEmpty()

    fun listInvalidSkillDirs(): List<InvalidSkillDir> = skillDirsIn(getSkillsDir())
        .mapNotNull { dir ->
            val reason = when (val error = parseSkillDir(dir, builtin = false).exceptionOrNull()) {
                null -> return@mapNotNull null
                is InvalidSkillException -> error.reason
                else -> InvalidSkillReason.ReadFailed
            }
            InvalidSkillDir(dirName = dir.name, reason = reason)
        }
        .sortedBy { it.dirName }

    suspend fun deleteInvalidSkillDir(dirName: String): Boolean = withContext(Dispatchers.IO) {
        val dir = SkillPaths.resolveSkillDir(getSkillsDir(), dirName) ?: return@withContext false
        if (!dir.isDirectory) return@withContext false
        if (parseSkillDir(dir, builtin = false).isSuccess) return@withContext false
        val deleted = dir.deleteRecursively()
        if (deleted) removeUserCatalogEntry(dir.name)
        deleted
    }

    fun saveSkill(name: String, content: String): SkillMetadata? {
        val validation = SkillDocumentValidator.inspect(content)
        if (!validation.valid || validation.name != name) return null
        val existing = findUserSkill(name)
        val files = linkedMapOf<String, ByteArray>()
        if (existing != null) {
            runCatching { SkillPackageFiles.collect(existing.skillDir) }.getOrNull()?.let(files::putAll)
        }
        files["SKILL.md"] = content.toByteArray()
        return runCatching {
            saveSkillPackage(
                targetName = name,
                files = files,
                replacing = existing,
                reason = if (existing == null) "create" else "update",
                recordHistory = existing != null,
            )?.skill
        }.getOrNull()
    }

    fun readSkillFiles(skill: SkillMetadata): Map<String, ByteArray> =
        SkillPackageFiles.collect(skill.skillDir)

    fun listSkillFiles(skill: SkillMetadata): List<SkillFileEntry> =
        SkillPackageFiles.listEntries(skill.skillDir)

    fun readSkillFileChunk(
        skill: SkillMetadata,
        relativePath: String,
        offset: Long = 0,
        maxBytes: Int = 64 * 1024,
    ): SkillFileChunk? = SkillPackageFiles.readEntry(skill.skillDir, relativePath, offset, maxBytes)

    fun readSkillText(
        skill: SkillMetadata,
        relativePath: String,
        maxBytes: Int = MAX_SKILL_MD_BYTES,
    ): String? {
        val normalized = runCatching { SkillPackageFiles.normalizePath(relativePath) }.getOrNull()
            ?: return null
        if (!SkillPackageFiles.isTextPath(normalized)) return null
        val chunk = SkillPackageFiles.readEntry(skill.skillDir, normalized, 0, maxBytes) ?: return null
        if (chunk.truncated) return null
        return SkillPackageFiles.decodeUtf8Strict(chunk.bytes)
    }

    fun listSkillHistory(name: String, limit: Int = 20): List<SkillRevisionRecord> =
        historyStore.list(name, limit)

    fun readSkillRevision(name: String, revision: String): Map<String, ByteArray>? =
        historyStore.readPackage(name, revision)

    fun createSkillArchive(
        skill: SkillMetadata,
        reason: String,
        boundAssistantIds: List<String>,
    ): SkillArchiveRecord? {
        if (skill.builtin) return null
        return archiveStore.archiveDirectory(
            skill = skill,
            skillDir = skill.skillDir,
            reason = reason,
            boundAssistantIds = boundAssistantIds,
        )
    }

    fun discardSkillArchive(archiveId: String): Boolean = archiveStore.delete(archiveId)

    fun archiveSkill(
        skill: SkillMetadata,
        reason: String,
        boundAssistantIds: List<String>,
    ): SkillArchiveRecord? {
        if (skill.builtin) return null
        val record = createSkillArchive(skill, reason, boundAssistantIds) ?: return null
        val dir = SkillPaths.resolveSkillDir(getSkillsDir(), skill.skillDir.name)
        if (dir == null || !dir.exists() || !dir.deleteRecursively()) {
            archiveStore.delete(record.id)
            return null
        }
        historyStore.clear(skill.name)
        removeUserCatalogEntry(skill.skillDir.name)
        cachedSkillsState.value = null
        return record
    }

    fun listSkillArchives(): List<SkillArchiveRecord> = archiveStore.list()

    fun readSkillArchiveFiles(archiveId: String): Map<String, ByteArray>? =
        archiveStore.readFiles(archiveId)

    /**
     * 保存完整 Skill 包并保留全部附属文件；replacing 不为空时会先归档旧版本。
     * 校验失败抛 [IllegalArgumentException]，I/O 失败返回 null。
     */
    fun saveSkillPackage(
        targetName: String,
        files: Map<String, ByteArray>,
        replacing: SkillMetadata? = null,
        reason: String = "update",
        recordHistory: Boolean = true,
        origin: String? = null,
        source: String? = null,
        limits: SkillPackageLimits = DiskSkillPackageLimits,
    ): SkillPackageSaveResult? {
        val normalized = SkillPackageFiles.normalizeAndValidate(files, limits = limits)
        val skillMd = normalized.getValue("SKILL.md").toString(Charsets.UTF_8)
        val validation = SkillDocumentValidator.inspect(skillMd)
        require(validation.valid) {
            validation.issues.firstOrNull { it.severity == SkillValidationSeverity.ERROR }?.message
                ?: "SKILL.md 校验失败"
        }
        require(validation.name == targetName) {
            "SKILL.md 的 name（${validation.name}）与目标名称（$targetName）不一致"
        }
        if (replacing?.builtin == true) {
            throw IllegalArgumentException("内置 Skill 只读")
        }
        val targetDir = resolveSkillDir(targetName)
            ?: throw IllegalArgumentException("Skill 名称不能作为目录名")
        val targetCanonical = targetDir.canonicalFile
        val previousCanonical = replacing?.skillDir?.canonicalFile
        if (replacing == null && targetDir.exists()) {
            throw IllegalArgumentException("同名 Skill 已存在")
        }
        if (replacing != null && targetDir.exists() && targetCanonical != previousCanonical) {
            throw IllegalArgumentException("目标名称已被其他 Skill 占用")
        }
        if (replacing == null) historyStore.clear(targetName)

        val oldFiles = if (replacing == null) {
            null
        } else {
            runCatching { skillFileBytes(replacing) }.getOrNull()
        }
        val changedFiles = if (oldFiles == null) {
            normalized.keys.sorted()
        } else {
            (oldFiles.keys + normalized.keys)
                .filter { oldFiles[it]?.contentEquals(normalized[it]) != true }
                .sorted()
        }

        val staging = createTempSkillDir(getSkillsDir(), targetName, "staging") ?: return null
        val populated = runCatching {
            normalized.forEach { (relativePath, bytes) ->
                val target = SkillPaths.resolveSkillFile(staging, relativePath)
                    ?: error("Skill 文件路径越界：$relativePath")
                target.parentFile?.mkdirs()
                target.writeBytes(bytes)
            }
            staging.resolve("SKILL.md").isFile
        }.getOrDefault(false)
        if (!populated) {
            staging.deleteRecursively()
            return null
        }
        return commitStagedSkill(
            targetName = targetName,
            staging = staging,
            replacing = replacing,
            reason = reason,
            recordHistory = recordHistory,
            origin = origin,
            source = source,
            changedFiles = changedFiles,
        )
    }

    fun restoreSkillRevision(
        skill: SkillMetadata,
        revision: String,
        reason: String = "restore:$revision",
    ): SkillPackageSaveResult? {
        if (skill.builtin) return null
        val archived = historyStore.readPackage(skill.name, revision) ?: return null
        val skillMd = archived["SKILL.md"]?.toString(Charsets.UTF_8) ?: return null
        val validation = SkillDocumentValidator.inspect(skillMd)
        val restoredMd = if (validation.name != skill.name && validation.frontmatter.isNotEmpty()) {
            SkillDocumentEditor.patch(skillMd, name = skill.name)
        } else {
            skillMd
        }
        val files = archived.toMutableMap().apply {
            put("SKILL.md", restoredMd.toByteArray())
        }
        return saveSkillPackage(
            targetName = skill.name,
            files = files,
            replacing = skill,
            reason = reason,
            recordHistory = true,
        )
    }

    suspend fun deleteSkill(skill: SkillMetadata): Boolean = withContext(Dispatchers.IO) {
        if (skill.builtin) return@withContext false
        val name = skill.name
        val skillDir = SkillPaths.resolveSkillDir(getSkillsDir(), skill.skillDir.name)
            ?: return@withContext false
        if (!skillDir.exists()) return@withContext false
        val deleted = skillDir.deleteRecursively()
        if (deleted) {
            historyStore.clear(name)
            removeUserCatalogEntry(skillDir.name)
        }
        if (deleted && listSkills().none { it.name == name }) {
            settingsStore.update { settings ->
                settings.copy(
                    assistants = settings.assistants.map { assistant ->
                        if (name in assistant.boundSkills || name in assistant.enabledSkills) {
                            assistant.withNormalizedSkillBinding(name, bound = false)
                        } else {
                            assistant
                        }
                    }
                )
            }
        }
        deleted
    }

    suspend fun removeSkillDirectory(skill: SkillMetadata): Boolean = withContext(Dispatchers.IO) {
        if (skill.builtin) return@withContext false
        val skillDir = SkillPaths.resolveSkillDir(getSkillsDir(), skill.skillDir.name)
            ?: return@withContext false
        if (!skillDir.exists()) return@withContext false
        val deleted = skillDir.deleteRecursively()
        if (deleted) {
            historyStore.clear(skill.name)
            removeUserCatalogEntry(skillDir.name)
            runCatching { listSkills() }
        }
        deleted
    }

    suspend fun pruneOrphanedEnabledSkills(): List<SkillMetadata> = withContext(Dispatchers.IO) {
        val skills = listSkills()
        val existing = skills.mapTo(HashSet()) { it.name }
        settingsStore.update { settings ->
            var changed = false
            val newAssistants = settings.assistants.map { assistant ->
                val pruned = assistant.pruneMissingSkillBindings(existing)
                if (pruned !== assistant) {
                    changed = true
                    pruned
                } else {
                    assistant
                }
            }
            if (changed) settings.copy(assistants = newAssistants) else settings
        }
        skills
    }

    /**
     * 统一文件写入路径：校验 SKILL.md、记录历史、限制路径穿越和磁盘包限额。
     * 返回的 [SkillPackageSaveResult.changedFiles] 仅包含本次写入的一个相对路径。
     */
    fun saveSkillFileBytes(
        skillName: String,
        relativePath: String,
        bytes: ByteArray,
        expectedRevision: String? = null,
        reason: String = "edit_file",
    ): SkillPackageSaveResult {
        val skill = findUserSkillMissingBuiltin(skillName)
            ?: run {
                if (findSkill(skillName)?.builtin == true) {
                    throw SkillOperationException("read_only", "内置 Skill 只读")
                }
                throw SkillOperationException("not_found", "未找到 Skill")
            }
        if (expectedRevision != null && expectedRevision != skill.revision) {
            throw SkillOperationException(
                "conflict",
                "Skill 已在读取后发生变化，请刷新后重试（当前 revision=${skill.revision}）",
            )
        }
        val path = runCatching { SkillPackageFiles.normalizePath(relativePath) }.getOrElse {
            throw SkillOperationException("invalid_argument", it.message ?: "文件路径不合法")
        }
        if (path == "SKILL.md") {
            val content = SkillPackageFiles.decodeUtf8Strict(bytes)
                ?: throw SkillOperationException("invalid_argument", "SKILL.md 必须是有效 UTF-8 文本")
            val validation = SkillDocumentValidator.inspect(content)
            if (!validation.valid) {
                throw SkillOperationException(
                    "validation_failed",
                    validation.issues.firstOrNull { it.severity == SkillValidationSeverity.ERROR }?.message
                        ?: "SKILL.md 校验失败",
                )
            }
            if (validation.name != skill.name) {
                throw SkillOperationException(
                    "validation_failed",
                    "SKILL.md 的 name 必须保持为 ${skill.name}；如需改名请使用复制/导入",
                )
            }
        }
        enforceFileChangeLimits(skill.skillDir, path, bytes)
        val beforeRevision = historyStore.recordDirectory(skill, skill.skillDir, reason)
        writeFileAtomically(SkillPaths.resolveSkillFile(skill.skillDir, path)!!, bytes)
        val updated = refreshLocalSkill(skill.skillDir)
            ?: throw SkillOperationException("operation_failed", "文件已写入但 Skill 无法重新解析")
        return SkillPackageSaveResult(
            skill = updated,
            beforeRevision = beforeRevision,
            changedFiles = listOf(path),
        )
    }

    fun saveSkillFile(skillName: String, relativePath: String, content: String): Boolean =
        runCatching {
            saveSkillFileBytes(skillName, relativePath, content.toByteArray(Charsets.UTF_8))
        }.isSuccess

    fun deleteSkillFile(
        skillName: String,
        relativePath: String,
        expectedRevision: String? = null,
        reason: String = "delete_file",
    ): Boolean {
        return runCatching {
            val skill = findUserSkillMissingBuiltin(skillName) ?: return false
            if (expectedRevision != null && expectedRevision != skill.revision) {
                throw SkillOperationException("conflict", "Skill 已在读取后发生变化，请刷新后重试")
            }
            val path = SkillPackageFiles.normalizePath(relativePath)
            if (path == "SKILL.md") {
                throw SkillOperationException("invalid_argument", "SKILL.md 不能删除")
            }
            val target = SkillPaths.resolveSkillFile(skill.skillDir, path) ?: return false
            if (!target.isFile) return false
            historyStore.recordDirectory(skill, skill.skillDir, reason)
            if (!target.delete()) return false
            refreshLocalSkill(skill.skillDir)
            true
        }.getOrDefault(false)
    }

    fun applySkillFileChanges(
        skill: SkillMetadata,
        changes: List<SkillFileChange>,
        expectedRevision: String? = null,
        reason: String = "files_apply",
    ): SkillPackageSaveResult {
        if (skill.builtin) throw SkillOperationException("read_only", "内置 Skill 只读")
        val current = findUserSkillMissingBuiltin(skill.name)
            ?: throw SkillOperationException("not_found", "未找到 Skill")
        if (expectedRevision != null && expectedRevision != current.revision) {
            throw SkillOperationException(
                "conflict",
                "Skill 已在读取后发生变化，请刷新后重试（当前 revision=${current.revision}）",
            )
        }
        if (changes.isEmpty()) throw SkillOperationException("invalid_argument", "changes 不能为空")
        val normalized = linkedMapOf<String, SkillFileChange>()
        changes.forEach { change ->
            val path = runCatching { SkillPackageFiles.normalizePath(change.path) }.getOrElse {
                throw SkillOperationException("invalid_argument", it.message ?: "文件路径不合法")
            }
            if (path in normalized) {
                throw SkillOperationException("invalid_argument", "重复的文件路径：$path")
            }
            if (change.delete && path == "SKILL.md") {
                throw SkillOperationException("invalid_argument", "SKILL.md 不能删除")
            }
            if (!change.delete && change.bytes == null) {
                throw SkillOperationException("invalid_argument", "写入 $path 时缺少内容")
            }
            normalized[path] = change.copy(path = path)
        }

        val entries = SkillPackageFiles.listEntries(current.skillDir).associateBy { it.relativePath }
        var nextCount = entries.size
        var nextTotal = entries.values.sumOf { it.size }
        normalized.values.forEach { change ->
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
                require(size <= SKILL_DISK_PACKAGE_MAX_FILE_BYTES) {
                    "文件 ${change.path} 超过单文件 ${SKILL_DISK_PACKAGE_MAX_FILE_BYTES / 1024 / 1024} MB 上限"
                }
            }
        }
        require(nextCount <= SKILL_DISK_PACKAGE_MAX_FILES) {
            "Skill 目录文件数超过 $SKILL_DISK_PACKAGE_MAX_FILES 上限"
        }
        require(nextTotal <= SKILL_DISK_PACKAGE_MAX_TOTAL_BYTES) {
            "Skill 目录总大小超过 ${SKILL_DISK_PACKAGE_MAX_TOTAL_BYTES / 1024 / 1024} MB 上限"
        }
        normalized["SKILL.md"]?.takeIf { !it.delete }?.let { change ->
            val content = SkillPackageFiles.decodeUtf8Strict(change.bytes!!)
                ?: throw SkillOperationException("invalid_argument", "SKILL.md 必须是有效 UTF-8 文本")
            val validation = SkillDocumentValidator.inspect(content)
            if (!validation.valid || validation.name != current.name) {
                throw SkillOperationException(
                    "validation_failed",
                    validation.issues.firstOrNull { it.severity == SkillValidationSeverity.ERROR }?.message
                        ?: "SKILL.md 的 name 必须保持为 ${current.name}",
                )
            }
        }
        if (nextCount == 0 || (normalized["SKILL.md"]?.delete == true)) {
            throw SkillOperationException("invalid_argument", "Skill 包必须保留 SKILL.md")
        }

        val oldBytes = normalized.keys.associateWith { path ->
            val target = SkillPaths.resolveSkillFile(current.skillDir, path)?.takeIf { it.isFile }
            target?.readBytes()
        }
        val beforeRevision = historyStore.recordDirectory(current, current.skillDir, reason)
        val applied = mutableListOf<String>()
        try {
            normalized.values.forEach { change ->
                val target = SkillPaths.resolveSkillFile(current.skillDir, change.path)
                    ?: throw SkillOperationException("invalid_argument", "路径越界：${change.path}")
                if (change.delete) {
                    if (target.exists() && !target.delete()) error("无法删除 ${change.path}")
                } else {
                    writeFileAtomically(target, change.bytes!!)
                }
                applied += change.path
            }
            val updated = refreshLocalSkill(current.skillDir)
                ?: throw SkillOperationException("operation_failed", "文件已应用但 Skill 无法重新解析")
            return SkillPackageSaveResult(
                skill = updated,
                beforeRevision = beforeRevision,
                changedFiles = applied.sorted(),
            )
        } catch (error: Throwable) {
            applied.forEach { path ->
                runCatching {
                    val target = SkillPaths.resolveSkillFile(current.skillDir, path) ?: return@forEach
                    val old = oldBytes[path]
                    if (old == null) {
                        if (target.exists()) target.delete()
                    } else {
                        writeFileAtomically(target, old)
                    }
                }
            }
            throw error
        }
    }

    fun copySkill(
        sourceName: String,
        targetName: String,
        description: String? = null,
        license: String? = null,
        compatibility: String? = null,
        category: String? = null,
        tags: List<String>? = null,
        metadataPatch: Map<String, Any?>? = null,
        replaceMetadata: Map<String, Any?>? = null,
        sourceLabel: String? = null,
    ): SkillPackageSaveResult? {
        if (sourceName == targetName) {
            throw SkillOperationException("invalid_argument", "source_name 与 target_name 不能相同")
        }
        val sourceSkill = findSkill(sourceName)
            ?: throw SkillOperationException("not_found", "未找到源 Skill")
        if (listSkills().any { it.name == targetName }) {
            throw SkillOperationException("already_exists", "同名 Skill 已存在")
        }
        val sourceContent = readSkillText(sourceSkill, "SKILL.md")
            ?: throw SkillOperationException("not_found", "源 Skill 缺少可读的 SKILL.md")
        val targetContent = SkillDocumentEditor.patch(
            content = sourceContent,
            name = targetName,
            description = description,
            license = license,
            compatibility = compatibility,
            category = category,
            tags = tags,
            metadataPatch = metadataPatch,
            replaceMetadata = replaceMetadata,
        )
        val validation = SkillDocumentValidator.inspect(targetContent)
        if (!validation.valid || validation.name != targetName) {
            throw SkillOperationException(
                "validation_failed",
                validation.issues.firstOrNull { it.severity == SkillValidationSeverity.ERROR }?.message
                    ?: "SKILL.md 的 name 与目标名称不一致",
            )
        }
        return copySkillPackageWithContent(
            sourceName = sourceName,
            targetName = targetName,
            targetContent = targetContent,
            sourceLabel = sourceLabel,
            origin = SkillOrigins.USER,
            source = sourceLabel ?: "copy:$sourceName",
            reason = "copy:$sourceName",
        )
    }

    fun copySkillPackageWithContent(
        sourceName: String,
        targetName: String,
        targetContent: String,
        sourceLabel: String? = null,
        origin: String? = null,
        source: String? = null,
        reason: String = "copy:$sourceName",
    ): SkillPackageSaveResult? {
        val sourceSkill = findSkill(sourceName)
            ?: throw SkillOperationException("not_found", "未找到源 Skill")
        if (sourceName != targetName && listSkills().any { it.name == targetName }) {
            throw SkillOperationException("already_exists", "同名 Skill 已存在")
        }
        val validation = SkillDocumentValidator.inspect(targetContent)
        if (!validation.valid || validation.name != targetName) {
            throw SkillOperationException(
                "validation_failed",
                validation.issues.firstOrNull { it.severity == SkillValidationSeverity.ERROR }?.message
                    ?: "SKILL.md 的 name 与目标名称不一致",
            )
        }
        val staging = createTempSkillDir(getSkillsDir(), targetName, "copy") ?: return null
        val populated = runCatching {
            SkillPackageFiles.copyDirectory(sourceSkill.skillDir, staging)
            writeFileAtomically(
                SkillPaths.resolveSkillFile(staging, "SKILL.md")
                    ?: error("目标 SKILL.md 路径越界"),
                targetContent.toByteArray(Charsets.UTF_8),
            )
            true
        }.getOrDefault(false)
        if (!populated) {
            staging.deleteRecursively()
            return null
        }
        return commitStagedSkill(
            targetName = targetName,
            staging = staging,
            replacing = null,
            reason = reason,
            recordHistory = false,
            origin = origin ?: SkillOrigins.USER,
            source = source ?: sourceLabel ?: "copy:$sourceName",
            changedFiles = runCatching { SkillPackageFiles.listEntries(staging).map { it.relativePath } }
                .getOrDefault(emptyList()),
        )
    }

    fun importSkillFiles(
        files: Map<String, ByteArray>,
        sourceLabel: String?,
        conflictPolicy: SkillImportConflictPolicy = SkillImportConflictPolicy.REJECT,
        origin: String = SkillOrigins.IMPORT,
        reason: String = "import",
    ): SkillMetadata {
        val normalized = runCatching {
            SkillPackageFiles.normalizeAndValidate(files, limits = DiskSkillPackageLimits)
        }.getOrElse {
            throw SkillOperationException("invalid_argument", it.message ?: "Skill 包不合法")
        }
        val skillMd = normalized.getValue("SKILL.md").toString(Charsets.UTF_8)
        val validation = SkillDocumentValidator.inspect(skillMd)
        if (!validation.valid) {
            throw SkillOperationException(
                "validation_failed",
                validation.issues.firstOrNull { it.severity == SkillValidationSeverity.ERROR }?.message
                    ?: "SKILL.md 校验失败",
            )
        }
        val baseName = validation.name
            ?: throw SkillOperationException("validation_failed", "SKILL.md 缺少 name")
        val existingLocal = findUserSkillMissingBuiltin(baseName)
        val builtinExists = listSkills().any { it.builtin && it.name == baseName }
        val targetName = when {
            existingLocal == null && !builtinExists -> baseName
            conflictPolicy == SkillImportConflictPolicy.REJECT -> {
                throw SkillOperationException(
                    "already_exists",
                    if (builtinExists && existingLocal == null) {
                        "内置已存在同名 Skill：$baseName；请选择覆盖遮蔽或重命名导入"
                    } else {
                        "同名 Skill 已存在：$baseName；请选择覆盖或重命名导入"
                    },
                )
            }
            conflictPolicy == SkillImportConflictPolicy.OVERWRITE -> baseName
            else -> uniqueSkillName(baseName)
        }
        val replacing = if (existingLocal != null && targetName == baseName) existingLocal else null
        val finalFiles = if (targetName == baseName) {
            normalized
        } else {
            val renamedMd = SkillDocumentEditor.patch(skillMd, name = targetName)
            val renamedValidation = SkillDocumentValidator.inspect(renamedMd)
            if (!renamedValidation.valid) {
                throw SkillOperationException("validation_failed", "重命名后的 SKILL.md 校验失败")
            }
            normalized.toMutableMap().apply { put("SKILL.md", renamedMd.toByteArray(Charsets.UTF_8)) }
        }
        val saved = saveSkillPackage(
            targetName = targetName,
            files = finalFiles,
            replacing = replacing,
            reason = if (replacing == null) reason else "${reason}_overwrite",
            recordHistory = replacing != null,
            origin = origin,
            source = sourceLabel,
        ) ?: throw SkillOperationException("operation_failed", "Skill 导入失败")
        return saved.skill
    }

    fun importSkillMarkdown(
        content: String,
        sourceLabel: String?,
        conflictPolicy: SkillImportConflictPolicy = SkillImportConflictPolicy.OVERWRITE,
        origin: String = SkillOrigins.IMPORT,
    ): SkillMetadata = importSkillFiles(
        files = mapOf("SKILL.md" to content.toByteArray(Charsets.UTF_8)),
        sourceLabel = sourceLabel,
        conflictPolicy = conflictPolicy,
        origin = origin,
        reason = "import_markdown",
    )

    /**
     * 流式导入 ZIP（可包含一个或多个嵌套 Skill）。ZIP 先安全解压到缓存目录，
     * 再逐个走统一校验、历史、冲突策略、限额与原子替换路径。
     */
    fun importSkillZip(
        input: InputStream,
        sourceLabel: String?,
        conflictPolicy: SkillImportConflictPolicy = SkillImportConflictPolicy.REJECT,
        origin: String = SkillOrigins.IMPORT,
    ): List<String> {
        val cacheRoot = context.cacheDir
        if (!cacheRoot.exists()) cacheRoot.mkdirs()
        val staging = cacheRoot.resolve(".skill-zip-${System.nanoTime()}")
        try {
            val extracted = SkillZipImporter.extract(input, staging, DiskSkillPackageLimits)
            if (extracted.isEmpty()) {
                throw SkillOperationException("invalid_argument", "压缩包中未找到 SKILL.md")
            }
            val allBases = extracted.map { it.basePath }
            return extracted.map { source ->
                importExtractedSkill(
                    extractedRoot = staging,
                    source = source,
                    allBases = allBases,
                    sourceLabel = sourceLabel,
                    conflictPolicy = conflictPolicy,
                    origin = origin,
                ).name
            }.distinct()
        } finally {
            runCatching { staging.deleteRecursively() }
        }
    }

    private fun importExtractedSkill(
        extractedRoot: File,
        source: ExtractedSkillSource,
        allBases: List<String>,
        sourceLabel: String?,
        conflictPolicy: SkillImportConflictPolicy,
        origin: String,
    ): SkillMetadata {
        val sourceDir = if (source.basePath.isBlank()) extractedRoot else File(extractedRoot, source.basePath)
        val skillMd = SkillPackageFiles.readText(sourceDir, "SKILL.md", maxBytes = MAX_SKILL_MD_BYTES)
            ?: throw SkillOperationException("invalid_argument", "无法读取 ${source.skillMdPath}，或不是有效 UTF-8")
        val validation = SkillDocumentValidator.inspect(skillMd)
        if (!validation.valid) {
            throw SkillOperationException(
                "validation_failed",
                "${source.skillMdPath}: " +
                    (validation.issues.firstOrNull { it.severity == SkillValidationSeverity.ERROR }?.message
                        ?: "SKILL.md 校验失败"),
            )
        }
        val baseName = validation.name
            ?: throw SkillOperationException("validation_failed", "SKILL.md 缺少 name")
        val existingLocal = findUserSkillMissingBuiltin(baseName)
        val builtinExists = listSkills().any { it.builtin && it.name == baseName }
        val targetName = when {
            existingLocal == null && !builtinExists -> baseName
            conflictPolicy == SkillImportConflictPolicy.REJECT -> {
                throw SkillOperationException("already_exists", "同名 Skill 已存在：$baseName")
            }
            conflictPolicy == SkillImportConflictPolicy.OVERWRITE -> baseName
            else -> uniqueSkillName(baseName)
        }
        val replacing = if (existingLocal != null && targetName == baseName) existingLocal else null
        val finalMd = if (targetName == baseName) skillMd else SkillDocumentEditor.patch(skillMd, name = targetName)
        val finalValidation = SkillDocumentValidator.inspect(finalMd)
        if (!finalValidation.valid) {
            throw SkillOperationException("validation_failed", "重命名后的 SKILL.md 校验失败")
        }
        val staging = createTempSkillDir(getSkillsDir(), targetName, "import") ?: error("无法创建导入 staging")
        val populated = runCatching {
            SkillZipImporter.copySkillFiles(
                extractedRoot = extractedRoot,
                basePath = source.basePath,
                allBases = allBases,
                targetRoot = staging,
                limits = DiskSkillPackageLimits,
            )
            writeFileAtomically(
                SkillPaths.resolveSkillFile(staging, "SKILL.md")
                    ?: error("目标 SKILL.md 路径越界"),
                finalMd.toByteArray(Charsets.UTF_8),
            )
            true
        }.getOrElse {
            staging.deleteRecursively()
            throw it
        }
        if (!populated) {
            staging.deleteRecursively()
            throw SkillOperationException("operation_failed", "Skill 导入暂存失败")
        }
        return commitStagedSkill(
            targetName = targetName,
            staging = staging,
            replacing = replacing,
            reason = if (replacing == null) "import_zip" else "import_zip_overwrite",
            recordHistory = replacing != null,
            origin = origin,
            source = sourceLabel,
            changedFiles = runCatching { SkillPackageFiles.listEntries(staging).map { it.relativePath } }
                .getOrDefault(emptyList()),
        )?.skill ?: throw SkillOperationException("operation_failed", "Skill 导入失败")
    }

    private fun uniqueSkillName(baseName: String): String {
        val existing = listSkills().mapTo(HashSet()) { it.name }
        var suffix = 2
        while (true) {
            val candidate = "$baseName-$suffix"
            if (candidate.length <= SkillValidator.MAX_NAME_LENGTH && candidate !in existing) return candidate
            suffix++
        }
    }

    fun saveSkillFileBytesAtomically(skillName: String, files: Map<String, ByteArray>): Boolean {
        return runCatching {
            val normalized = SkillPackageFiles.normalizeAndValidate(files, limits = DiskSkillPackageLimits)
            val validation = SkillDocumentValidator.inspect(normalized.getValue("SKILL.md").toString(Charsets.UTF_8))
            if (!validation.valid || validation.name != skillName) return false
            val existing = findUserSkillMissingBuiltin(skillName)
            saveSkillPackage(
                targetName = skillName,
                files = normalized,
                replacing = existing,
                reason = if (existing == null) "create" else "update",
                recordHistory = existing != null,
            ) != null
        }.getOrDefault(false)
    }

    private fun commitStagedSkill(
        targetName: String,
        staging: File,
        replacing: SkillMetadata?,
        reason: String,
        recordHistory: Boolean,
        origin: String?,
        source: String?,
        changedFiles: List<String>,
    ): SkillPackageSaveResult? {
        val skillsDir = getSkillsDir()
        val targetDir = resolveSkillDir(targetName)
        if (targetDir == null) {
            staging.deleteRecursively()
            return null
        }
        val targetCanonical = targetDir.canonicalFile
        val previousDir = replacing?.skillDir
        val previousCanonical = previousDir?.canonicalFile
        if (replacing == null && targetDir.exists()) {
            staging.deleteRecursively()
            return null
        }
        if (replacing != null && targetDir.exists() && targetCanonical != previousCanonical) {
            staging.deleteRecursively()
            return null
        }
        val previousIsTarget = previousCanonical != null && previousCanonical == targetCanonical
        val oldDirectoryName = previousDir?.name
        val beforeCatalog = oldDirectoryName?.let(::findLocalCatalogEntry)
        val beforeRevision = if (recordHistory && replacing != null) {
            historyStore.recordDirectory(replacing, replacing.skillDir, reason)
        } else {
            null
        }

        var targetBackup: File? = null
        var previousBackup: File? = null
        var committed = false
        try {
            if (targetDir.exists()) {
                targetBackup = createTempSkillPath(skillsDir, targetDir.name, "backup")
                    ?: return null
                check(targetDir.renameTo(targetBackup)) { "无法备份原 Skill 目录" }
            }
            if (!previousIsTarget && previousDir != null && previousDir.exists()) {
                previousBackup = createTempSkillPath(skillsDir, previousDir.name, "backup")
                    ?: return null
                check(previousDir.renameTo(previousBackup)) { "无法备份待重命名的 Skill 目录" }
            }
            check(staging.renameTo(targetDir)) { "无法写入新的 Skill 目录" }
            committed = true
        } catch (error: Throwable) {
            Log.w(TAG, "commitStagedSkill: Failed to save $targetName", error)
            if (previousBackup?.exists() == true && previousDir != null && !previousDir.exists()) {
                previousBackup.renameTo(previousDir)
            }
            if (targetBackup?.exists() == true && !targetDir.exists()) {
                targetBackup.renameTo(targetDir)
            }
            staging.takeIf { it.exists() }?.deleteRecursively()
            return null
        } finally {
            if (staging.exists()) staging.deleteRecursively()
            if (committed && targetBackup?.exists() == true) targetBackup.deleteRecursively()
            if (committed && previousBackup?.exists() == true) previousBackup.deleteRecursively()
        }

        if (replacing != null && replacing.name != targetName) {
            if (historyStore.move(replacing.name, targetName)) {
                // move 内部已经处理冲突；失败时保留旧历史，不阻断新版本
            }
        }
        if (oldDirectoryName != null && oldDirectoryName != targetDir.name) {
            removeUserCatalogEntry(oldDirectoryName)
        }
        val record = writeCatalogForSkillDir(
            skillDir = targetDir,
            origin = origin ?: beforeCatalog?.origin ?: SkillOrigins.USER,
            source = source ?: beforeCatalog?.source,
            importedAt = beforeCatalog?.imported_at?.takeIf { it > 0 } ?: System.currentTimeMillis(),
        ) ?: return null
        val metadata = parseSkillDir(
            skillDir = targetDir,
            builtin = false,
            manifestItem = null,
            catalogEntries = listOf(record),
        ).getOrNull()?.first ?: return null
        return SkillPackageSaveResult(
            skill = metadata,
            beforeRevision = beforeRevision,
            changedFiles = changedFiles,
        )
    }

    private fun refreshLocalSkill(skillDir: File): SkillMetadata? {
        val existing = findLocalCatalogEntry(skillDir.name)
        val record = writeCatalogForSkillDir(
            skillDir = skillDir,
            origin = existing?.origin ?: SkillOrigins.USER,
            source = existing?.source,
            importedAt = existing?.imported_at?.takeIf { it > 0 } ?: System.currentTimeMillis(),
        ) ?: return null
        return parseSkillDir(
            skillDir = skillDir,
            builtin = false,
            manifestItem = null,
            catalogEntries = listOf(record),
        ).getOrNull()?.first
    }

    private fun enforceFileChangeLimits(skillDir: File, path: String, bytes: ByteArray) {
        val entries = SkillPackageFiles.listEntries(skillDir)
        val old = entries.firstOrNull { it.relativePath == path }
        val count = entries.size + if (old == null) 1 else 0
        val total = entries.sumOf { it.size } - (old?.size ?: 0L) + bytes.size.toLong()
        require(count <= SKILL_DISK_PACKAGE_MAX_FILES) {
            "Skill 目录文件数超过 $SKILL_DISK_PACKAGE_MAX_FILES 上限"
        }
        require(bytes.size.toLong() <= SKILL_DISK_PACKAGE_MAX_FILE_BYTES) {
            "文件 $path 超过单文件 ${SKILL_DISK_PACKAGE_MAX_FILE_BYTES / 1024 / 1024} MB 上限"
        }
        require(total <= SKILL_DISK_PACKAGE_MAX_TOTAL_BYTES) {
            "Skill 目录总大小超过 ${SKILL_DISK_PACKAGE_MAX_TOTAL_BYTES / 1024 / 1024} MB 上限"
        }
    }

    private fun writeFileAtomically(target: File, bytes: ByteArray) {
        val parent = target.parentFile ?: error("目标文件没有父目录")
        if (!parent.exists() && !parent.mkdirs()) error("无法创建目录：${parent.path}")
        val temp = File(parent, ".${target.name}.${System.nanoTime()}.tmp")
        try {
            temp.writeBytes(bytes)
            try {
                Files.move(
                    temp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: Throwable) {
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    private fun resolveSkillDir(skillName: String): File? =
        SkillPaths.resolveSkillDir(getSkillsDir(), skillName)

    private fun createTempSkillPath(skillsRoot: File, skillName: String, suffix: String): File? {
        repeat(100) { attempt ->
            val candidate = skillsRoot.resolve(".$skillName.$suffix.$attempt.${System.nanoTime()}.tmp")
            if (!candidate.exists()) return candidate
        }
        return null
    }

    private fun createTempSkillDir(skillsRoot: File, skillName: String, suffix: String): File? {
        val candidate = createTempSkillPath(skillsRoot, skillName, suffix) ?: return null
        return candidate.takeIf { it.mkdirs() }
    }

    private fun findLocalCatalogEntry(directoryName: String): SkillCatalogRecord? =
        catalogStore.load().entries.firstOrNull {
            it.directory_name == directoryName && it.origin != SkillOrigins.BUILTIN
        }

    private fun writeCatalogForSkillDir(
        skillDir: File,
        origin: String,
        source: String?,
        importedAt: Long,
    ): SkillCatalogRecord? {
        return runCatching {
            val entries = SkillPackageFiles.listEntries(skillDir)
            val fingerprint = SkillPackageFiles.directoryFingerprint(skillDir)
            val record = SkillCatalogRecord(
                directory_name = skillDir.name,
                origin = origin,
                source = sanitizeSkillSource(source),
                imported_at = importedAt,
                package_digest = SkillPackageFiles.packageDigest(skillDir),
                file_count = entries.size,
                total_bytes = entries.sumOf { it.size },
                fingerprint = fingerprint,
            )
            catalogStore.upsert(record)
            record
        }.getOrNull()
    }

    private fun removeUserCatalogEntry(directoryName: String) {
        val snapshot = catalogStore.load()
        val retained = snapshot.entries.filterNot {
            it.directory_name == directoryName && it.origin != SkillOrigins.BUILTIN
        }
        if (retained.size != snapshot.entries.size || !snapshot.valid) catalogStore.save(retained)
    }

    /** 解析技能目录；无法识别时为 [InvalidSkillException]，读文件失败时为 IO 异常 */
    private fun parseSkillDir(
        skillDir: File,
        builtin: Boolean,
        manifestItem: BuiltinSkillManifestItem? = null,
        catalogEntries: List<SkillCatalogRecord> = emptyList(),
    ): Result<Pair<SkillMetadata, SkillCatalogRecord>> = runCatching {
        val skillFile = skillDir.resolve("SKILL.md")
        if (!skillFile.isFile) throw InvalidSkillException(InvalidSkillReason.MissingSkillMd)
        if (skillFile.length() > MAX_SKILL_MD_BYTES) throw InvalidSkillException(InvalidSkillReason.ReadFailed)
        val bytes = runCatching { skillFile.readBytes() }.getOrElse {
            throw InvalidSkillException(InvalidSkillReason.ReadFailed)
        }
        val content = SkillPackageFiles.decodeUtf8Strict(bytes)
            ?: throw InvalidSkillException(InvalidSkillReason.ReadFailed)
        val frontmatter = SkillFrontmatterParser.parse(content)
        val name = frontmatter["name"]?.takeIf { it.isNotBlank() }
            ?: throw InvalidSkillException(InvalidSkillReason.MissingName)
        val description = frontmatter["description"]?.takeIf { it.isNotBlank() }
            ?: throw InvalidSkillException(InvalidSkillReason.MissingDescription)

        val entries = SkillPackageFiles.listEntries(skillDir)
        val fileCount = entries.size
        val totalBytes = entries.sumOf { it.size }
        val fingerprint = SkillPackageFiles.directoryFingerprint(skillDir)
        val existingRecord = catalogEntries.firstOrNull {
            it.directory_name == skillDir.name &&
                (if (builtin) it.origin == SkillOrigins.BUILTIN else it.origin != SkillOrigins.BUILTIN)
        }
        val packageDigest = if (
            existingRecord != null &&
            existingRecord.package_digest.isNotBlank() &&
            existingRecord.fingerprint == fingerprint &&
            existingRecord.file_count == fileCount &&
            existingRecord.total_bytes == totalBytes
        ) {
            existingRecord.package_digest
        } else {
            SkillPackageFiles.packageDigest(skillDir)
        }
        val origin = if (builtin) SkillOrigins.BUILTIN else existingRecord?.origin ?: SkillOrigins.USER
        val source = if (builtin) {
            existingRecord?.source ?: manifestItem?.zip?.let { "builtin:$it" }
        } else {
            sanitizeSkillSource(existingRecord?.source)
        }
        val importedAt = existingRecord?.imported_at?.takeIf { it > 0 }
            ?: skillDir.lastModified()
        val record = SkillCatalogRecord(
            directory_name = skillDir.name,
            origin = origin,
            source = sanitizeSkillSource(source),
            imported_at = importedAt,
            package_digest = packageDigest,
            file_count = fileCount,
            total_bytes = totalBytes,
            fingerprint = fingerprint,
        )
        val metadataMap = normalizeMetadataMap(frontmatter.raw("metadata") as? Map<*, *>)
        val metadata = SkillMetadata(
            name = name,
            description = description,
            license = frontmatter.raw("license") as? String,
            compatibility = frontmatter["compatibility"],
            category = frontmatter.raw("category") as? String,
            tags = frontmatter.getStringList("tags"),
            metadata = metadataMap,
            frontmatter = frontmatter.toMap(),
            skillDir = skillDir,
            builtin = builtin,
            version = frontmatter["version"]
                ?: frontmatter.metadataVersion()
                ?: manifestItem?.version,
            updatedAt = skillFile.lastModified(),
            revision = packageDigest.take(12),
            packageDigest = packageDigest,
            fileCount = fileCount,
            totalBytes = totalBytes,
            origin = origin,
            source = record.source,
            importedAt = importedAt,
            promptDescription = manifestItem?.prompt_description,
            defaultEnabledForDefaultAssistant = manifestItem?.default_enabled_for_default_assistant == true,
        )
        metadata to record
    }

    private fun skillFileBytes(skill: SkillMetadata): Map<String, ByteArray> =
        SkillPackageFiles.collect(skill.skillDir)
}

data class SkillPackageSaveResult(
    val skill: SkillMetadata,
    val beforeRevision: SkillRevisionRecord? = null,
    val changedFiles: List<String> = emptyList(),
)

/** 用户技能目录下无法识别为技能的目录 */
data class InvalidSkillDir(
    val dirName: String,
    val reason: InvalidSkillReason,
)

enum class InvalidSkillReason {
    MissingSkillMd,
    MissingName,
    MissingDescription,
    ReadFailed,
}

private class InvalidSkillException(val reason: InvalidSkillReason) : Exception(reason.name)

data class SkillMetadata(
    val name: String,
    val description: String,
    val compatibility: String? = null,
    val skillDir: File,
    /** 内置技能，来自 assets 解压，只读 */
    val builtin: Boolean = false,
    val version: String? = null,
    val updatedAt: Long = 0L,
    val revision: String = "",
    val license: String? = null,
    val category: String? = null,
    val tags: List<String> = emptyList(),
    val metadata: Map<String, Any?> = emptyMap(),
    val frontmatter: Map<String, Any?> = emptyMap(),
    val packageDigest: String = "",
    val fileCount: Int = 0,
    val totalBytes: Long = 0L,
    val origin: String = "user",
    val source: String? = null,
    val importedAt: Long = 0L,
    val promptDescription: String? = null,
    val defaultEnabledForDefaultAssistant: Boolean = false,
) {
    val skillFile: File get() = skillDir.resolve("SKILL.md")
}
