package me.rerere.rikkahub.data.skills

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.files.FileFolders
import java.io.File

class SkillManager(
    private val context: Context,
    private val settingsStore: SettingsStore,
) {
    companion object {
        private const val TAG = "SkillManager"
    }

    private val builtinLock = Any()

    @Volatile
    private var builtinExtracted = false

    private val historyStore by lazy {
        SkillHistoryStore(context.filesDir.resolve("skill_history"))
    }

    private val archiveStore by lazy {
        SkillArchiveStore(context.filesDir.resolve("skill_archive"))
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
     * 确保内置技能已从 assets 解压到 [getBuiltinSkillsDir]，每个进程只检查一次。
     */
    fun ensureBuiltinSkillsExtracted() {
        if (builtinExtracted) return
        synchronized(builtinLock) {
            if (builtinExtracted) return
            runCatching {
                BuiltinSkills.extractIfNeeded(context, getBuiltinSkillsDir())
            }.onFailure {
                Log.w(TAG, "ensureBuiltinSkillsExtracted: Failed to extract builtin skills", it)
            }
            builtinExtracted = true
        }
    }

    /**
     * 列出所有可用技能：用户技能 + 内置技能，同名时用户技能覆盖内置技能。
     */
    fun listSkills(): List<SkillMetadata> = mergeWithBuiltinSkills(
        local = listSkillsIn(getSkillsDir(), builtin = false),
        builtin = listBuiltinSkills(),
    )

    fun findSkill(name: String): SkillMetadata? = listSkills().firstOrNull { it.name == name }

    private fun listBuiltinSkills(): List<SkillMetadata> {
        ensureBuiltinSkillsExtracted()
        return listSkillsIn(getBuiltinSkillsDir(), builtin = true)
    }

    private fun listSkillsIn(root: File, builtin: Boolean): List<SkillMetadata> =
        skillDirsIn(root).mapNotNull { parseSkillDir(it, builtin).getOrNull() }

    /**
     * 列出用户技能目录下无法识别为技能的目录，如空目录、缺少 SKILL.md 或 frontmatter 不完整。
     * 这些目录不会出现在 [listSkills] 中，单独列出来让用户清理。
     */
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
        // 列表展示期间目录可能已在工作区里补全成有效技能，删除前再确认一次
        if (parseSkillDir(dir, builtin = false).isSuccess) return@withContext false
        dir.deleteRecursively()
    }

    // 跳过隐藏目录，如原子写入残留的 .<name>.staging.N.tmp
    private fun skillDirsIn(root: File): List<File> =
        root.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }.orEmpty()

    fun saveSkill(name: String, content: String): SkillMetadata? {
        // 通过原子写入(staging + rename)落盘，避免直接 mkdirs 失败时
        // writeText 抛出 FileNotFoundException 导致崩溃
        val existing = findSkill(name)?.takeUnless { it.builtin }
        val files = linkedMapOf<String, ByteArray>()
        if (existing != null) {
            runCatching { SkillPackageFiles.collect(existing.skillDir) }.getOrNull()?.let(files::putAll)
        }
        files["SKILL.md"] = content.toByteArray()
        if (!saveSkillFileBytesAtomically(name, files)) {
            return null
        }
        val skillDir = resolveSkillDir(name) ?: return null
        return parseSkillDir(skillDir, builtin = false).getOrNull()
    }

    fun readSkillFiles(skill: SkillMetadata): Map<String, ByteArray> =
        SkillPackageFiles.collect(skill.skillDir)

    fun listSkillHistory(name: String, limit: Int = 20): List<SkillRevisionRecord> =
        historyStore.list(name, limit)

    fun readSkillRevision(name: String, revision: String): Map<String, ByteArray>? =
        historyStore.readPackage(name, revision)

    /**
     * 仅把完整 Skill 包写入归档，不移除活动目录。调用方完成权限与绑定更新后，
     * 再通过 [removeSkillDirectory] 删除活动包；失败时可丢弃归档或补偿恢复绑定。
     */
    fun createSkillArchive(
        skill: SkillMetadata,
        reason: String,
        boundAssistantIds: List<String>,
    ): SkillArchiveRecord? {
        if (skill.builtin) return null
        val files = runCatching { readSkillFiles(skill) }.getOrNull() ?: return null
        return archiveStore.archive(skill, files, reason, boundAssistantIds)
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
    ): SkillPackageSaveResult? {
        val normalized = SkillPackageFiles.normalizeAndValidate(files)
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
        if (targetDir == null) {
            throw IllegalArgumentException("Skill 名称不能作为目录名")
        }
        val targetCanonical = targetDir.canonicalFile
        val previousCanonical = replacing?.skillDir?.canonicalFile
        if (replacing == null && targetDir.exists()) {
            throw IllegalArgumentException("同名 Skill 已存在")
        }
        if (replacing != null && targetDir.exists() && targetCanonical != previousCanonical) {
            throw IllegalArgumentException("目标名称已被其他 Skill 占用")
        }
        // 新建同名 Skill 时清理旧对象残留；改名的目标历史先保留，成功写入后再迁移旧对象历史。
        if (replacing == null) {
            historyStore.clear(targetName)
        }
        val beforeRevision = if (recordHistory && replacing != null) {
            val oldFiles = runCatching { skillFileBytes(replacing) }.getOrNull().orEmpty()
            historyStore.record(replacing, oldFiles, reason)
        } else {
            null
        }
        val changedFiles = if (replacing == null) {
            normalized.keys.sorted()
        } else {
            val oldFiles = runCatching { skillFileBytes(replacing) }.getOrDefault(emptyMap())
            (oldFiles.keys + normalized.keys)
                .filter { oldFiles[it]?.contentEquals(normalized[it]) != true }
                .sorted()
        }
        if (!writeSkillPackageAtomic(targetName, normalized, replacing?.skillDir)) return null
        if (replacing != null && replacing.name != targetName) {
            historyStore.move(replacing.name, targetName)
        }
        val metadata = parseSkillDir(checkNotNull(resolveSkillDir(targetName)), builtin = false).getOrNull()
            ?: return null
        return SkillPackageSaveResult(
            skill = metadata,
            beforeRevision = beforeRevision,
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
        // 按技能实际所在的目录删除：在工作区里直接创建、复制或改过 name 的技能，
        // 目录名可能和 frontmatter 的 name 不一致，按 name 拼路径会找不到目录
        val skillDir = SkillPaths.resolveSkillDir(getSkillsDir(), skill.skillDir.name) ?: return@withContext false
        // 目录不存在时 deleteRecursively 也返回 true，需提前拦截，避免误清理启用状态
        if (!skillDir.exists()) return@withContext false
        val deleted = skillDir.deleteRecursively()
        if (deleted) {
            // 历史按名称索引；旧对象删除后必须切断名称复用时的历史继承。
            historyStore.clear(name)
        }
        // 还有同名技能（被覆盖的内置技能或另一个同名用户技能）会继续生效，保留启用状态
        if (deleted && listSkills().none { it.name == name }) {
            settingsStore.update { settings ->
                settings.copy(
                    assistants = settings.assistants.map { assistant ->
                        if (assistant.enabledSkills.contains(name)) {
                            assistant.copy(enabledSkills = assistant.enabledSkills - name)
                        } else {
                            assistant
                        }
                    }
                )
            }
        }
        deleted
    }

    /**
     * 只移除用户 Skill 目录并清理该名称的历史，不修改任何角色绑定。
     * 供工具在锁内完成权限检查与绑定更新后执行单次删除。
     */
    suspend fun removeSkillDirectory(skill: SkillMetadata): Boolean = withContext(Dispatchers.IO) {
        if (skill.builtin) return@withContext false
        val skillDir = SkillPaths.resolveSkillDir(getSkillsDir(), skill.skillDir.name)
            ?: return@withContext false
        if (!skillDir.exists()) return@withContext false
        val deleted = skillDir.deleteRecursively()
        if (deleted) historyStore.clear(skill.name)
        deleted
    }

    /**
     * 清理所有助手 enabledSkills 中已不存在于磁盘的技能名。
     *
     * 当用户在 App 外直接删除 /skills/ 目录下的技能时，不会走 [deleteSkill] 的清理逻辑，
     * 导致 enabledSkills 残留"幽灵"技能名，使扩展入口角标计数偏大。
     */
    suspend fun pruneOrphanedEnabledSkills(): List<SkillMetadata> = withContext(Dispatchers.IO) {
        val skills = listSkills()
        val existing = skills.mapTo(HashSet()) { it.name }
        settingsStore.update { settings ->
            var changed = false
            val newAssistants = settings.assistants.map { assistant ->
                val pruned = assistant.enabledSkills.filterTo(LinkedHashSet()) { it in existing }
                if (pruned.size != assistant.enabledSkills.size) {
                    changed = true
                    assistant.copy(enabledSkills = pruned)
                } else {
                    assistant
                }
            }
            if (changed) settings.copy(assistants = newAssistants) else settings
        }
        skills
    }

    fun saveSkillFile(skillName: String, relativePath: String, content: String): Boolean {
        val skillDir = resolveSkillDir(skillName) ?: return false
        val target = SkillPaths.resolveSkillFile(skillDir, relativePath) ?: return false
        val parent = target.parentFile ?: return false
        // 先写同目录临时文件再 rename 覆盖，避免写到一半失败时损坏原文件；
        // IO 异常（如 mkdirs 失败导致 FileNotFoundException）转为返回 false，不向调用方抛出
        val tempFile = parent.resolve(".${target.name}.tmp")
        return try {
            if (!parent.exists() && !parent.mkdirs()) return false
            tempFile.writeText(content)
            tempFile.renameTo(target)
        } catch (e: Exception) {
            Log.w(TAG, "saveSkillFile: Failed to save $skillName/$relativePath", e)
            false
        } finally {
            if (tempFile.exists()) tempFile.delete()
        }
    }

    fun saveSkillFileBytesAtomically(skillName: String, files: Map<String, ByteArray>): Boolean {
        val skillMd = files["SKILL.md"] ?: return false
        // 目录名必须和 SKILL.md 的 name 一致，否则之后按名字找不到目录
        if (SkillValidator.validate(skillMd.toString(Charsets.UTF_8)).getOrNull() != skillName) {
            Log.w(TAG, "saveSkillFilesAtomically: Invalid SKILL.md for $skillName")
            return false
        }
        val normalized = runCatching { SkillPackageFiles.normalizeAndValidate(files) }.getOrElse {
            Log.w(TAG, "saveSkillFilesAtomically: Invalid package for $skillName", it)
            return false
        }
        return writeSkillPackageAtomic(skillName, normalized, previousDir = null)
    }

    private fun writeSkillPackageAtomic(
        directoryName: String,
        files: Map<String, ByteArray>,
        previousDir: File?,
    ): Boolean {
        val skillsDir = getSkillsDir()
        val targetDir = resolveSkillDir(directoryName) ?: return false
        val previousCanonical = previousDir?.canonicalFile
        val targetCanonical = targetDir.canonicalFile
        val previousIsTarget = previousCanonical != null && previousCanonical == targetCanonical
        val stagingDir = createTempSkillDir(skillsDir, directoryName, "staging") ?: return false
        var targetBackup: File? = null
        var previousBackup: File? = null
        var committed = false

        try {
            for ((relativePath, content) in files) {
                val target = SkillPaths.resolveSkillFile(stagingDir, relativePath) ?: return false
                target.parentFile?.mkdirs()
                target.writeBytes(content)
            }

            if (!stagingDir.resolve("SKILL.md").exists()) return false

            if (targetDir.exists()) {
                targetBackup = createTempSkillDir(skillsDir, directoryName, "backup") ?: return false
                check(targetDir.renameTo(targetBackup)) { "无法备份原 Skill 目录" }
            }

            if (!previousIsTarget && previousDir != null && previousDir.exists()) {
                previousBackup = createTempSkillDir(skillsDir, previousDir.name, "backup")
                    ?: error("无法创建重命名备份目录")
                check(previousDir.renameTo(previousBackup)) { "无法备份待重命名的 Skill 目录" }
            }

            check(stagingDir.renameTo(targetDir)) { "无法写入新的 Skill 目录" }
            committed = true
            return true
        } catch (e: Exception) {
            Log.w(TAG, "saveSkillFilesAtomically: Failed to save $directoryName", e)
            if (previousBackup?.exists() == true && previousDir != null && !previousDir.exists()) {
                previousBackup.renameTo(previousDir)
            }
            if (targetBackup?.exists() == true && !targetDir.exists()) {
                targetBackup.renameTo(targetDir)
            }
            return false
        } finally {
            if (stagingDir.exists()) {
                stagingDir.deleteRecursively()
            }
            if (committed && targetBackup?.exists() == true && targetDir.exists()) {
                targetBackup.deleteRecursively()
            }
            if (committed && previousBackup?.exists() == true && previousDir?.exists() == true) {
                previousBackup.deleteRecursively()
            }
        }
    }

    private fun skillFileBytes(skill: SkillMetadata): Map<String, ByteArray> =
        SkillPackageFiles.collect(skill.skillDir)

    fun deleteSkillFile(skillName: String, relativePath: String): Boolean {
        val skillDir = resolveSkillDir(skillName) ?: return false
        val target = SkillPaths.resolveSkillFile(skillDir, relativePath) ?: return false
        return target.delete()
    }

    private fun resolveSkillDir(skillName: String): File? {
        return SkillPaths.resolveSkillDir(getSkillsDir(), skillName)
    }

    private fun createTempSkillDir(skillsRoot: File, skillName: String, suffix: String): File? {
        repeat(100) { attempt ->
            val candidate = skillsRoot.resolve(".$skillName.$suffix.$attempt.tmp")
            if (!candidate.exists() && candidate.mkdirs()) {
                return candidate
            }
        }
        return null
    }

    /** 解析技能目录；无法识别时为 [InvalidSkillException]，读文件失败时为 IO 异常 */
    private fun parseSkillDir(skillDir: File, builtin: Boolean): Result<SkillMetadata> = runCatching {
        val skillFile = skillDir.resolve("SKILL.md")
        if (!skillFile.isFile) throw InvalidSkillException(InvalidSkillReason.MissingSkillMd)
        val bytes = skillFile.readBytes()
        val frontmatter = SkillFrontmatterParser.parse(bytes.toString(Charsets.UTF_8))
        val name = frontmatter["name"]?.takeIf { it.isNotBlank() }
            ?: throw InvalidSkillException(InvalidSkillReason.MissingName)
        val description = frontmatter["description"]?.takeIf { it.isNotBlank() }
            ?: throw InvalidSkillException(InvalidSkillReason.MissingDescription)
        SkillMetadata(
            name = name,
            description = description,
            compatibility = frontmatter["compatibility"],
            skillDir = skillDir,
            builtin = builtin,
            version = frontmatter["version"],
            updatedAt = skillFile.lastModified(),
            revision = sha256Hex(bytes).take(12),
        )
    }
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
) {
    val skillFile: File get() = skillDir.resolve("SKILL.md")
}
