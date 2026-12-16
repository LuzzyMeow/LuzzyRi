package me.rerere.rikkahub.data.localmodels

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 注册表落盘行为：put/list/remove/覆盖/损坏文件容错。
 * 全部在 JVM 上跑，不碰真实网络，也不依赖 Android Context。
 */
class InstalledLocalModelRegistryTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun registry(root: File = temp.root) = InstalledLocalModelRegistry(rootDir = root)

    private fun remoteEntry(id: String = "remote-tiny-abc123def456") = LocalModelEntry(
        id = id,
        displayName = "Discovered tiny",
        description = "Acme/tiny",
        repository = "Acme/tiny",
        revision = "deadbeefdeadbeefdeadbeefdeadbeefdeadbeef",
        fileName = "tiny-Q4_K_M.gguf",
        sha256 = "a".repeat(64),
        byteSize = 4096L,
        license = "apache-2.0",
        languages = emptyList(),
        tags = listOf("gguf"),
        kind = LocalModelKind.CHAT,
        verified = true,
        modelScopeRepository = "Acme/tiny",
        modelScopeRevision = "master",
        huggingFaceRevision = "deadbeefdeadbeefdeadbeefdeadbeefdeadbeef",
    )

    @Test
    fun putListAndRemoveRoundTripThroughDisk() = runBlocking {
        val root = temp.newFolder("registry-root")
        val store = registry(root)
        val entry = remoteEntry()

        assertTrue(store.list().isEmpty())
        store.put(entry)

        // 落盘位置固定：<rootDir>/local_models/registry.json
        val file = File(File(root, "local_models"), "registry.json")
        assertTrue("registry.json 应写在约定位置", file.isFile)

        // 换一个实例读，证明是真落盘而不是内存缓存。
        val reloaded = registry(root).list().single()
        assertEquals(entry, reloaded)
        assertEquals(entry.modelScopeRepository, reloaded.modelScopeRepository)
        assertEquals(entry.huggingFaceRevision, reloaded.huggingFaceRevision)

        store.remove(entry.id)
        assertTrue(store.list().isEmpty())
        assertTrue(registry(root).list().isEmpty())
    }

    @Test
    fun putReplacesSameIdAndKeepsOthers() = runBlocking {
        val store = registry()
        val first = remoteEntry("remote-a")
        val second = remoteEntry("remote-b")
        store.put(first)
        store.put(second)
        assertEquals(setOf("remote-a", "remote-b"), store.list().map { it.id }.toSet())

        store.put(first.copy(displayName = "Renamed"))
        val list = store.list()
        assertEquals(2, list.size)
        assertEquals("Renamed", list.single { it.id == "remote-a" }.displayName)
    }

    @Test
    fun removeUnknownIdIsNoOp() = runBlocking {
        val store = registry()
        store.put(remoteEntry("remote-keep"))
        store.remove("remote-missing")
        assertEquals(listOf("remote-keep"), store.list().map { it.id })
    }

    @Test
    fun corruptFileIsBackedUpAndTreatedAsEmpty() = runBlocking {
        val root = temp.newFolder("corrupt-root")
        val file = File(File(root, "local_models").apply { mkdirs() }, "registry.json")
        file.writeText("{ this is not json")

        val store = registry(root)
        assertTrue(store.list().isEmpty())
        assertTrue("损坏文件应备份为 registry.json.bad", File(file.parentFile, "registry.json.bad").isFile)
        assertTrue("原文件被移走后不应再是解析目标", !file.isFile || file.readText().isBlank())

        // 损坏后仍可继续使用。
        store.put(remoteEntry("remote-after-corrupt"))
        assertEquals(listOf("remote-after-corrupt"), registry(root).list().map { it.id })
    }

    @Test
    fun blankFileIsTreatedAsEmpty() = runBlocking {
        val root = temp.newFolder("blank-root")
        val file = File(File(root, "local_models").apply { mkdirs() }, "registry.json")
        file.writeText("   ")
        assertTrue(registry(root).list().isEmpty())
    }

    @Test
    fun listBlockingSeesWritesFromAnotherInstance() = runBlocking {
        val root = temp.newFolder("shared-root")
        val writer = registry(root)
        val reader = registry(root)
        assertTrue(reader.listBlocking().isEmpty())
        writer.put(remoteEntry("remote-shared"))
        // 两个实例共享同一个文件：读的那一方必须看到对方写入的条目。
        assertEquals(listOf("remote-shared"), reader.listBlocking().map { it.id })
    }

    @Test
    fun removeBlockingMatchesSuspendRemove() = runBlocking {
        val store = registry()
        store.put(remoteEntry("remote-blocking"))
        store.removeBlocking("remote-blocking")
        assertTrue(store.list().isEmpty())
        assertNull(store.list().firstOrNull())
        // 再删一次不应抛错（幂等）。
        store.removeBlocking("remote-blocking")
    }
}
