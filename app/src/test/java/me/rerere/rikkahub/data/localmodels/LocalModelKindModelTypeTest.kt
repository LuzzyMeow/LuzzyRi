package me.rerere.rikkahub.data.localmodels

import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.test.runTest
import me.rerere.ai.provider.ModelType
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 本地模型类型与 Provider 模型类型的映射。
 *
 * 映射点是穷尽 when，新增类型必须同时补映射；本测试同时覆盖映射表本身
 * 与 [DownloadedLocalModelResolver] 的真实装配（已安装条目的 type 必须带对）。
 */
class LocalModelKindModelTypeTest {
    private val root = File(System.getProperty("java.io.tmpdir"), "luzzy-localmodel-test-${UUID.randomUUID()}")

    @After
    fun cleanup() {
        root.deleteRecursively()
    }

    @Test
    fun mapsEveryKindToModelType() {
        assertEquals(ModelType.CHAT, LocalModelKind.CHAT.toModelType())
        assertEquals(ModelType.IMAGE, LocalModelKind.IMAGE.toModelType())
        assertEquals(ModelType.EMBEDDING, LocalModelKind.EMBEDDING.toModelType())
    }

    @Test
    fun onlyChatAndEmbeddingHaveLocalInference() {
        assertTrue(LocalModelKind.CHAT.hasLocalInference())
        assertTrue(LocalModelKind.EMBEDDING.hasLocalInference())
        assertFalse(LocalModelKind.IMAGE.hasLocalInference())
    }

    @Test
    fun resolverListsInstalledEntriesWithTheirModelType() = runTest {
        val downloads = LocalModelDownloadManager(root, OkHttpClient())
        val entries = LocalModelKind.entries.map { kind -> entry(kind) }
        entries.forEach { entry ->
            val file = downloads.fileOf(entry)
            file.parentFile?.mkdirs()
            file.writeText(contentOf(entry.kind))
            File(file.parentFile, "${entry.fileName}.verified").writeText(entry.sha256)
        }

        val resolver = DownloadedLocalModelResolver(downloads, entries = entries)
        val installed = resolver.listInstalled().associateBy { it.id }

        assertEquals(entries.size, installed.size)
        entries.forEach { entry ->
            assertEquals(entry.kind.toModelType(), installed.getValue(entry.id).type)
        }
        // 嵌入模型链路依赖的映射必须保持原样
        assertEquals(ModelType.EMBEDDING, installed.getValue("local-${LocalModelKind.EMBEDDING}").type)
    }

    private fun entry(kind: LocalModelKind): LocalModelEntry {
        val content = contentOf(kind)
        return LocalModelEntry(
            id = "local-$kind",
            displayName = "Local $kind",
            description = "test entry",
            repository = "test/repo",
            revision = "main",
            fileName = "model-$kind.gguf",
            sha256 = sha256(content),
            byteSize = content.length.toLong(),
            license = "test",
            languages = emptyList(),
            tags = emptyList(),
            kind = kind,
            verified = true,
        )
    }

    private fun contentOf(kind: LocalModelKind) = "model-bytes-$kind"

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray())
            .joinToString("") { "%02x".format(it) }
}
