package me.rerere.rikkahub.data.skills

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SkillZipImporterTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `zip extraction rejects traversal and enforces limits`() {
        val traversal = zipOf(mapOf("../escape.txt" to "bad", "SKILL.md" to "---\nname: a\ndescription: d\n---\n"))
        val root = tempFolder.newFolder("zip-traversal")
        val error = runCatching {
            SkillZipImporter.extract(ByteArrayInputStream(traversal), root)
        }.exceptionOrNull()
        assertTrue(error != null)
        assertFalse(File(root.parentFile, "escape.txt").exists())

        val twoFiles = zipOf(
            mapOf(
                "SKILL.md" to "---\nname: a\ndescription: d\n---\n",
                "notes.txt" to "x",
            )
        )
        val limitRoot = tempFolder.newFolder("zip-limit")
        val limitError = runCatching {
            SkillZipImporter.extract(
                ByteArrayInputStream(twoFiles),
                limitRoot,
                SkillPackageLimits(maxFiles = 1, maxFileBytes = 1024, maxTotalBytes = 2048, label = "test"),
            )
        }.exceptionOrNull()
        assertTrue(limitError != null)
    }

    @Test
    fun `zip extraction keeps hidden files and treats nested SKILL as package content`() {
        val bytes = zipOf(
            mapOf(
                "SKILL.md" to "---\nname: root-skill\ndescription: root\n---\nroot body",
                ".github/workflows/check.yml" to "name: check",
                "nested/SKILL.md" to "---\nname: nested-skill\ndescription: nested\n---\nnested",
                "nested/notes.txt" to "keep",
            )
        )
        val extracted = tempFolder.newFolder("zip-valid")
        val sources = SkillZipImporter.extract(ByteArrayInputStream(bytes), extracted)
        assertEquals(listOf(""), sources.map { it.basePath })
        assertTrue(File(extracted, ".github/workflows/check.yml").isFile)

        val target = tempFolder.newFolder("zip-copied")
        val allBases = sources.map { it.basePath }
        SkillZipImporter.copySkillFiles(extracted, sources.single().basePath, allBases, target)
        assertTrue(File(target, "SKILL.md").isFile)
        assertEquals("keep", File(target, "nested/notes.txt").readText())
        assertTrue(File(target, "nested/SKILL.md").isFile)
    }

    @Test
    fun `multi skill zip only discovers shallowest skill roots`() {
        val bytes = zipOf(
            mapOf(
                "alpha/SKILL.md" to "---\nname: alpha\ndescription: a\n---\na",
                "alpha/reference/SKILL.md" to "---\nname: alpha-ref\ndescription: ref\n---\nref",
                "beta/SKILL.md" to "---\nname: beta\ndescription: b\n---\nb",
            )
        )
        val extracted = tempFolder.newFolder("zip-multi")
        val sources = SkillZipImporter.extract(ByteArrayInputStream(bytes), extracted)
        assertEquals(listOf("alpha", "beta"), sources.map { it.basePath }.sorted())
    }

    private fun zipOf(entries: Map<String, String>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }
}
