package me.rerere.rikkahub.data.skills

import kotlinx.serialization.Serializable
import me.rerere.rikkahub.utils.JsonInstant
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import kotlin.uuid.Uuid

internal const val SKILL_PACKAGE_MAX_FILES = 200
internal const val SKILL_PACKAGE_MAX_FILE_BYTES = 2 * 1024 * 1024
internal const val SKILL_PACKAGE_MAX_TOTAL_BYTES = 10 * 1024 * 1024
private const val SKILL_HISTORY_LIMIT = 20

@Serializable
data class SkillRevisionRecord(
    val revision: String,
    val skill_name: String,
    val directory_name: String,
    val created_at: Long,
    val reason: String,
    val version: String? = null,
    val revision_hash: String = "",
)

@Serializable
data class SkillArchiveRecord(
    val id: String,
    val skill_name: String,
    val description: String,
    val version: String? = null,
    val archived_at: Long,
    val reason: String = "",
    val bound_assistant_ids: List<String> = emptyList(),
)

internal object SkillPackageFiles {
    fun normalizeAndValidate(
        raw: Map<String, ByteArray>,
        requireSkillMd: Boolean = true,
    ): Map<String, ByteArray> {
        require(raw.size <= SKILL_PACKAGE_MAX_FILES) {
            "Skill 包最多包含 $SKILL_PACKAGE_MAX_FILES 个文件"
        }
        var total = 0L
        val result = linkedMapOf<String, ByteArray>()
        raw.forEach { (rawPath, bytes) ->
            val path = normalizePath(rawPath)
            require(path !in result) { "Skill 包存在重复路径：$path" }
            require(bytes.size <= SKILL_PACKAGE_MAX_FILE_BYTES) {
                "文件 $path 超过单文件 ${SKILL_PACKAGE_MAX_FILE_BYTES / 1024} KB 上限"
            }
            total += bytes.size
            require(total <= SKILL_PACKAGE_MAX_TOTAL_BYTES) {
                "Skill 包总大小超过 ${SKILL_PACKAGE_MAX_TOTAL_BYTES / 1024 / 1024} MB 上限"
            }
            result[path] = bytes
        }
        if (requireSkillMd) {
            require("SKILL.md" in result) { "Skill 包必须包含 SKILL.md" }
        }
        return result
    }

    fun normalizePath(rawPath: String): String {
        val path = rawPath.replace('\\', '/').trim().removePrefix("./")
        require(path.isNotEmpty()) { "文件路径不能为空" }
        require(!path.startsWith('/')) { "文件路径必须为相对路径：$rawPath" }
        require(path.split('/').none { it.isEmpty() || it == "." || it == ".." }) {
            "文件路径不合法：$rawPath"
        }
        require(path.none { it.isISOControl() }) { "文件路径包含控制字符" }
        return path
    }

    fun collect(root: File): Map<String, ByteArray> {
        if (!root.isDirectory) return emptyMap()
        val canonicalRoot = root.canonicalFile
        val allFiles = canonicalRoot.walkTopDown()
            .filter { it.isFile }
            .filter { candidate ->
                val canonical = candidate.canonicalFile
                canonical.path == canonicalRoot.path || canonical.path.startsWith(canonicalRoot.path + File.separator)
            }
            .sortedBy { it.relativeTo(canonicalRoot).invariantSeparatorsPath }
            .toList()
        require(allFiles.size <= SKILL_PACKAGE_MAX_FILES) {
            "Skill 目录文件数超过 $SKILL_PACKAGE_MAX_FILES 上限"
        }
        var total = 0L
        val result = linkedMapOf<String, ByteArray>()
        allFiles.forEach { file ->
            val relative = file.relativeTo(canonicalRoot).invariantSeparatorsPath
            val bytes = file.readBytes()
            require(bytes.size <= SKILL_PACKAGE_MAX_FILE_BYTES) {
                "文件 $relative 超过单文件 ${SKILL_PACKAGE_MAX_FILE_BYTES / 1024} KB 上限"
            }
            total += bytes.size
            require(total <= SKILL_PACKAGE_MAX_TOTAL_BYTES) {
                "Skill 目录总大小超过 ${SKILL_PACKAGE_MAX_TOTAL_BYTES / 1024 / 1024} MB 上限"
            }
            result[relative] = bytes
        }
        return result
    }

    fun isTextPath(path: String): Boolean {
        val ext = path.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in setOf(
            "md", "txt", "json", "yaml", "yml", "toml", "xml", "html", "htm", "css",
            "js", "mjs", "cjs", "ts", "tsx", "jsx", "py", "sh", "bash", "ps1", "bat",
            "kt", "kts", "java", "c", "h", "cpp", "hpp", "cs", "go", "rs", "rb", "php",
            "csv", "tsv", "sql", "ini", "cfg", "conf", "gitignore",
        )
    }
}

internal fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }

internal class SkillHistoryStore(
    private val root: File,
) {
    fun record(
        skill: SkillMetadata,
        files: Map<String, ByteArray>,
        reason: String,
    ): SkillRevisionRecord? {
        if (files.isEmpty()) return null
        val skillRoot = historyDir(skill.name)
        skillRoot.mkdirs()
        val skillMdHash = files["SKILL.md"]?.let { sha256Hex(it).take(8) }.orEmpty()
        var revision = "${System.currentTimeMillis()}-$skillMdHash"
        var suffix = 2
        while (skillRoot.resolve(revision).exists()) {
            revision = "${System.currentTimeMillis()}-$skillMdHash-$suffix"
            suffix++
        }
        val record = SkillRevisionRecord(
            revision = revision,
            skill_name = skill.name,
            directory_name = skill.skillDir.name,
            created_at = System.currentTimeMillis(),
            reason = reason,
            version = SkillFrontmatterParser.parse(files.getValue("SKILL.md").toString(Charsets.UTF_8))["version"],
            revision_hash = skillMdHash,
        )
        val revisionDir = skillRoot.resolve(revision)
        val packageDir = revisionDir.resolve("package")
        packageDir.mkdirs()
        val written = runCatching {
            files.forEach { (relativePath, bytes) ->
                val safePath = SkillPackageFiles.normalizePath(relativePath)
                val target = packageDir.resolve(safePath).canonicalFile
                require(target.path.startsWith(packageDir.canonicalPath + File.separator)) {
                    "历史快照路径越界：$safePath"
                }
                target.parentFile?.mkdirs()
                target.writeBytes(bytes)
            }
            revisionDir.resolve("metadata.json").writeText(JsonInstant.encodeToString(record))
        }.isSuccess
        if (!written) {
            revisionDir.deleteRecursively()
            return null
        }
        prune(skill.name)
        return record
    }

    fun list(skillName: String, limit: Int = SKILL_HISTORY_LIMIT): List<SkillRevisionRecord> {
        val dir = historyDir(skillName)
        val records = dir.listFiles()
            ?.filter { it.isDirectory }
            ?.mapNotNull { revisionDir ->
                val metadata = revisionDir.resolve("metadata.json")
                if (!metadata.isFile) return@mapNotNull null
                runCatching {
                    JsonInstant.decodeFromString<SkillRevisionRecord>(metadata.readText())
                }.getOrNull()
            }
            .orEmpty()
            .sortedWith(compareByDescending<SkillRevisionRecord> { it.created_at }.thenByDescending { it.revision })
        return records.take(limit.coerceIn(1, SKILL_HISTORY_LIMIT))
    }

    fun readPackage(skillName: String, revision: String): Map<String, ByteArray>? {
        if (revision.contains('/') || revision.contains('\\') || revision == "." || revision == "..") return null
        val packageDir = historyDir(skillName).resolve(revision).resolve("package")
        if (!packageDir.isDirectory) return null
        return runCatching { SkillPackageFiles.collect(packageDir) }.getOrNull()
    }

    fun clear(skillName: String): Boolean {
        val dir = historyDir(skillName)
        if (!dir.exists()) return true
        return dir.deleteRecursively()
    }

    /**
     * 将历史从旧名称迁移到新名称。
     *
     * 目标已存在时逐项合并并为冲突项生成唯一目录名，绝不覆盖或丢弃任何版本。
     * 返回 false 时源目录中尚未迁移的内容会保留下来，调用方不能据此删除源目录。
     */
    fun move(previousName: String, newName: String): Boolean {
        if (previousName == newName) return true
        val source = historyDir(previousName)
        if (!source.exists()) return true
        val target = historyDir(newName)
        target.parentFile?.mkdirs()
        if (!target.exists()) {
            if (source.renameTo(target)) return true
        }
        if (!target.isDirectory && !target.mkdirs()) return false
        var movedAll = true
        source.listFiles().orEmpty().forEach { child ->
            val destination = uniqueDestination(target, child.name)
            val moved = runCatching {
                if (child.renameTo(destination)) {
                    true
                } else {
                    if (child.isDirectory) {
                        child.copyRecursively(destination, overwrite = false)
                    } else {
                        child.copyTo(destination, overwrite = false)
                    }
                    if (child.deleteRecursively()) {
                        true
                    } else {
                        destination.deleteRecursively()
                        false
                    }
                }
            }.getOrElse {
                if (destination.exists() && child.exists()) destination.deleteRecursively()
                false
            }
            if (!moved) movedAll = false
        }
        if (movedAll && source.listFiles().orEmpty().isEmpty()) {
            source.deleteRecursively()
        }
        return movedAll
    }

    private fun uniqueDestination(target: File, childName: String): File {
        val direct = target.resolve(childName)
        if (!direct.exists()) return direct
        var suffix = 1
        while (true) {
            val candidate = target.resolve(
                if (suffix == 1) "$childName-moved" else "$childName-moved-$suffix",
            )
            if (!candidate.exists()) return candidate
            suffix++
        }
    }

    private fun prune(skillName: String) {
        val dir = historyDir(skillName)
        val revisions = dir.listFiles()
            ?.filter { it.isDirectory }
            ?.sortedWith(compareByDescending<File> { it.lastModified() }.thenByDescending { it.name })
            .orEmpty()
        revisions.drop(SKILL_HISTORY_LIMIT).forEach { it.deleteRecursively() }
    }

    private fun historyDir(skillName: String): File =
        root.resolve(sha256Hex(skillName.toByteArray()).take(16))
}

internal class SkillArchiveStore(
    private val root: File,
) {
    fun archive(
        skill: SkillMetadata,
        files: Map<String, ByteArray>,
        reason: String,
        boundAssistantIds: List<String>,
    ): SkillArchiveRecord? {
        if (skill.builtin || files.isEmpty()) return null
        val id = "skill-${System.currentTimeMillis()}-${Uuid.random().toString().take(8)}"
        val archiveDir = root.resolve(id)
        val packageDir = archiveDir.resolve("package")
        if (!packageDir.exists() && !packageDir.mkdirs()) return null
        val record = SkillArchiveRecord(
            id = id,
            skill_name = skill.name,
            description = skill.description,
            version = skill.version,
            archived_at = System.currentTimeMillis(),
            reason = reason,
            bound_assistant_ids = boundAssistantIds.distinct(),
        )
        val written = runCatching {
            files.forEach { (relativePath, bytes) ->
                val safePath = SkillPackageFiles.normalizePath(relativePath)
                val target = packageDir.resolve(safePath).canonicalFile
                require(target.path.startsWith(packageDir.canonicalPath + File.separator)) {
                    "归档路径越界：$safePath"
                }
                target.parentFile?.mkdirs()
                target.writeBytes(bytes)
            }
            archiveDir.resolve("metadata.json").writeText(JsonInstant.encodeToString(record))
        }.isSuccess
        if (!written) {
            archiveDir.deleteRecursively()
            return null
        }
        return record
    }

    fun list(): List<SkillArchiveRecord> =
        root.listFiles()
            ?.filter { it.isDirectory }
            ?.mapNotNull { dir ->
                val metadata = dir.resolve("metadata.json")
                if (!metadata.isFile) return@mapNotNull null
                runCatching {
                    JsonInstant.decodeFromString<SkillArchiveRecord>(metadata.readText())
                }.getOrNull()
            }
            .orEmpty()
            .sortedByDescending { it.archived_at }

    fun readFiles(archiveId: String): Map<String, ByteArray>? {
        if (!isSafeArchiveId(archiveId)) return null
        val packageDir = root.resolve(archiveId).resolve("package")
        if (!packageDir.isDirectory) return null
        return runCatching { SkillPackageFiles.collect(packageDir) }.getOrNull()
    }

    fun delete(archiveId: String): Boolean {
        if (!isSafeArchiveId(archiveId)) return false
        val dir = root.resolve(archiveId)
        if (!dir.exists()) return true
        return dir.deleteRecursively()
    }

    private fun isSafeArchiveId(archiveId: String): Boolean =
        archiveId.isNotBlank() &&
            !archiveId.contains('/') &&
            !archiveId.contains('\\') &&
            archiveId !in setOf(".", "..")
}
