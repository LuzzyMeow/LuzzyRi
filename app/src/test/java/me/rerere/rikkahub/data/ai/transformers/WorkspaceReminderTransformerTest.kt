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
}
