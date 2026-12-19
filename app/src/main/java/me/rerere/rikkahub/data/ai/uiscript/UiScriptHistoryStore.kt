package me.rerere.rikkahub.data.ai.uiscript

import me.rerere.rikkahub.data.model.UiScript
import me.rerere.rikkahub.utils.JsonInstant
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.uuid.Uuid

data class UiScriptHistoryEntry(
    val revision: Long,
    val updatedAt: Long,
    val bytes: Long,
)

/**
 * UI 脚本修订快照。目录放在脚本自己的私有目录下，删除脚本时随资源一起清理。
 */
class UiScriptHistoryStore(
    private val filesRoot: File,
    private val scriptId: Uuid,
    private val maxSnapshots: Int = MAX_SNAPSHOTS,
) {
    private val dir: File =
        File(File(File(filesRoot, UiScriptFolders.UI_SCRIPTS), scriptId.toString()), "history")

    fun snapshot(script: UiScript) {
        require(script.id == scriptId) { "快照脚本 ID 不匹配" }
        val revision = script.revision.coerceAtLeast(1L)
        dir.mkdirs()
        val target = File(dir, "$revision.json")
        atomicWrite(target, JsonInstant.encodeToString(UiScript.serializer(), script))
        // 资源文件也随修订快照保存，否则回滚只能恢复元数据、旧图片/音频已经丢失。
        val filesRoot = File(dir, "$revision-files")
        script.assets.forEach { asset ->
            val relative = asset.relativePath.takeIf { it.isNotBlank() } ?: return@forEach
            val source = File(this.filesRoot, relative)
            if (!source.isFile) return@forEach
            val copy = File(filesRoot, relative)
            copy.parentFile?.mkdirs()
            runCatching { source.copyTo(copy, overwrite = true) }
        }
        prune()
    }

    /** 回滚后把快照里保存的资源文件复制回脚本目录，返回恢复的文件数。 */
    fun restoreFiles(script: UiScript, revision: Long): Int {
        val root = File(dir, "$revision-files")
        if (!root.isDirectory) return 0
        var restored = 0
        script.assets.forEach { asset ->
            val relative = asset.relativePath.takeIf { it.isNotBlank() } ?: return@forEach
            val source = File(root, relative)
            if (!source.isFile) return@forEach
            val target = File(filesRoot, relative)
            target.parentFile?.mkdirs()
            if (runCatching { source.copyTo(target, overwrite = true) }.isSuccess) restored++
        }
        return restored
    }

    fun list(): List<UiScriptHistoryEntry> {
        val files = dir.listFiles()?.filter { it.isFile && it.extension == "json" }.orEmpty()
        return files.mapNotNull { file ->
            file.nameWithoutExtension.toLongOrNull()?.let { revision ->
                UiScriptHistoryEntry(
                    revision = revision,
                    updatedAt = file.lastModified(),
                    bytes = file.length(),
                )
            }
        }.sortedByDescending { it.revision }
    }

    fun read(revision: Long): UiScript? {
        if (revision < 1) return null
        val file = File(dir, "$revision.json")
        if (!file.isFile) return null
        return runCatching {
            JsonInstant.decodeFromString(UiScript.serializer(), file.readText())
                .takeIf { it.id == scriptId }
        }.getOrNull()
    }

    fun delete() {
        dir.deleteRecursively()
    }

    private fun prune() {
        val keep = maxSnapshots.coerceIn(1, MAX_SNAPSHOTS)
        list().drop(keep).forEach { entry ->
            runCatching { File(dir, "${entry.revision}.json").delete() }
            runCatching { File(dir, "${entry.revision}-files").deleteRecursively() }
        }
    }

    private fun atomicWrite(target: File, content: String) {
        val temp = File(dir, "${target.name}.tmp")
        temp.writeText(content)
        val moved = runCatching {
            Files.move(
                temp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        }.isSuccess
        if (!moved) {
            target.writeText(content)
            temp.delete()
        }
    }

    companion object {
        const val MAX_SNAPSHOTS = 50
    }
}
