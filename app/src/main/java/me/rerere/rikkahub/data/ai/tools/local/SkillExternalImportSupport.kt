package me.rerere.rikkahub.data.ai.tools.local

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.rikkahub.data.files.FileFolders
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.data.skills.DiskSkillPackageLimits
import me.rerere.rikkahub.data.skills.SKILL_DISK_PACKAGE_MAX_TOTAL_BYTES
import me.rerere.rikkahub.data.skills.SkillPackageFiles
import me.rerere.rikkahub.data.skills.SkillZipImporter
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

internal data class ExternalSkillPackage(
    val files: Map<String, ByteArray>,
    val sourceLabel: String,
)

internal data class GitHubSkillUrl(
    val owner: String,
    val repo: String,
    val branch: String?,
    val path: String?,
)

internal fun parseGitHubSkillUrl(raw: String): GitHubSkillUrl? {
    val trimmed = raw.trim().trimEnd('/')
    val match = Regex(
        """^https://github\.com/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+?)(?:\.git)?(?:/tree/([^/?#]+)(?:/([^?#]*))?)?(?:[?#].*)?$"""
    ).matchEntire(trimmed) ?: return null
    val owner = match.groupValues[1]
    val repo = match.groupValues[2]
    if (owner.isBlank() || repo.isBlank()) return null
    val branch = match.groupValues[3].takeIf { it.isNotBlank() }
    val path = match.groupValues[4].trim('/').takeIf { it.isNotBlank() }
    return GitHubSkillUrl(owner, repo, branch, path)
}

/**
 * 从缓存目录中的 ZIP 输入流解析出单个可导入 Skill。
 *
 * 根目录存在 SKILL.md 时优先视为单技能包；多技能包必须通过 entryPath 指定，
 * 避免模型无提示地把整个多技能仓库重复导入。所有路径与大小限制复用现有 importer。
 */
internal fun extractSkillPackageFromZip(
    input: InputStream,
    cacheRoot: File,
    sourceLabel: String,
    entryPath: String?,
): ExternalSkillPackage {
    if (!cacheRoot.exists() && !cacheRoot.mkdirs()) {
        error("无法创建 Skill 导入缓存目录")
    }
    val token = "${System.nanoTime()}-${System.identityHashCode(input)}"
    val staging = File(cacheRoot, ".skill-import-$token")
    val packageRoot = File(cacheRoot, ".skill-package-$token")
    try {
        val sources = SkillZipImporter.extract(input, staging, DiskSkillPackageLimits)
        if (sources.isEmpty()) {
            throw IllegalArgumentException("压缩包中未找到 SKILL.md")
        }
        val normalizedEntry = entryPath?.trim()?.trim('/')?.takeIf { it.isNotEmpty() }
        val selected = if (normalizedEntry == null) {
            if (sources.size == 1) {
                sources.single()
            } else {
                throw SkillPackageSelectionException(sources.map { it.skillMdPath })
            }
        } else {
            val candidates = sources.filter { source ->
                source.basePath == normalizedEntry ||
                    source.skillMdPath == normalizedEntry ||
                    source.skillMdPath == "$normalizedEntry/SKILL.md" ||
                    source.basePath.endsWith("/$normalizedEntry") ||
                    source.skillMdPath.endsWith("/$normalizedEntry/SKILL.md")
            }.distinctBy { it.skillMdPath }
            when (candidates.size) {
                1 -> candidates.single()
                0 -> throw SkillPackageSelectionException(sources.map { it.skillMdPath })
                else -> throw SkillPackageSelectionException(candidates.map { it.skillMdPath })
            }
        }
        if (!packageRoot.mkdirs()) error("无法创建 Skill 包缓存目录")
        SkillZipImporter.copySkillFiles(
            extractedRoot = staging,
            basePath = selected.basePath,
            allBases = sources.map { it.basePath },
            targetRoot = packageRoot,
            limits = DiskSkillPackageLimits,
        )
        val files = SkillPackageFiles.collect(packageRoot, DiskSkillPackageLimits)
        return ExternalSkillPackage(files = files, sourceLabel = sourceLabel)
    } finally {
        runCatching { staging.deleteRecursively() }
        runCatching { packageRoot.deleteRecursively() }
    }
}

internal class SkillPackageSelectionException(
    val candidates: List<String>,
) : IllegalArgumentException(
    if (candidates.isEmpty()) {
        "技能包中未找到 SKILL.md"
    } else {
        "技能包包含多个候选 Skill，请通过 entry_path 指定：${candidates.joinToString()}"
    }
)

/**
 * 解析本地（上传目录/工作区/file/content URI）与 GitHub 公共仓库技能包。
 * 这里不接触 Skill 状态或角色绑定，所有写入仍由 SkillManagementTools 的统一流程完成。
 */
internal class SkillPackageSourceLoader(
    private val context: Context,
    private val workspaceRepository: WorkspaceRepository?,
    private val preferredWorkspaceId: String?,
) {
    suspend fun loadLocal(path: String, entryPath: String?): ExternalSkillPackage {
        val trimmed = path.trim()
        if (trimmed.isEmpty()) {
            throw IllegalArgumentException("path 不能为空")
        }
        val resolved = resolveLocalFile(trimmed) ?: throw IllegalArgumentException(
            "未找到本地 Skill 文件：$trimmed（支持工作区相对路径、/workspace 路径、上传文件名、file:// 或 content://）"
        )
        try {
            return loadLocalFile(resolved.file, resolved.sourceLabel, entryPath)
        } finally {
            if (resolved.deleteAfter) {
                runCatching { resolved.file.delete() }
            }
        }
    }

    suspend fun loadGitHub(
        url: String,
        branchOverride: String?,
        entryPathOverride: String?,
    ): ExternalSkillPackage {
        val parsed = parseGitHubSkillUrl(url)
            ?: throw IllegalArgumentException("无效的 GitHub 仓库链接；请使用 https://github.com/owner/repo 或 tree 链接")
        val branch = branchOverride?.trim()?.takeIf { it.isNotEmpty() } ?: parsed.branch
        val entryPath = entryPathOverride?.trim()?.takeIf { it.isNotEmpty() } ?: parsed.path
        val archiveFile = if (branch != null) {
            downloadGitHubArchive(parsed.owner, parsed.repo, branch)
        } else {
            val defaultBranch = runCatching { fetchDefaultBranch(parsed.owner, parsed.repo) }.getOrNull()
            when {
                !defaultBranch.isNullOrBlank() -> downloadGitHubArchive(parsed.owner, parsed.repo, defaultBranch)
                else -> {
                    val first = runCatching { downloadGitHubArchive(parsed.owner, parsed.repo, "main") }
                    first.getOrElse {
                        downloadGitHubArchive(parsed.owner, parsed.repo, "master")
                    }
                }
            }
        }
        return try {
            archiveFile.inputStream().use { input ->
                extractSkillPackageFromZip(
                    input = input,
                    cacheRoot = context.cacheDir,
                    sourceLabel = url.trim(),
                    entryPath = entryPath,
                )
            }
        } finally {
            runCatching { archiveFile.delete() }
        }
    }

    private data class ResolvedLocalFile(
        val file: File,
        val sourceLabel: String,
        val deleteAfter: Boolean,
    )

    private suspend fun resolveLocalFile(path: String): ResolvedLocalFile? {
        if (path.startsWith("content://", ignoreCase = true)) {
            val uri = Uri.parse(path)
            val input = context.contentResolver.openInputStream(uri) ?: return null
            val temp = File.createTempFile("skill-upload-", ".bin", context.cacheDir)
            try {
                input.use { source ->
                    temp.outputStream().use { target ->
                        copyBounded(
                            source = source,
                            target = target,
                            maxBytes = SKILL_DISK_PACKAGE_MAX_TOTAL_BYTES + 16L * 1024 * 1024,
                            label = "Skill 本地文件",
                        )
                    }
                }
            } catch (error: Throwable) {
                temp.delete()
                throw error
            }
            return ResolvedLocalFile(
                file = temp,
                sourceLabel = uri.lastPathSegment?.takeIf { it.isNotBlank() } ?: path.take(300),
                deleteAfter = true,
            )
        }
        if (path.startsWith("file://", ignoreCase = true)) {
            val file = Uri.parse(path).path?.let(::File)?.takeIf { it.isFile }
            return file?.let { ResolvedLocalFile(it, it.name, deleteAfter = false) }
        }
        val direct = runCatching { File(path) }.getOrNull()
        if (direct != null && direct.isAbsolute && direct.isFile) {
            return ResolvedLocalFile(direct, direct.name, deleteAfter = false)
        }
        val uploadDir = File(context.filesDir, FileFolders.UPLOAD)
        val uploadName = path.substringAfterLast('/').substringAfterLast('\\')
        if (uploadName.isNotBlank()) {
            val upload = File(uploadDir, uploadName)
            if (upload.isFile && upload.canonicalFile.parentFile == uploadDir.canonicalFile) {
                return ResolvedLocalFile(upload, uploadName, deleteAfter = false)
            }
        }
        if (path.startsWith("upload/", ignoreCase = true)) {
            val relative = path.removePrefix("upload/").trimStart('/')
            val file = File(uploadDir, relative).takeIf { it.isFile }
            if (file != null) {
                return ResolvedLocalFile(file, relative, deleteAfter = false)
            }
        }
        val repository = workspaceRepository ?: return null
        val absolute = when {
            path.startsWith("/workspace/") -> path
            path.startsWith("/") -> path
            else -> "/workspace/${path.trimStart('/')}"
        }
        val workspaceIds = buildList {
            preferredWorkspaceId?.takeIf { it.isNotBlank() }?.let(::add)
            runCatching { repository.listFlow().first().map { it.id } }.getOrDefault(emptyList())
                .forEach { id -> if (id !in this) add(id) }
        }
        for (workspaceId in workspaceIds) {
            val file = runCatching { repository.resolveAbsoluteFile(workspaceId, absolute) }
                .getOrNull()
                ?.takeIf { it.isFile }
            if (file != null) {
                return ResolvedLocalFile(file, absolute, deleteAfter = false)
            }
        }
        return null
    }

    private fun loadLocalFile(
        file: File,
        sourceLabel: String,
        entryPath: String?,
    ): ExternalSkillPackage {
        val magic = ByteArray(4)
        val read = file.inputStream().use { input -> input.read(magic) }
        val looksZip = file.name.endsWith(".zip", ignoreCase = true) ||
            (read >= 4 &&
                magic[0] == 0x50.toByte() &&
                magic[1] == 0x4B.toByte() &&
                (magic[2] == 0x03.toByte() || magic[2] == 0x05.toByte() || magic[2] == 0x07.toByte()) &&
                (magic[3] == 0x04.toByte() || magic[3] == 0x06.toByte() || magic[3] == 0x08.toByte()))
        if (looksZip) {
            return file.inputStream().use { input ->
                extractSkillPackageFromZip(
                    input = input,
                    cacheRoot = context.cacheDir,
                    sourceLabel = sourceLabel,
                    entryPath = entryPath,
                )
            }
        }
        if (entryPath?.isNotBlank() == true) {
            throw IllegalArgumentException("entry_path 仅适用于 ZIP 技能包")
        }
        val bytes = file.inputStream().use { input ->
            readBounded(input, 4 * 1024 * 1024, "SKILL.md")
        }
        val content = SkillPackageFiles.decodeUtf8Strict(bytes)
            ?: throw IllegalArgumentException("SKILL.md 不是有效 UTF-8 文本")
        return ExternalSkillPackage(
            files = mapOf("SKILL.md" to content.toByteArray(Charsets.UTF_8)),
            sourceLabel = sourceLabel,
        )
    }

    private fun fetchDefaultBranch(owner: String, repo: String): String? {
        val connection = URL("https://api.github.com/repos/$owner/$repo").openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        connection.setRequestProperty("User-Agent", "LuzzyRi")
        connection.instanceFollowRedirects = true
        try {
            val code = connection.responseCode
            if (code != 200) {
                if (code == 403 || code == 429 || code == 404) return null
                throw IllegalArgumentException("读取 GitHub 仓库信息失败：HTTP $code")
            }
            val body = connection.inputStream.use { input ->
                readBounded(input, 1024 * 1024, "GitHub 仓库信息").toString(Charsets.UTF_8)
            }
            return runCatching {
                Json.parseToJsonElement(body).jsonObject["default_branch"]?.jsonPrimitive?.contentOrNull
            }.getOrNull()?.takeIf { it.isNotBlank() }
        } finally {
            connection.disconnect()
        }
    }

    private fun downloadGitHubArchive(owner: String, repo: String, ref: String): File {
        val encodedRef = URLEncoder.encode(ref, Charsets.UTF_8.name()).replace("+", "%20")
        val url = "https://codeload.github.com/$owner/$repo/zip/$encodedRef"
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 60_000
        connection.setRequestProperty("User-Agent", "LuzzyRi")
        connection.instanceFollowRedirects = true
        val temp = File.createTempFile("github-skill-", ".zip", context.cacheDir)
        try {
            val code = connection.responseCode
            if (code != 200) {
                temp.delete()
                throw IllegalArgumentException(
                    if (code == 404) {
                        "GitHub 仓库、分支或提交不存在，或仓库不是公开仓库：$owner/$repo@$ref"
                    } else {
                        "下载 GitHub Skill 仓库失败：HTTP $code"
                    }
                )
            }
            connection.inputStream.use { source ->
                temp.outputStream().use { target ->
                    copyBounded(
                        source = source,
                        target = target,
                        maxBytes = SKILL_DISK_PACKAGE_MAX_TOTAL_BYTES + 16L * 1024 * 1024,
                        label = "GitHub Skill 仓库压缩包",
                    )
                }
            }
            return temp
        } catch (error: Throwable) {
            runCatching { temp.delete() }
            throw error
        } finally {
            connection.disconnect()
        }
    }

    private fun copyBounded(
        source: InputStream,
        target: java.io.OutputStream,
        maxBytes: Long,
        label: String,
    ): Long {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val read = source.read(buffer)
            if (read <= 0) break
            total += read
            require(total <= maxBytes) {
                "$label 超过 ${maxBytes / 1024 / 1024} MB 上限"
            }
            target.write(buffer, 0, read)
        }
        return total
    }

    private fun readBounded(input: InputStream, maxBytes: Int, label: String): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            total += read
            require(total <= maxBytes) {
                "$label 超过 ${maxBytes / 1024 / 1024} MB 上限"
            }
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }
}
