package me.rerere.rikkahub.data.skills

import kotlinx.serialization.Serializable
import me.rerere.rikkahub.utils.JsonInstant
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.Locale
import kotlin.uuid.Uuid

internal const val SKILL_DISK_PACKAGE_MAX_FILES = 5000
internal const val SKILL_DISK_PACKAGE_MAX_FILE_BYTES = 16 * 1024 * 1024
internal const val SKILL_DISK_PACKAGE_MAX_TOTAL_BYTES = 128L * 1024 * 1024

internal const val SKILL_INLINE_PACKAGE_MAX_FILES = 200
internal const val SKILL_INLINE_PACKAGE_MAX_FILE_BYTES = 2 * 1024 * 1024
internal const val SKILL_INLINE_PACKAGE_MAX_TOTAL_BYTES = 10L * 1024 * 1024

// 兼容已有调用方：默认无额外参数的校验保持较小的内联 JSON 包限额。
internal const val SKILL_PACKAGE_MAX_FILES = SKILL_INLINE_PACKAGE_MAX_FILES
internal const val SKILL_PACKAGE_MAX_FILE_BYTES = SKILL_INLINE_PACKAGE_MAX_FILE_BYTES
internal const val SKILL_PACKAGE_MAX_TOTAL_BYTES = SKILL_INLINE_PACKAGE_MAX_TOTAL_BYTES

private const val SKILL_HISTORY_LIMIT = 20
private const val COPY_BUFFER_BYTES = 64 * 1024

data class SkillPackageLimits(
    val maxFiles: Int,
    val maxFileBytes: Long,
    val maxTotalBytes: Long,
    val label: String,
)

val InlineSkillPackageLimits = SkillPackageLimits(
    maxFiles = SKILL_INLINE_PACKAGE_MAX_FILES,
    maxFileBytes = SKILL_INLINE_PACKAGE_MAX_FILE_BYTES.toLong(),
    maxTotalBytes = SKILL_INLINE_PACKAGE_MAX_TOTAL_BYTES,
    label = "内联 Skill 包",
)

val DiskSkillPackageLimits = SkillPackageLimits(
    maxFiles = SKILL_DISK_PACKAGE_MAX_FILES,
    maxFileBytes = SKILL_DISK_PACKAGE_MAX_FILE_BYTES.toLong(),
    maxTotalBytes = SKILL_DISK_PACKAGE_MAX_TOTAL_BYTES,
    label = "Skill 目录",
)

data class SkillFileEntry(
    val relativePath: String,
    val size: Long,
    val isText: Boolean,
)

data class SkillFileChunk(
    val relativePath: String,
    val size: Long,
    val offset: Long,
    val bytes: ByteArray,
    val truncated: Boolean,
)

@Serializable
data class SkillPackageFileRef(
    val path: String,
    val blob: String,
    val size: Long = 0,
)

@Serializable
data class SkillRevisionRecord(
    val revision: String,
    val skill_name: String,
    val directory_name: String,
    val created_at: Long,
    val reason: String,
    val version: String? = null,
    val revision_hash: String = "",
    val package_digest: String = "",
    val package_files: List<SkillPackageFileRef> = emptyList(),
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
    val package_digest: String = "",
    val package_files: List<SkillPackageFileRef> = emptyList(),
)

internal object SkillPackageFiles {
    fun normalizeAndValidate(
        raw: Map<String, ByteArray>,
        requireSkillMd: Boolean = true,
        limits: SkillPackageLimits = InlineSkillPackageLimits,
    ): Map<String, ByteArray> {
        require(raw.size <= limits.maxFiles) {
            "${limits.label}最多包含 ${limits.maxFiles} 个文件"
        }
        var total = 0L
        val result = linkedMapOf<String, ByteArray>()
        raw.forEach { (rawPath, bytes) ->
            val path = normalizePath(rawPath)
            require(path !in result) { "Skill 包存在重复路径：$path" }
            require(bytes.size.toLong() <= limits.maxFileBytes) {
                "文件 $path 超过单文件 ${limits.maxFileBytes / 1024 / 1024} MB 上限"
            }
            total += bytes.size
            require(total <= limits.maxTotalBytes) {
                "${limits.label}总大小超过 ${limits.maxTotalBytes / 1024 / 1024} MB 上限"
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

    fun collect(
        root: File,
        limits: SkillPackageLimits = DiskSkillPackageLimits,
    ): Map<String, ByteArray> {
        val entries = listEntries(root, limits)
        var total = 0L
        return linkedMapOf<String, ByteArray>().also { result ->
            entries.forEach { entry ->
                val file = SkillPaths.resolveSkillFile(root, entry.relativePath)
                    ?: error("Skill 文件路径越界：${entry.relativePath}")
                val bytes = file.readBytes()
                total += bytes.size
                require(total <= limits.maxTotalBytes) {
                    "${limits.label}总大小超过 ${limits.maxTotalBytes / 1024 / 1024} MB 上限"
                }
                result[entry.relativePath] = bytes
            }
        }
    }

    /**
     * 只扫描文件元数据，不加载文件内容。Skill 列表、详情页和模型侧的目录接口都走这里，
     * 避免内置的数百/上千个附属文件被反复整包读入内存。
     */
    fun listEntries(
        root: File,
        limits: SkillPackageLimits = DiskSkillPackageLimits,
    ): List<SkillFileEntry> {
        val files = filesIn(root)
        require(files.size <= limits.maxFiles) {
            "${limits.label}文件数超过 ${limits.maxFiles} 上限"
        }
        var total = 0L
        val result = ArrayList<SkillFileEntry>(files.size)
        files.forEach { file ->
            val relative = file.relativeTo(root.canonicalFile).invariantSeparatorsPath
            val size = file.length()
            require(size <= limits.maxFileBytes) {
                "文件 $relative 超过单文件 ${limits.maxFileBytes / 1024 / 1024} MB 上限"
            }
            total += size
            require(total <= limits.maxTotalBytes) {
                "${limits.label}总大小超过 ${limits.maxTotalBytes / 1024 / 1024} MB 上限"
            }
            result += SkillFileEntry(
                relativePath = relative,
                size = size,
                isText = isTextPath(relative),
            )
        }
        return result
    }

    fun readEntry(
        root: File,
        relativePath: String,
        offset: Long = 0,
        maxBytes: Int = 64 * 1024,
    ): SkillFileChunk? {
        val normalized = runCatching { normalizePath(relativePath) }.getOrNull() ?: return null
        val file = SkillPaths.resolveSkillFile(root, normalized)?.takeIf { it.isFile } ?: return null
        val size = file.length()
        val safeOffset = offset.coerceAtLeast(0).coerceAtMost(size)
        val readLimit = maxBytes.coerceAtLeast(0)
        val remaining = (size - safeOffset).coerceAtMost(readLimit.toLong()).toInt()
        val bytes = ByteArray(remaining)
        if (remaining > 0) {
            RandomAccessFile(file, "r").use { input ->
                input.seek(safeOffset)
                input.readFully(bytes)
            }
        }
        return SkillFileChunk(
            relativePath = normalized,
            size = size,
            offset = safeOffset,
            bytes = bytes,
            truncated = safeOffset + remaining < size,
        )
    }

    fun readText(root: File, relativePath: String, maxBytes: Int = 2 * 1024 * 1024): String? {
        val normalized = runCatching { normalizePath(relativePath) }.getOrNull() ?: return null
        if (!isTextPath(normalized)) return null
        val chunk = readEntry(root, normalized, offset = 0, maxBytes = maxBytes) ?: return null
        if (chunk.truncated) return null
        return decodeUtf8Strict(chunk.bytes)
    }

    fun copyDirectory(
        sourceRoot: File,
        targetRoot: File,
        limits: SkillPackageLimits = DiskSkillPackageLimits,
    ) {
        val entries = listEntries(sourceRoot, limits)
        val canonicalSource = sourceRoot.canonicalFile
        entries.forEach { entry ->
            val source = File(canonicalSource, entry.relativePath)
            val target = SkillPaths.resolveSkillFile(targetRoot, entry.relativePath)
                ?: error("目标路径越界：${entry.relativePath}")
            target.parentFile?.mkdirs()
            source.inputStream().use { input ->
                target.outputStream().use { output -> input.copyTo(output, COPY_BUFFER_BYTES) }
            }
            if (entry.isText && source.hasShebang()) target.setExecutable(true, false)
        }
    }

    fun packageDigest(root: File): String = packageDigestFromEntries(
        listEntries(root, DiskSkillPackageLimits).map { entry ->
            entry.relativePath to SkillPaths.resolveSkillFile(root, entry.relativePath)
                ?.let(::sha256File)
                .orEmpty()
        },
    )

    fun packageDigest(files: Map<String, ByteArray>): String = packageDigestFromEntries(
        files.entries.sortedBy { it.key }.map { it.key to sha256Hex(it.value) },
    )

    private fun packageDigestFromEntries(fileHashes: List<Pair<String, String>>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        fileHashes.sortedBy { it.first }.forEach { (path, fileHash) ->
            digest.update(path.toByteArray(Charsets.UTF_8))
            digest.update(0)
            digest.update(fileHash.toByteArray(Charsets.UTF_8))
            digest.update('\n'.code.toByte())
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun directoryFingerprint(root: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        filesIn(root).forEach { file ->
            val relative = file.relativeTo(root.canonicalFile).invariantSeparatorsPath
            digest.update(relative.toByteArray(Charsets.UTF_8))
            digest.update(0)
            digest.update(file.length().toString().toByteArray(Charsets.UTF_8))
            digest.update(0)
            digest.update(file.lastModified().toString().toByteArray(Charsets.UTF_8))
            digest.update('\n'.code.toByte())
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun isTextPath(path: String): Boolean {
        val ext = path.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in setOf(
            "md", "markdown", "txt", "json", "yaml", "yml", "toml", "xml", "html", "htm", "css",
            "js", "mjs", "cjs", "ts", "tsx", "jsx", "py", "sh", "bash", "ps1", "bat",
            "kt", "kts", "java", "c", "h", "cpp", "hpp", "cs", "go", "rs", "rb", "php",
            "csv", "tsv", "sql", "ini", "cfg", "conf", "gitignore", "gitattributes", "editorconfig",
            "properties", "env", "lock",
        )
    }

    fun decodeUtf8Strict(bytes: ByteArray): String? {
        return runCatching {
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        }.getOrNull()
    }

    private fun filesIn(root: File): List<File> {
        if (!root.isDirectory) return emptyList()
        val canonicalRoot = root.canonicalFile
        return canonicalRoot.walkTopDown()
            .filter { it.isFile }
            .filter { candidate ->
                val canonical = candidate.canonicalFile
                canonical.path == canonicalRoot.path || canonical.path.startsWith(canonicalRoot.path + File.separator)
            }
            .sortedBy { it.relativeTo(canonicalRoot).invariantSeparatorsPath }
            .toList()
    }
}

internal fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }

internal fun sha256File(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(COPY_BUFFER_BYTES)
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

internal class SkillBlobStore(
    private val root: File,
) {
    fun put(bytes: ByteArray): String {
        val hash = sha256Hex(bytes)
        val target = resolve(hash) ?: error("Blob 路径不合法")
        if (target.isFile && target.length() == bytes.size.toLong()) return hash
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, ".$hash-${System.nanoTime()}.tmp")
        try {
            temp.writeBytes(bytes)
            if (!temp.renameTo(target)) {
                target.delete()
                check(temp.renameTo(target)) { "无法写入内容寻址 Blob" }
            }
        } finally {
            if (temp.exists()) temp.delete()
        }
        return hash
    }

    fun put(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(COPY_BUFFER_BYTES)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        val target = resolve(hash) ?: error("Blob 路径不合法")
        if (target.isFile && target.length() == file.length()) return hash
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, ".$hash-${System.nanoTime()}.tmp")
        try {
            file.inputStream().use { input ->
                temp.outputStream().use { output -> input.copyTo(output, COPY_BUFFER_BYTES) }
            }
            if (!temp.renameTo(target)) {
                target.delete()
                check(temp.renameTo(target)) { "无法写入内容寻址 Blob" }
            }
        } finally {
            if (temp.exists()) temp.delete()
        }
        return hash
    }

    fun read(hash: String): ByteArray? {
        val file = resolve(hash) ?: return null
        if (!file.isFile) return null
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        return bytes.takeIf { sha256Hex(it) == hash }
    }

    fun exists(hash: String): Boolean = resolve(hash)?.isFile == true

    fun resolve(hash: String): File? {
        if (hash.length != 64) return null
        if (hash.any { it !in "0123456789abcdef" }) return null
        root.mkdirs()
        val file = root.resolve(hash).canonicalFile
        val canonicalRoot = root.canonicalFile
        return file.takeIf {
            it.parentFile == canonicalRoot &&
                it.path.startsWith(canonicalRoot.path + File.separator)
        }
    }
}

internal class SkillHistoryStore(
    private val root: File,
    private val blobs: SkillBlobStore = SkillBlobStore(root.resolve("blobs")),
) {
    fun record(
        skill: SkillMetadata,
        files: Map<String, ByteArray>,
        reason: String,
    ): SkillRevisionRecord? {
        if (files.isEmpty()) return null
        val refs = runCatching {
            files.toSortedMap().map { (path, bytes) ->
                val safePath = SkillPackageFiles.normalizePath(path)
                SkillPackageFileRef(
                    path = safePath,
                    blob = blobs.put(bytes),
                    size = bytes.size.toLong(),
                )
            }
        }.getOrNull() ?: return null
        val skillMd = files["SKILL.md"]?.toString(Charsets.UTF_8).orEmpty()
        return writeRecord(skill, refs, SkillPackageFiles.packageDigest(files), skillMd, reason)
    }

    fun recordDirectory(
        skill: SkillMetadata,
        skillDir: File,
        reason: String,
    ): SkillRevisionRecord? {
        if (!skillDir.isDirectory) return null
        val entries = runCatching { SkillPackageFiles.listEntries(skillDir) }.getOrNull() ?: return null
        if (entries.isEmpty()) return null
        val refs = runCatching {
            entries.map { entry ->
                val file = SkillPaths.resolveSkillFile(skillDir, entry.relativePath)
                    ?: error("历史快照路径越界：${entry.relativePath}")
                SkillPackageFileRef(
                    path = entry.relativePath,
                    blob = blobs.put(file),
                    size = entry.size,
                )
            }
        }.getOrNull() ?: return null
        val digestEntries = refs.map { it.path to it.blob }
        val digest = packageDigestFromBlobRefs(digestEntries)
        val skillMd = SkillPackageFiles.readText(skillDir, "SKILL.md", maxBytes = 4 * 1024 * 1024).orEmpty()
        return writeRecord(skill, refs, digest, skillMd, reason)
    }

    private fun writeRecord(
        skill: SkillMetadata,
        refs: List<SkillPackageFileRef>,
        packageDigest: String,
        skillMd: String,
        reason: String,
    ): SkillRevisionRecord? {
        val skillRoot = historyDir(skill.name)
        if (!skillRoot.mkdirs() && !skillRoot.isDirectory) return null
        val shortHash = packageDigest.take(8).ifEmpty {
            refs.firstOrNull { it.path == "SKILL.md" }?.blob?.take(8).orEmpty()
        }
        val timestamp = System.currentTimeMillis()
        var revision = "$timestamp-$shortHash"
        var suffix = 2
        while (skillRoot.resolve(revision).exists()) {
            revision = "$timestamp-$shortHash-$suffix"
            suffix++
        }
        val record = SkillRevisionRecord(
            revision = revision,
            skill_name = skill.name,
            directory_name = skill.skillDir.name,
            created_at = timestamp,
            reason = reason,
            version = SkillDocumentValidator.inspect(skillMd).version ?: skill.version,
            revision_hash = shortHash,
            package_digest = packageDigest,
            package_files = refs,
        )
        val revisionDir = skillRoot.resolve(revision)
        val written = runCatching {
            revisionDir.mkdirs()
            val metadata = revisionDir.resolve("metadata.json")
            val temp = revisionDir.resolve(".metadata.json.tmp")
            temp.writeText(JsonInstant.encodeToString(record))
            if (!temp.renameTo(metadata)) {
                metadata.delete()
                check(temp.renameTo(metadata)) { "无法写入 revision metadata" }
            }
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
        if (!isSafeRevision(revision)) return null
        val revisionDir = historyDir(skillName).resolve(revision)
        val legacyPackage = revisionDir.resolve("package")
        if (legacyPackage.isDirectory) {
            return runCatching { SkillPackageFiles.collect(legacyPackage) }.getOrNull()
        }
        val metadataFile = revisionDir.resolve("metadata.json")
        if (!metadataFile.isFile) return null
        val record = runCatching {
            JsonInstant.decodeFromString<SkillRevisionRecord>(metadataFile.readText())
        }.getOrNull() ?: return null
        if (record.package_files.isEmpty()) return null
        val result = linkedMapOf<String, ByteArray>()
        record.package_files.forEach { ref ->
            val safePath = runCatching { SkillPackageFiles.normalizePath(ref.path) }.getOrNull() ?: return null
            val bytes = blobs.read(ref.blob) ?: return null
            if (ref.size > 0 && bytes.size.toLong() != ref.size) return null
            result[safePath] = bytes
        }
        return result.takeIf { "SKILL.md" in it }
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
        revisions.drop(SKILL_HISTORY_LIMIT).forEach { revisionDir ->
            // 兼容旧测试/旧结构：保留根目录 blobs，只删除 revision 目录
            if (revisionDir.name != "blobs") revisionDir.deleteRecursively()
        }
    }

    private fun historyDir(skillName: String): File =
        root.resolve(sha256Hex(skillName.toByteArray()).take(16))

    private fun isSafeRevision(revision: String): Boolean =
        revision.isNotBlank() &&
            !revision.contains('/') &&
            !revision.contains('\\') &&
            revision !in setOf(".", "..")
}

internal class SkillArchiveStore(
    private val root: File,
    private val blobs: SkillBlobStore = SkillBlobStore(root.resolve("blobs")),
) {
    fun archive(
        skill: SkillMetadata,
        files: Map<String, ByteArray>,
        reason: String,
        boundAssistantIds: List<String>,
    ): SkillArchiveRecord? {
        if (skill.builtin || files.isEmpty()) return null
        val refs = runCatching {
            files.toSortedMap().map { (relativePath, bytes) ->
                val safePath = SkillPackageFiles.normalizePath(relativePath)
                SkillPackageFileRef(
                    path = safePath,
                    blob = blobs.put(bytes),
                    size = bytes.size.toLong(),
                )
            }
        }.getOrNull() ?: return null
        return writeArchive(
            skill = skill,
            refs = refs,
            packageDigest = SkillPackageFiles.packageDigest(files),
            reason = reason,
            boundAssistantIds = boundAssistantIds,
        )
    }

    fun archiveDirectory(
        skill: SkillMetadata,
        skillDir: File,
        reason: String,
        boundAssistantIds: List<String>,
    ): SkillArchiveRecord? {
        if (skill.builtin || !skillDir.isDirectory) return null
        val entries = runCatching { SkillPackageFiles.listEntries(skillDir) }.getOrNull() ?: return null
        if (entries.isEmpty()) return null
        val refs = runCatching {
            entries.map { entry ->
                val file = SkillPaths.resolveSkillFile(skillDir, entry.relativePath)
                    ?: error("归档路径越界：${entry.relativePath}")
                SkillPackageFileRef(
                    path = entry.relativePath,
                    blob = blobs.put(file),
                    size = entry.size,
                )
            }
        }.getOrNull() ?: return null
        return writeArchive(
            skill = skill,
            refs = refs,
            packageDigest = packageDigestFromBlobRefs(refs.map { it.path to it.blob }),
            reason = reason,
            boundAssistantIds = boundAssistantIds,
        )
    }

    private fun writeArchive(
        skill: SkillMetadata,
        refs: List<SkillPackageFileRef>,
        packageDigest: String,
        reason: String,
        boundAssistantIds: List<String>,
    ): SkillArchiveRecord? {
        val id = "skill-${System.currentTimeMillis()}-${Uuid.random().toString().take(8)}"
        val archiveDir = root.resolve(id)
        if (!archiveDir.mkdirs() && !archiveDir.isDirectory) return null
        val record = SkillArchiveRecord(
            id = id,
            skill_name = skill.name,
            description = skill.description,
            version = skill.version,
            archived_at = System.currentTimeMillis(),
            reason = reason,
            bound_assistant_ids = boundAssistantIds.distinct(),
            package_digest = packageDigest,
            package_files = refs,
        )
        val written = runCatching {
            val metadata = archiveDir.resolve("metadata.json")
            val temp = archiveDir.resolve(".metadata.json.tmp")
            temp.writeText(JsonInstant.encodeToString(record))
            if (!temp.renameTo(metadata)) {
                metadata.delete()
                check(temp.renameTo(metadata)) { "无法写入归档 metadata" }
            }
        }.isSuccess
        if (!written) {
            archiveDir.deleteRecursively()
            return null
        }
        return record
    }

    fun list(): List<SkillArchiveRecord> =
        root.listFiles()
            ?.filter { it.isDirectory && it.name != "blobs" }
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
        val archiveDir = root.resolve(archiveId)
        val legacyPackage = archiveDir.resolve("package")
        if (legacyPackage.isDirectory) {
            return runCatching { SkillPackageFiles.collect(legacyPackage) }.getOrNull()
        }
        val metadataFile = archiveDir.resolve("metadata.json")
        if (!metadataFile.isFile) return null
        val record = runCatching {
            JsonInstant.decodeFromString<SkillArchiveRecord>(metadataFile.readText())
        }.getOrNull() ?: return null
        if (record.package_files.isEmpty()) return null
        val result = linkedMapOf<String, ByteArray>()
        record.package_files.forEach { ref ->
            val safePath = runCatching { SkillPackageFiles.normalizePath(ref.path) }.getOrNull() ?: return null
            val bytes = blobs.read(ref.blob) ?: return null
            if (ref.size > 0 && bytes.size.toLong() != ref.size) return null
            result[safePath] = bytes
        }
        return result.takeIf { "SKILL.md" in it }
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

private fun packageDigestFromBlobRefs(refs: List<Pair<String, String>>): String {
    val digest = MessageDigest.getInstance("SHA-256")
    refs.sortedBy { it.first }.forEach { (path, blob) ->
        digest.update(path.toByteArray(Charsets.UTF_8))
        digest.update(0)
        digest.update(blob.toByteArray(Charsets.UTF_8))
        digest.update('\n'.code.toByte())
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

private fun File.hasShebang(): Boolean = runCatching {
    inputStream().use { input -> input.read() == '#'.code && input.read() == '!'.code }
}.getOrDefault(false)
