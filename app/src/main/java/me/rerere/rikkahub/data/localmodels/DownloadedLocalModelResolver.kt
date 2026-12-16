package me.rerere.rikkahub.data.localmodels

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.rerere.ai.provider.providers.local.InstalledLocalModel
import me.rerere.ai.provider.providers.local.InstalledLocalModelResolver
import me.rerere.ai.provider.providers.local.LocalModelProviderError
import me.rerere.ai.provider.providers.local.LocalModelProviderException

/**
 * 读取现有下载器的文件和 .verified 状态，不触发下载或补验。
 *
 * 条目来源是「静态目录 + 已安装注册表」的合并结果：
 * - 静态目录 [LocalModelCatalog.models] 提供预置模型；
 * - [registry] 提供下载过的任意条目，包括「发现」页动态构造的 `remote-xxx-<sha12>`。
 *   只靠静态目录会让这些下载完成的模型永远不出现在本地 Provider 的模型列表里。
 *
 * 构造时可注入固定 [entries]（测试/特殊场景）；注入后不再合并注册表，保持“给了什么就是什么”的语义。
 */
class DownloadedLocalModelResolver(
    private val downloads: LocalModelDownloadManager,
    private val entries: List<LocalModelEntry>? = null,
    private val registry: InstalledLocalModelRegistry? = null,
) : InstalledLocalModelResolver {
    override suspend fun listInstalled(): List<InstalledLocalModel> = withContext(Dispatchers.IO) {
        resolvedEntries().filter { entry ->
            supported(entry) && entry.verified && downloads.isInstalled(entry)
        }.map(::installed)
    }

    override suspend fun resolve(modelId: String): InstalledLocalModel = withContext(Dispatchers.IO) {
        val entry = resolvedEntries().firstOrNull { it.id == modelId && supported(it) }
            ?: throw LocalModelProviderException(LocalModelProviderError.UNKNOWN_MODEL, "Unknown local chat model: $modelId")
        if (!downloads.fileOf(entry).isFile) {
            throw LocalModelProviderException(LocalModelProviderError.NOT_INSTALLED, "Local model is not installed: $modelId")
        }
        if (!entry.verified || !downloads.isInstalled(entry)) {
            throw LocalModelProviderException(LocalModelProviderError.UNVERIFIED, "Local model has no valid verification marker: $modelId")
        }
        installed(entry)
    }

    /**
     * 合并结果：静态目录在前，注册表条目按 id 去重追加（静态目录同名条目优先，保持既有 id 语义）。
     * 每次调用都读注册表缓存，所以下载完成后新条目无需重建 resolver 就能被看到。
     */
    fun resolvedEntries(): List<LocalModelEntry> {
        val fixed = entries
        if (fixed != null) return fixed
        val registered = registry?.listBlocking().orEmpty()
        if (registered.isEmpty()) return LocalModelCatalog.models
        val seen = LocalModelCatalog.models.mapTo(HashSet()) { it.id }
        return LocalModelCatalog.models + registered.filter { seen.add(it.id) }
    }

    private fun supported(entry: LocalModelEntry) =
        entry.engine == LocalModelEngine.LLAMA_CPP

    private fun installed(entry: LocalModelEntry) = InstalledLocalModel(
        id = entry.id,
        displayName = entry.displayName,
        absolutePath = downloads.fileOf(entry).absolutePath,
        type = entry.kind.toModelType(),
    )
}
