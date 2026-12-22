package me.rerere.rikkahub.data.ai.transformers

import kotlinx.coroutines.test.runTest
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.db.entity.WorkspaceEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class WorkspaceReminderTransformerTest {

    @Test
    fun `os-release should prefer pretty name`() {
        val content = """
            NAME="Alpine Linux"
            ID=alpine
            VERSION_ID=3.24.1
            PRETTY_NAME="Alpine Linux v3.24"
            HOME_URL="https://alpinelinux.org/"
        """.trimIndent()
        assertEquals("Alpine Linux v3.24", parseOsReleaseName(content))
    }

    @Test
    fun `os-release should fall back to name and version`() {
        val content = """
            # comment
            NAME='Ubuntu'
            VERSION_ID="24.04"
        """.trimIndent()
        assertEquals("Ubuntu 24.04", parseOsReleaseName(content))
    }

    @Test
    fun `os-release without name should return null`() {
        assertNull(parseOsReleaseName("ID=unknown\nnot a key value line\n"))
    }

    @Test
    fun `os-release name should be sanitized and truncated`() {
        val name = parseOsReleaseName("PRETTY_NAME=\"Distro\u0007 ${"x".repeat(200)}\"")!!
        assertEquals(80, name.length)
        assertEquals("Distro x", name.take(8))
    }

    @Test
    fun `remote environment should be loaded once per config`() = runTest {
        val cache = RemoteEnvironmentCache()
        var loads = 0
        val load = suspend { RemoteEnvironment("/bin/bash", "Debian ${++loads}") }

        assertEquals("Debian 1", cache.get("w", "config-a", load).getOrThrow().distro)
        assertEquals("Debian 1", cache.get("w", "config-a", load).getOrThrow().distro)
        // 连接配置改了, 可能已经换了一台机器
        assertEquals("Debian 2", cache.get("w", "config-b", load).getOrThrow().distro)
        assertEquals(2, loads)
    }

    @Test
    fun `remote failure should be reused until it expires`() = runTest {
        var now = 0L
        val cache = RemoteEnvironmentCache(failureTtlMillis = 60_000, now = { now })
        var loads = 0
        val failing = suspend {
            loads++
            throw IOException("unreachable")
        }

        assertTrue(cache.get("w", "config", failing).isFailure)
        now = 59_999
        assertTrue(cache.get("w", "config", failing).isFailure)
        assertEquals(1, loads)

        now = 60_000
        val recovered = cache.get("w", "config") { RemoteEnvironment("/bin/sh", null) }
        assertEquals("/bin/sh", recovered.getOrThrow().shell)
    }

    @Test
    fun `workspace cwd is moved out of the static system prompt`() {
        val workspace = WorkspaceEntity(
            id = "workspace-id",
            name = "Test Workspace",
            root = "/workspace",
            createdAt = 0L,
            updatedAt = 0L,
        )

        val prompt = buildWorkspacePrompt(workspace, "/bin/sh", null)
        assertFalse(prompt.contains("Current working directory"))

        val cwdPrompt = buildWorkspaceCwdPrompt(
            cwd = "/workspace/sub",
            agentsPath = "/workspace/sub/AGENTS.md",
            agentsContent = "follow these instructions",
        )!!
        assertTrue(cwdPrompt.contains("Current working directory: `/workspace/sub`"))
        assertTrue(cwdPrompt.contains("AGENTS.md source: /workspace/sub/AGENTS.md"))
        assertTrue(cwdPrompt.contains("follow these instructions"))
    }

    @Test
    fun `empty workspace cwd context is omitted`() {
        assertNull(buildWorkspaceCwdPrompt(cwd = null, agentsPath = null, agentsContent = null))
        assertNull(buildWorkspaceCwdPrompt(cwd = "   ", agentsPath = null, agentsContent = null))
    }

    @Test
    fun `cwd reminder replaces tail instead of duplicating`() {
        val base = listOf(UIMessage.system("sys"), UIMessage.user("hello"))

        val first = base.withWorkspaceCwdReminder("<workspace_cwd>cwd A</workspace_cwd>")
        val again = first.withWorkspaceCwdReminder("<workspace_cwd>cwd A</workspace_cwd>")
        val moved = again.withWorkspaceCwdReminder("<workspace_cwd>cwd B</workspace_cwd>")

        assertEquals(3, first.size)
        assertTrue(first.last().isSynthetic)
        assertTrue(again === first)
        assertEquals(3, moved.size)
        assertTrue(moved.last().toText().contains("cwd B"))
        assertEquals(1, moved.count { it.toText().contains("<workspace_cwd>") })
    }

    @Test
    fun `workspace prompt is not appended twice`() {
        val base = listOf(UIMessage.system("sys"), UIMessage.user("hi"))
        val prompt = "<workspace>rules</workspace>"

        val once = base.withWorkspacePrompt(prompt)
        val twice = once.withWorkspacePrompt(prompt)

        assertEquals(2, twice.size)
        assertTrue(twice.first().toText().contains(prompt))
        assertTrue(twice === once)
    }

    @Test
    fun `upload file index maps original names to bounded upload paths`() {
        val index = buildUploadFileIndex(
            listOf(
                UploadFileIndexItem("报告<1>.pdf", "/upload/报告_1_.pdf", 2048, "application/pdf"),
                UploadFileIndexItem("notes.txt", "/upload/notes.txt", 10, "text/plain"),
                UploadFileIndexItem("outside", "/etc/passwd", 1, "text/plain"),
            )
        )!!
        assertTrue(index.startsWith("<upload_files>"))
        assertTrue(index.endsWith("</upload_files>"))
        assertTrue(index.contains("- \"报告&lt;1&gt;.pdf\" → /upload/报告_1_.pdf (2048 bytes, application/pdf)"))
        assertTrue(index.contains("- \"notes.txt\" → /upload/notes.txt (10 bytes, text/plain)"))
        assertFalse(index.contains("/etc/passwd"))
        assertNull(buildUploadFileIndex(emptyList()))
    }

    @Test
    fun `upload file index respects entry and character limits`() {
        val items = (0 until 60).map { index ->
            val name = "file-%02d.txt".format(index)
            UploadFileIndexItem(name, "/upload/$name", index.toLong())
        }
        val limited = buildUploadFileIndex(items, maxEntries = 10, maxChars = 10_000)!!
        assertTrue(limited.contains("- \"file-00.txt\""))
        assertFalse(limited.contains("- \"file-10.txt\""))
        assertTrue(limited.contains("more upload file(s) not shown"))

        val short = buildUploadFileIndex(items, maxEntries = 40, maxChars = 160)
        assertTrue(short == null || short.length <= 160)
    }

    @Test
    fun `upload files reminder replaces tail instead of duplicating`() {
        val base = listOf(UIMessage.system("sys"), UIMessage.user("hello"))

        val first = base.withUploadFilesReminder("<upload_files>a</upload_files>")
        val again = first.withUploadFilesReminder("<upload_files>a</upload_files>")
        val replaced = again.withUploadFilesReminder("<upload_files>b</upload_files>")

        assertEquals(3, first.size)
        assertTrue(first.last().isSynthetic)
        assertTrue(again === first)
        assertEquals(3, replaced.size)
        assertTrue(replaced.last().toText().contains("<upload_files>b</upload_files>"))
        assertEquals(1, replaced.count { it.toText().contains("<upload_files>") })
    }
}
