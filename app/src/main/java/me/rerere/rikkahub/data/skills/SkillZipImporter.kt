package me.rerere.rikkahub.data.skills

import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

internal data class ExtractedSkillSource(
    val basePath: String,
    val skillMdPath: String,
)

internal object SkillZipImporter {
    private const val COPY_BUFFER = 64 * 1024

    fun normalizeEntryPath(raw: String): String? {
        if (raw.isBlank()) return null
        if (raw.startsWith('/') || raw.startsWith('\\')) return null
        if (raw.contains('\\')) return null
        if (raw.any { it.isISOControl() }) return null
        if (Regex("^[A-Za-z]:").containsMatchIn(raw)) return null
        val rawParts = raw.split('/')
        if (rawParts.any { it == ".." }) return null
        val parts = rawParts.filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty()) return null
        return parts.joinToString("/")
    }

    /**
     * 流式解压到临时目录，不把整个 ZIP 或所有附件读进内存。
     * 所有条目先做拒绝路径穿越/绝对路径/控制字符校验，再限制磁盘包文件数、单文件与总量。
     */
    fun extract(
        input: InputStream,
        stagingRoot: File,
        limits: SkillPackageLimits = DiskSkillPackageLimits,
    ): List<ExtractedSkillSource> {
        if (stagingRoot.exists()) stagingRoot.deleteRecursively()
        check(stagingRoot.mkdirs()) { "无法创建 ZIP 解压目录" }
        val canonicalRoot = stagingRoot.canonicalFile
        val seen = HashSet<String>()
        var fileCount = 0
        var totalBytes = 0L

        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                try {
                    if (entry.isDirectory) continue
                    val path = normalizeEntryPath(entry.name)
                        ?: error("ZIP 包含不安全的路径：${entry.name}")
                    if (!seen.add(path)) error("ZIP 包含重复路径：$path")
                    fileCount++
                    require(fileCount <= limits.maxFiles) {
                        "ZIP 内文件数超过 ${limits.maxFiles} 上限"
                    }
                    val target = File(canonicalRoot, path).canonicalFile
                    require(target.path.startsWith(canonicalRoot.path + File.separator)) {
                        "ZIP 条目路径越界：$path"
                    }
                    target.parentFile?.mkdirs()
                    var entryBytes = 0L
                    target.outputStream().use { output ->
                        val buffer = ByteArray(COPY_BUFFER)
                        while (true) {
                            val read = zip.read(buffer)
                            if (read <= 0) break
                            entryBytes += read
                            require(entryBytes <= limits.maxFileBytes) {
                                "ZIP 文件 $path 超过单文件 ${limits.maxFileBytes / 1024 / 1024} MB 上限"
                            }
                            totalBytes += read
                            require(totalBytes <= limits.maxTotalBytes) {
                                "ZIP 解压总量超过 ${limits.maxTotalBytes / 1024 / 1024} MB 上限"
                            }
                            output.write(buffer, 0, read)
                        }
                    }
                    if (hasShebangPrefix(target)) target.setExecutable(true, false)
                } finally {
                    zip.closeEntry()
                }
            }
        }
        return discoverSkills(stagingRoot)
    }

    fun discoverSkills(root: File): List<ExtractedSkillSource> {
        if (!root.isDirectory) return emptyList()
        val skillMdPaths = root.walkTopDown()
            .filter { it.isFile && it.name.equals("SKILL.md", ignoreCase = true) }
            .map { it.relativeTo(root).invariantSeparatorsPath }
            .sorted()
            .toList()
        if (skillMdPaths.isEmpty()) return emptyList()

        // 根目录已有 SKILL.md 时，整个 ZIP 就是一个单技能包；其中的 references/examples
        // 可能还包含 SKILL.md，但它们是包内资料，不应被拆成几十个独立技能。
        val rootSkill = skillMdPaths.firstOrNull { path -> !path.contains('/') }
        if (rootSkill != null) {
            return listOf(ExtractedSkillSource(basePath = "", skillMdPath = rootSkill))
        }

        // 没有根 SKILL.md 时才视为多技能包：只取最浅层的入口，避免把嵌套资料误识别为技能。
        val basePaths = skillMdPaths.map { it.substringBeforeLast('/', missingDelimiterValue = "") }
        val minDepth = basePaths.minOf { base -> base.count { it == '/' } }
        return skillMdPaths.indices
            .filter { index -> basePaths[index].count { it == '/' } == minDepth }
            .map { index ->
                ExtractedSkillSource(
                    basePath = basePaths[index],
                    skillMdPath = skillMdPaths[index],
                )
            }
    }

    fun copySkillFiles(
        extractedRoot: File,
        basePath: String,
        allBases: List<String>,
        targetRoot: File,
        limits: SkillPackageLimits = DiskSkillPackageLimits,
    ) {
        val canonicalSource = extractedRoot.canonicalFile
        var count = 0
        var total = 0L
        canonicalSource.walkTopDown()
            .filter { it.isFile }
            .sortedBy { it.relativeTo(canonicalSource).invariantSeparatorsPath }
            .forEach { file ->
                val sourceRelative = file.relativeTo(canonicalSource).invariantSeparatorsPath
                val relative = relativeToBase(sourceRelative, basePath) ?: return@forEach
                if (allBases.any { other ->
                        other != basePath &&
                            isPathInsideBase(sourceRelative, other) &&
                            (basePath.isBlank() || isPathInsideBase(other, basePath))
                    }
                ) {
                    return@forEach
                }
                val normalized = SkillPackageFiles.normalizePath(relative)
                val target = SkillPaths.resolveSkillFile(targetRoot, normalized)
                    ?: error("技能文件路径越界：$normalized")
                count++
                require(count <= limits.maxFiles) {
                    "Skill 包最多包含 ${limits.maxFiles} 个文件"
                }
                val size = file.length()
                require(size <= limits.maxFileBytes) {
                    "文件 $normalized 超过单文件 ${limits.maxFileBytes / 1024 / 1024} MB 上限"
                }
                total += size
                require(total <= limits.maxTotalBytes) {
                    "Skill 包总大小超过 ${limits.maxTotalBytes / 1024 / 1024} MB 上限"
                }
                target.parentFile?.mkdirs()
                file.inputStream().use { input ->
                    target.outputStream().use { output -> input.copyTo(output, COPY_BUFFER) }
                }
                if (file.hasShebang()) target.setExecutable(true, false)
            }
    }

    private fun relativeToBase(path: String, basePath: String): String? {
        if (basePath.isBlank()) return path
        if (path == basePath) return null
        return path.removePrefix("$basePath/").takeIf { it != path }
    }

    private fun isPathInsideBase(path: String, basePath: String): Boolean =
        basePath.isBlank() || path == basePath || path.startsWith("$basePath/")

    private fun hasShebangPrefix(file: File): Boolean = runCatching {
        file.inputStream().use { input -> input.read() == '#'.code && input.read() == '!'.code }
    }.getOrDefault(false)

    private fun File.hasShebang(): Boolean = hasShebangPrefix(this)
}
