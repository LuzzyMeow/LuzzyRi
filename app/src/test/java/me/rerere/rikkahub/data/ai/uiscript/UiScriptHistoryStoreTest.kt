package me.rerere.rikkahub.data.ai.uiscript

import me.rerere.rikkahub.data.model.UiScript
import me.rerere.rikkahub.data.model.UiScriptAsset
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import kotlin.uuid.Uuid

class UiScriptHistoryStoreTest {
    @Test
    fun `snapshot and restore keep resource bytes`() {
        val root = kotlin.io.path.createTempDirectory("ui-script-history").toFile()
        try {
            val id = Uuid.random()
            val relative = "ui_scripts/$id/assets/bg.png"
            val assetFile = File(root, relative).apply {
                parentFile?.mkdirs()
                writeBytes(byteArrayOf(1, 2, 3))
            }
            val script = UiScript(
                id = id,
                revision = 4L,
                assets = listOf(UiScriptAsset(name = "bg.png", relativePath = relative)),
            )
            val store = UiScriptHistoryStore(root, id)
            store.snapshot(script)

            assetFile.writeBytes(byteArrayOf(9))
            assertEquals(false, assetFile.readBytes().contentEquals(byteArrayOf(1, 2, 3)))

            assertEquals(1, store.restoreFiles(script, 4L))
            assertArrayEquals(byteArrayOf(1, 2, 3), assetFile.readBytes())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `restore after asset deletion recreates the file`() {
        val root = kotlin.io.path.createTempDirectory("ui-script-history-delete").toFile()
        try {
            val id = Uuid.random()
            val relative = "ui_scripts/$id/assets/voice.mp3"
            val assetFile = File(root, relative).apply {
                parentFile?.mkdirs()
                writeBytes(byteArrayOf(5, 6))
            }
            val script = UiScript(
                id = id,
                revision = 2L,
                assets = listOf(UiScriptAsset(name = "voice.mp3", relativePath = relative)),
            )
            val store = UiScriptHistoryStore(root, id)
            store.snapshot(script)
            assetFile.delete()

            assertEquals(1, store.restoreFiles(script, 2L))
            assertArrayEquals(byteArrayOf(5, 6), assetFile.readBytes())
        } finally {
            root.deleteRecursively()
        }
    }
}
