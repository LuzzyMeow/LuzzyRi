package me.rerere.rikkahub.data.skills

import android.content.Context
import android.content.res.AssetManager
import kotlinx.serialization.Serializable
import me.rerere.rikkahub.utils.JsonInstant
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipInputStream

private const val ASSETS_ROOT = "builtin_skills"
private const val VERSION_FILE = ".version"
private const val ZIP_COPY_BUFFER = 64 * 1024

@Serializable
internal data class BuiltinSkillManifestItem(
    val name: String,
    val zip: String,
    val version: String? = null,
    val sha256: String,
    val file_count: Int,
    val total_bytes: Long,
    val default_enabled_for_default_assistant: Boolean = false,
    val prompt_description: String? = null,
    val source_hash: String? = null,
    val excluded_patterns: List<String> = emptyList(),
    val excluded_file_count: Int = 0,
    val excluded_total_bytes: Long = 0L,
)

@Serializable
internal data class BuiltinSkillsManifest(
    val schema_version: Int = 1,
    val skills: List<BuiltinSkillManifestItem> = emptyList(),
)

/**
 * 内置技能以 `assets/builtin_skills/manifest.json` 与 `packages/<name>.zip` 随 APK 发布。
 *
 * ZIP 中保留隐藏文件，解压到 `filesDir/builtin_skills/` 并只读挂载到 `/builtin_skills`。
 * 解压先校验 SHA-256 和空间，再流式落到 staging，完整校验通过后原子替换旧目录。
 */
internal object BuiltinSkills {
    fun readManifest(assets: AssetManager): BuiltinSkillsManifest? {
        val text = runCatching {
            assets.open("$ASSETS_ROOT/manifest.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrNull() ?: return null
        return runCatching {
            JsonInstant.decodeFromString<BuiltinSkillsManifest>(text)
        }.getOrNull()
    }

    fun readManifest(context: Context): BuiltinSkillsManifest? = readManifest(context.assets)

    /**
     * 当 App 安装/更新时间或 manifest 内容变化时，把内置技能完整解压到 [targetDir] 并替换旧内容。
     * 失败时抛异常且保留原有可用目录，不写完成标记，供后续重试。
     */
    fun extractIfNeeded(context: Context, targetDir: File): Boolean {
        val assets = context.assets
        if (!hasAsset(assets, "$ASSETS_ROOT/manifest.json")) {
            // 没有随包内置技能时只维护空版本标记，避免反复扫描 assets。
            targetDir.mkdirs()
            return true
        }
        val manifestBytes = assets.open("$ASSETS_ROOT/manifest.json").use { it.readBytes() }
        val manifest = runCatching {
            JsonInstant.decodeFromString<BuiltinSkillsManifest>(manifestBytes.toString(Charsets.UTF_8))
        }.getOrElse { error("内置 Skill manifest 无法解析：${it.message}") }
        if (manifest.schema_version != 1) {
            error("不支持的内置 Skill manifest schema_version=${manifest.schema_version}")
        }
        val stamp = buildString {
            append(
                context.packageManager
                    .getPackageInfo(context.packageName, 0)
                    .lastUpdateTime
            )
            append(':')
            append(sha256Hex(manifestBytes))
        }
        val versionFile = targetDir.resolve(VERSION_FILE)
        if (
            versionFile.isFile &&
            runCatching { versionFile.readText() }.getOrNull() == stamp &&
            manifest.skills.all { item ->
                val dir = SkillPaths.resolveSkillDir(targetDir, item.name)
                dir != null && dir.resolve("SKILL.md").isFile
            }
        ) {
            return true
        }

        val requiredBytes = manifest.skills.sumOf { it.total_bytes }
        val parent = targetDir.parentFile ?: error("内置 Skill 目标目录没有父目录")
        if (!parent.exists() && !parent.mkdirs()) error("无法创建内置 Skill 父目录")
        if (parent.usableSpace in 1 until requiredBytes + 8L * 1024 * 1024) {
            throw IOException(
                "可用存储空间不足：需要约 ${(requiredBytes / 1024 / 1024) + 8} MB，当前 ${parent.usableSpace / 1024 / 1024} MB"
            )
        }

        val staging = parent.resolve(".${targetDir.name}.staging.${System.nanoTime()}")
        if (!staging.mkdirs()) error("无法创建内置 Skill staging 目录")
        var backup: File? = null
        try {
            manifest.skills.forEach { item ->
                extractSkillPackage(assets, staging, item)
            }
            staging.resolve(VERSION_FILE).writeText(stamp)

            if (targetDir.exists()) {
                backup = parent.resolve(".${targetDir.name}.backup.${System.nanoTime()}")
                check(targetDir.renameTo(backup)) { "无法备份旧内置 Skill 目录" }
            }
            if (!staging.renameTo(targetDir)) {
                backup?.takeIf { it.exists() && !targetDir.exists() }?.renameTo(targetDir)
                error("无法替换内置 Skill 目录")
            }
            backup?.deleteRecursively()
            return true
        } catch (error: Throwable) {
            if (staging.exists()) staging.deleteRecursively()
            if (backup != null && backup.exists() && !targetDir.exists()) {
                backup.renameTo(targetDir)
            }
            throw error
    }
}
    private fun extractSkillPackage(
        assets: AssetManager,
        stagingRoot: File,
        item: BuiltinSkillManifestItem,
    ) {
        val skillDir = SkillPaths.resolveSkillDir(stagingRoot, item.name)
            ?: error("内置 Skill 名称不合法：${item.name}")
        if (!skillDir.mkdirs() && !skillDir.isDirectory) error("无法创建内置 Skill 目录：${item.name}")
        val zipAssetPath = safeAssetPath(item.zip)
        val tempZip = stagingRoot.resolve(".${item.name}.zip.tmp")

        val actualSha256 = assets.open(zipAssetPath).use { input ->
            FileOutputStream(tempZip).use { output ->
                val digest = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(ZIP_COPY_BUFFER)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                    output.write(buffer, 0, read)
                }
                digest.digest().joinToString("") { "%02x".format(it) }
            }
        }
        require(actualSha256.equals(item.sha256, ignoreCase = true)) {
            "内置 Skill 包 SHA-256 不匹配：${item.name}"
        }

        var fileCount = 0
        var totalBytes = 0L
        val seenPaths = HashSet<String>()
        tempZip.inputStream().use { fileInput ->
            ZipInputStream(fileInput).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    try {
                        if (entry.isDirectory) continue
                        val path = SkillZipImporter.normalizeEntryPath(entry.name)
                            ?: error("内置 Skill 包路径不合法：${entry.name}")
                        check(seenPaths.add(path)) { "内置 Skill 包路径重复：$path" }
                        fileCount++
                        require(fileCount <= SKILL_DISK_PACKAGE_MAX_FILES) {
                            "内置 Skill 包文件数超过上限"
                        }
                        val target = SkillPaths.resolveSkillFile(skillDir, path)
                            ?: error("内置 Skill 包路径越界：$path")
                        target.parentFile?.mkdirs()
                        var entryBytes = 0L
                        target.outputStream().use { output ->
                            val buffer = ByteArray(ZIP_COPY_BUFFER)
                            while (true) {
                                val read = zip.read(buffer)
                                if (read <= 0) break
                                entryBytes += read
                                require(entryBytes <= SKILL_DISK_PACKAGE_MAX_FILE_BYTES) {
                                    "内置 Skill 文件 $path 超过单文件上限"
                                }
                                totalBytes += read
                                require(totalBytes <= SKILL_DISK_PACKAGE_MAX_TOTAL_BYTES) {
                                    "内置 Skill 包解压总量超过上限"
                                }
                                output.write(buffer, 0, read)
                            }
                        }
                        if (target.hasShebangPrefix()) target.setExecutable(true, false)
                    } finally {
                        zip.closeEntry()
                    }
                }
            }
        }
        tempZip.delete()
        check(fileCount == item.file_count) {
            "内置 Skill 包文件数不一致：manifest=${item.file_count}, actual=$fileCount (${item.name})"
        }
        check(totalBytes == item.total_bytes) {
            "内置 Skill 包大小不一致：manifest=${item.total_bytes}, actual=$totalBytes (${item.name})"
        }
        check(skillDir.resolve("SKILL.md").isFile) {
            "内置 Skill 包缺少 SKILL.md：${item.name}"
        }
    }

    private fun safeAssetPath(path: String): String {
        val normalized = SkillPackageFiles.normalizePath(path)
        return "$ASSETS_ROOT/$normalized"
    }

    private fun hasAsset(assets: AssetManager, path: String): Boolean = runCatching {
        assets.open(path).use { true }
    }.getOrDefault(false)

    private fun File.hasShebangPrefix(): Boolean = runCatching {
        inputStream().use { input -> input.read() == '#'.code && input.read() == '!'.code }
    }.getOrDefault(false)
}

/**
 * 合并用户技能与内置技能，用户技能在前；与用户技能同名的内置技能会被隐藏。
 */
internal fun mergeWithBuiltinSkills(
    local: List<SkillMetadata>,
    builtin: List<SkillMetadata>,
): List<SkillMetadata> {
    val localNames = local.mapTo(HashSet()) { it.name }
    return local + builtin.filter { it.name !in localNames }
}
