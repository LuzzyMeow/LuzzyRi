package me.rerere.rikkahub.data.localmodels

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** registry.json 的落盘结构；带 version 便于以后迁移。 */
@Serializable
internal data class InstalledLocalModelRegistryFile(
    val version: Int = 1,
    val entries: List<LocalModelEntry> = emptyList(),
)

/**
 * 已安装条目注册表。
 *
 * 为什么需要它：`LocalModelCatalog.models` 只是固定的静态目录，而「发现」页下载的模型是由
 * `LocalModelHubDetail.buildRemoteEntry()` 动态构造的 `LocalModelEntry`（id 形如 `remote-xxx-<sha12>`），
 * 不会写进静态目录。没有注册表时，这类条目虽然 `isInstalled()` 为 true，但
 * [DownloadedLocalModelResolver] 枚举不到，本地 Provider 的 `listModels()/resolve()` 就永远看不到它。
 *
 * 落盘位置：`<rootDir>/local_models/registry.json`。写入走 tmp + rename 的原子替换；
 * 文件损坏时把它备份成 `registry.json.bad` 并返回空表，避免一个坏文件让本地 Provider 整体不可用。
 *
 * 不做进程内缓存：注册表文件很小，读路径本来就在 `Dispatchers.IO` 上，
 * 每次读盘换来「外部写入/多实例立刻可见」，比省一次小文件读更重要。
 */
class InstalledLocalModelRegistry(
    private val rootDir: File,
    private val file: File = File(File(rootDir, "local_models"), "registry.json"),
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    /** 同一进程内并发写注册表的互斥；Koin 单例，跨进程并发不在承诺范围内。 */
    private val writeLock = Any()

    fun fileOf(): File = file

    /** 覆盖写入该 id 的条目（同 id 旧值被替换，其余条目保留）。 */
    suspend fun put(entry: LocalModelEntry) = withContext(Dispatchers.IO) {
        putBlocking(entry)
    }

    /** 同步写入，供非 suspend 路径使用。 */
    fun putBlocking(entry: LocalModelEntry) = synchronized(writeLock) {
        val current = readLocked().filterNot { it.id == entry.id }
        writeLocked(current + entry)
        Unit
    }

    suspend fun remove(id: String) = withContext(Dispatchers.IO) {
        removeBlocking(id)
    }

    /** 同步移除，供 [LocalModelDownloadManager.delete] 这类非 suspend 路径调用。 */
    fun removeBlocking(id: String) = synchronized(writeLock) {
        val current = readLocked()
        if (current.any { it.id == id }) writeLocked(current.filterNot { it.id == id })
        Unit
    }

    suspend fun list(): List<LocalModelEntry> = withContext(Dispatchers.IO) { listBlocking() }

    /**
     * 同步读取，供 [DownloadedLocalModelResolver] 在 `Dispatchers.IO` 上直接调用。
     * 任何读取/解析失败都返回空表（损坏文件先备份为 `registry.json.bad`），不抛异常。
     */
    fun listBlocking(): List<LocalModelEntry> = synchronized(writeLock) { readLocked() }

    private fun readLocked(): List<LocalModelEntry> {
        if (!file.isFile) return emptyList()
        val text = runCatching { file.readText() }.getOrElse { return emptyList() }
        if (text.isBlank()) return emptyList()
        val parsed = runCatching {
            json.decodeFromString(InstalledLocalModelRegistryFile.serializer(), text)
        }.getOrNull()
        if (parsed == null) {
            backupCorruptFile()
            return emptyList()
        }
        // 同一 id 只保留最后一条，防止历史写入留下的重复项影响合并去重。
        return parsed.entries.associateBy { it.id }.values.toList()
    }

    private fun backupCorruptFile() {
        runCatching {
            val bad = File(file.parentFile, "${file.name}.bad")
            if (bad.exists()) bad.delete()
            if (!file.renameTo(bad)) {
                file.copyTo(bad, overwrite = true)
                file.delete()
            }
        }
    }

    /** tmp + rename：任何一步失败都不会留下半截 registry.json。 */
    private fun writeLocked(entries: List<LocalModelEntry>) {
        val payload = json.encodeToString(
            InstalledLocalModelRegistryFile.serializer(),
            InstalledLocalModelRegistryFile(entries = entries),
        )
        val parent = file.parentFile
        parent?.mkdirs()
        val tmp = File(parent, "${file.name}.tmp")
        try {
            tmp.writeText(payload)
            if (file.exists() && !file.delete()) {
                // rename 到已存在文件在部分平台会失败，先删；删不掉就直接覆盖写。
                file.writeText(payload)
                return
            }
            if (!tmp.renameTo(file)) {
                file.writeText(payload)
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }
}
