package me.rerere.rikkahub.data.localmodels

import kotlinx.coroutines.runBlocking
import me.rerere.ai.provider.providers.local.LocalModelProviderError
import me.rerere.ai.provider.providers.local.LocalModelProviderException
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DownloadedLocalModelResolverTest {
    @get:Rule
    val temp = TemporaryFolder(File(System.getenv("LUZZY_TASK_TEMP") ?: System.getProperty("java.io.tmpdir")))

    private val entry = LocalModelCatalog.models.first { it.id == "qwen3-0.6b-gguf" }.copy(
        byteSize = 3,
        sha256 = "abc123",
    )

    /** 「发现」页下载的动态条目：id 形如 remote-<safeName>-<sha12>，不在静态目录里。 */
    private fun remoteEntry(id: String = "remote-tiny-q4km-abc123def456") = LocalModelEntry(
        id = id,
        displayName = "Discovered tiny (Q4_K_M)",
        description = "Acme/tiny",
        repository = "Acme/tiny",
        revision = "deadbeefdeadbeefdeadbeefdeadbeefdeadbeef",
        fileName = "tiny-Q4_K_M.gguf",
        sha256 = "abc123",
        byteSize = 3,
        license = "apache-2.0",
        languages = emptyList(),
        tags = listOf("gguf"),
        verified = true,
        modelScopeRepository = "Acme/tiny",
        modelScopeRevision = "master",
        huggingFaceRevision = "deadbeefdeadbeefdeadbeefdeadbeefdeadbeef",
    )

    /** 造出“文件在 + .verified 指纹正确”的已安装状态。 */
    private fun install(manager: LocalModelDownloadManager, target: LocalModelEntry) {
        val file = manager.fileOf(target)
        file.parentFile!!.mkdirs()
        file.writeBytes(ByteArray(3) { 1 })
        File(file.parentFile, "${target.fileName}.verified").writeText(target.sha256)
    }

    @Test
    fun exposesOnlyFileWithMatchingSizeAndVerifiedMarker() = runBlocking {
        val manager = LocalModelDownloadManager(temp.root, OkHttpClient())
        val resolver = DownloadedLocalModelResolver(manager, listOf(entry))
        assertTrue(resolver.listInstalled().isEmpty())
        val file = manager.fileOf(entry)
        file.parentFile!!.mkdirs()
        file.writeBytes(byteArrayOf(1, 2, 3))
        assertTrue(resolver.listInstalled().isEmpty())
        File(file.parentFile, "${entry.fileName}.verified").writeText(entry.sha256)
        val selected = resolver.listInstalled().single()
        assertEquals(entry.id, selected.id)
        assertEquals(file.absolutePath, selected.absolutePath)
        assertEquals(selected, resolver.resolve(entry.id))
        file.appendBytes(byteArrayOf(4))
        assertTrue(resolver.listInstalled().isEmpty())
    }

    @Test
    fun missingUnverifiedAndUnknownModelsHaveDistinctErrors() = runBlocking {
        val manager = LocalModelDownloadManager(temp.root, OkHttpClient())
        val resolver = DownloadedLocalModelResolver(manager, listOf(entry))
        suspend fun check(id: String, code: LocalModelProviderError) {
            try {
                resolver.resolve(id)
                fail("Expected $code")
            } catch (error: LocalModelProviderException) {
                assertEquals(code, error.code)
            }
        }
        check("unknown", LocalModelProviderError.UNKNOWN_MODEL)
        check(entry.id, LocalModelProviderError.NOT_INSTALLED)
        val file = manager.fileOf(entry)
        file.parentFile!!.mkdirs()
        file.writeBytes(byteArrayOf(1, 2, 3))
        check(entry.id, LocalModelProviderError.UNVERIFIED)
        File(file.parentFile, "${entry.fileName}.verified").writeText("wrong")
        check(entry.id, LocalModelProviderError.UNVERIFIED)
    }

    @Test
    fun registryRemoteEntryIsListedAndResolved() = runBlocking {
        val manager = LocalModelDownloadManager(temp.root, OkHttpClient())
        val registry = InstalledLocalModelRegistry(temp.root)
        val resolver = DownloadedLocalModelResolver(downloads = manager, registry = registry)
        val remote = remoteEntry()

        // 未安装时不应列出（文件与指纹都缺）。
        assertTrue(resolver.listInstalled().isEmpty())

        install(manager, remote)
        registry.put(remote)

        // 关键回归：注册表里的 remote-* 条目必须能被列出并解析到。
        val listed = resolver.listInstalled()
        assertEquals(listOf(remote.id), listed.map { it.id })
        assertEquals(manager.fileOf(remote).absolutePath, listed.single().absolutePath)
        assertEquals(remote.displayName, listed.single().displayName)
        assertEquals(remote.id, resolver.resolve(remote.id).id)
    }

    @Test
    fun registryEntryWithoutFileRaisesNotInstalled() = runBlocking {
        val manager = LocalModelDownloadManager(temp.root, OkHttpClient())
        val registry = InstalledLocalModelRegistry(temp.root)
        val resolver = DownloadedLocalModelResolver(downloads = manager, registry = registry)
        val remote = remoteEntry("remote-ghost-000000000000")

        registry.put(remote)
        try {
            resolver.resolve(remote.id)
            fail("Expected NOT_INSTALLED")
        } catch (error: LocalModelProviderException) {
            assertEquals(LocalModelProviderError.NOT_INSTALLED, error.code)
        }
        assertTrue(resolver.listInstalled().isEmpty())
    }

    @Test
    fun catalogAndRegistryAreMergedWithCatalogWinningDuplicates() = runBlocking {
        val manager = LocalModelDownloadManager(temp.root, OkHttpClient())
        val registry = InstalledLocalModelRegistry(temp.root)
        val resolver = DownloadedLocalModelResolver(downloads = manager, registry = registry)

        // 注册表里塞一个与静态目录同 id 但显示名不同的条目，静态目录应优先。
        registry.put(entry.copy(displayName = "Registry version"))
        val merged = resolver.resolvedEntries().filter { it.id == entry.id }
        assertEquals(1, merged.size)
        assertEquals(entry.displayName, merged.single().displayName)

        // 静态目录条目本身必须仍在合并结果里。
        assertTrue(resolver.resolvedEntries().any { it.id == "qwen3-0.6b-gguf" })
    }

    @Test
    fun deletedModelLeavesRegistryAndDisappearsFromListing() = runBlocking {
        val registry = InstalledLocalModelRegistry(temp.root)
        val manager = LocalModelDownloadManager(temp.root, OkHttpClient(), registry = registry)
        val remote = remoteEntry("remote-deleted-111111111111")
        install(manager, remote)
        registry.put(remote)
        assertTrue(DownloadedLocalModelResolver(downloads = manager, registry = registry)
            .listInstalled().any { it.id == remote.id })

        manager.delete(remote)

        assertTrue(registry.list().none { it.id == remote.id })
        assertTrue(DownloadedLocalModelResolver(downloads = manager, registry = registry)
            .listInstalled().none { it.id == remote.id })
    }
}
