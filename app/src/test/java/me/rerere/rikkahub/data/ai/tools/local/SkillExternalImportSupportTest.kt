package me.rerere.rikkahub.data.ai.tools.local

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SkillExternalImportSupportTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `parses supported GitHub repository and tree URLs`() {
        val repo = parseGitHubSkillUrl("https://github.com/STA1N156/RP-Hub")
        assertNotNull(repo)
        assertEquals("STA1N156", repo!!.owner)
        assertEquals("RP-Hub", repo.repo)
        assertNull(repo.branch)
        assertNull(repo.path)

        val tree = parseGitHubSkillUrl("https://github.com/owner/repo/tree/main/skills/demo")
        assertNotNull(tree)
        assertEquals("owner", tree!!.owner)
        assertEquals("repo", tree.repo)
        assertEquals("main", tree.branch)
        assertEquals("skills/demo", tree.path)

        val dotGit = parseGitHubSkillUrl("https://github.com/owner/repo.git")
        assertEquals("repo", dotGit?.repo)
        assertNull(parseGitHubSkillUrl("http://github.com/owner/repo"))
        assertNull(parseGitHubSkillUrl("https://example.com/owner/repo"))
    }

    @Test
    fun `extracts root SKILL package and rejects ambiguous multi-skill zip`() {
        val rootZip = zipBytes(
            mapOf(
                "SKILL.md" to "---\nname: alpha\ndescription: demo\n---\nbody",
                "assets/note.txt" to "note",
            )
        )
        val root = extractSkillPackageFromZip(
            input = ByteArrayInputStream(rootZip),
            cacheRoot = tempFolder.newFolder("root-zip"),
            sourceLabel = "root.zip",
            entryPath = null,
        )
        assertEquals(setOf("SKILL.md", "assets/note.txt"), root.files.keys)
        assertEquals("note", root.files.getValue("assets/note.txt").toString(Charsets.UTF_8))

        val multiZip = zipBytes(
            mapOf(
                "repo-main/alpha/SKILL.md" to "---\nname: alpha\ndescription: a\n---\na",
                "repo-main/alpha/a.txt" to "alpha-data",
                "repo-main/beta/SKILL.md" to "---\nname: beta\ndescription: b\n---\nb",
                "repo-main/beta/b.txt" to "beta-data",
            )
        )
        assertThrows(SkillPackageSelectionException::class.java) {
            extractSkillPackageFromZip(
                input = ByteArrayInputStream(multiZip),
                cacheRoot = tempFolder.newFolder("multi-ambiguous"),
                sourceLabel = "multi.zip",
                entryPath = null,
            )
        }
        val selected = extractSkillPackageFromZip(
            input = ByteArrayInputStream(multiZip),
            cacheRoot = tempFolder.newFolder("multi-selected"),
            sourceLabel = "multi.zip",
            entryPath = "alpha",
        )
        assertEquals(setOf("SKILL.md", "a.txt"), selected.files.keys)
        assertEquals("alpha-data", selected.files.getValue("a.txt").toString(Charsets.UTF_8))
    }

    @Test
    fun `rejects path traversal entries before extracting`() {
        val zip = zipBytes(
            mapOf(
                "SKILL.md" to "---\nname: alpha\ndescription: demo\n---\nbody",
                "../escape.txt" to "bad",
            )
        )
        assertThrows(RuntimeException::class.java) {
            extractSkillPackageFromZip(
                input = ByteArrayInputStream(zip),
                cacheRoot = tempFolder.newFolder("unsafe-zip"),
                sourceLabel = "unsafe.zip",
                entryPath = null,
            )
        }
        assertTrue(tempFolder.root.listFiles().orEmpty().none { it.name == "escape.txt" })
    }

    private fun zipBytes(files: Map<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            files.forEach { (path, content) ->
                zip.putNextEntry(ZipEntry(path))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
