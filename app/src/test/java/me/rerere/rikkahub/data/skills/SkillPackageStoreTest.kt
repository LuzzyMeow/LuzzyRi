package me.rerere.rikkahub.data.skills

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SkillPackageStoreTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `history clear isolates reused skill names and removes stale revisions`() {
        val store = SkillHistoryStore(tempFolder.newFolder("history"))
        val skill = skillMetadata("alpha")
        val files = mapOf(
            "SKILL.md" to skillMarkdown("alpha", "v1").toByteArray(),
            "notes/guide.txt" to "attachment".toByteArray(),
        )

        val record = store.record(skill, files, "edit")
        assertNotNull(record)
        assertEquals(1, store.list("alpha").size)
        assertArrayEquals(
            "attachment".toByteArray(),
            store.readPackage("alpha", record!!.revision)!!["notes/guide.txt"],
        )

        assertTrue(store.clear("alpha"))
        assertTrue(store.list("alpha").isEmpty())
        assertNull(store.readPackage("alpha", record.revision))

        val newSkill = SkillMetadata(
            name = "alpha",
            description = "new object",
            skillDir = tempFolder.newFolder("new-alpha"),
        )
        val newRecord = store.record(newSkill, files, "create")
        assertEquals(listOf(newRecord!!.revision), store.list("alpha").map { it.revision })
    }

    @Test
    fun `history move safely merges conflicting destination and keeps source when blocked`() {
        val root = tempFolder.newFolder("history")
        val store = SkillHistoryStore(root)
        val sourceSkill = skillMetadata("alpha")
        val files = mapOf("SKILL.md" to skillMarkdown("alpha", "source").toByteArray())
        val sourceRecord = store.record(sourceSkill, files, "edit")!!

        val sourceDir = root.resolve(hash("alpha"))
        val targetDir = root.resolve(hash("beta"))
        val conflictingRevision = targetDir.resolve(sourceRecord.revision).apply { mkdirs() }
        File(conflictingRevision, "marker.txt").writeText("target-version")

        assertTrue(store.move("alpha", "beta"))
        assertFalse(sourceDir.exists())
        assertEquals("target-version", File(conflictingRevision, "marker.txt").readText())
        val movedRevision = targetDir.resolve("${sourceRecord.revision}-moved")
        assertTrue(movedRevision.isDirectory)
        assertNotNull(store.readPackage("beta", "${sourceRecord.revision}-moved"))
        assertTrue(store.list("beta").any { it.revision == sourceRecord.revision })

        val blockedSkill = skillMetadata("gamma")
        val blockedRecord = store.record(blockedSkill, files, "edit")!!
        val sourceBeforeFailure = root.resolve(hash("gamma"))
        val blockedTarget = root.resolve(hash("delta"))
        blockedTarget.parentFile?.mkdirs()
        blockedTarget.writeText("not a directory")

        assertFalse(store.move("gamma", "delta"))
        assertTrue(sourceBeforeFailure.exists())
        assertNotNull(store.readPackage("gamma", blockedRecord.revision))
        assertTrue(blockedTarget.isFile)
    }

    @Test
    fun `archive store persists and returns complete package including attachments`() {
        val root = tempFolder.newFolder("archives")
        val store = SkillArchiveStore(root)
        val skill = skillMetadata("archive-me")
        val binary = byteArrayOf(0, 1, 2, 127, -1)
        val files = mapOf(
            "SKILL.md" to skillMarkdown("archive-me", "version").toByteArray(),
            "assets/sample.bin" to binary,
        )

        val record = store.archive(
            skill = skill,
            files = files,
            reason = "test",
            boundAssistantIds = listOf("assistant-1", "assistant-1"),
        )

        assertNotNull(record)
        assertEquals(listOf("assistant-1"), record!!.bound_assistant_ids)
        assertTrue(store.list().any { it.id == record.id })
        val restored = store.readFiles(record.id)
        assertNotNull(restored)
        assertEquals(setOf("SKILL.md", "assets/sample.bin"), restored!!.keys)
        assertArrayEquals(binary, restored["assets/sample.bin"])
        assertTrue(store.delete(record.id))
        assertNull(store.readFiles(record.id))
    }

    private fun skillMetadata(name: String): SkillMetadata = SkillMetadata(
        name = name,
        description = "description",
        skillDir = tempFolder.newFolder("skill-${name}-${System.nanoTime()}"),
    )

    private fun skillMarkdown(name: String, version: String): String =
        "---\nname: $name\ndescription: description\nversion: $version\n---\n\nbody"

    private fun hash(name: String): String = sha256Hex(name.toByteArray()).take(16)
}
