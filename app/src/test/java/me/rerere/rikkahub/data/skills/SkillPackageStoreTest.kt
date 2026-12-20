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

    @Test
    fun `history and archives use content addressed blobs instead of copying packages`() {
        val root = tempFolder.newFolder("content_addressed")
        val history = SkillHistoryStore(root.resolve("history"))
        val archives = SkillArchiveStore(root.resolve("archive"))
        val skill = skillMetadata("blob-skill")
        val attachment = "same attachment bytes".toByteArray()
        val first = mapOf(
            "SKILL.md" to skillMarkdown("blob-skill", "v1").toByteArray(),
            "assets/same.txt" to attachment,
        )
        val second = mapOf(
            "SKILL.md" to skillMarkdown("blob-skill", "v2").toByteArray(),
            "assets/same.txt" to attachment,
        )

        val r1 = history.record(skill, first, "v1")!!
        val r2 = history.record(skill, second, "v2")!!
        assertTrue(
            history.readPackage("blob-skill", r1.revision)!!["SKILL.md"]!!
                .toString(Charsets.UTF_8).contains("version: v1"),
        )
        assertTrue(
            history.readPackage("blob-skill", r2.revision)!!["SKILL.md"]!!
                .toString(Charsets.UTF_8).contains("version: v2"),
        )
        assertArrayEquals(
            attachment,
            history.readPackage("blob-skill", r2.revision)!!["assets/same.txt"],
        )
        assertFalse(File(root, "history/blobs").listFiles().isNullOrEmpty())
        assertFalse(root.resolve("history").resolve(hash("blob-skill")).resolve(r1.revision).resolve("package").exists())
        val blobCountAfterHistory = root.resolve("history/blobs").listFiles()!!.size
        assertTrue(blobCountAfterHistory in 1..3)

        val archive1 = archives.archive(skill, first, "a1", listOf("assistant"))!!
        val archive2 = archives.archive(skill, second, "a2", listOf("assistant"))!!
        assertEquals(
            "same attachment bytes",
            archives.readFiles(archive1.id)!!["assets/same.txt"]!!.toString(Charsets.UTF_8),
        )
        assertEquals(
            "same attachment bytes",
            archives.readFiles(archive2.id)!!["assets/same.txt"]!!.toString(Charsets.UTF_8),
        )
        assertFalse(root.resolve("archive").resolve(archive1.id).resolve("package").exists())
        assertFalse(root.resolve("archive").resolve(archive2.id).resolve("package").exists())
        assertTrue(root.resolve("archive/blobs").listFiles()!!.size <= 3)
    }

    @Test
    fun `disk package limits allow large skill directories while inline packages stay small`() {
        val root = tempFolder.newFolder("limits")
        repeat(250) { index ->
            File(root, "files/file-$index.txt").apply {
                parentFile.mkdirs()
                writeText("x$index")
            }
        }
        File(root, "SKILL.md").writeText(skillMarkdown("limit-skill", "1"))
        val collected = SkillPackageFiles.collect(root)
        assertEquals(251, collected.size)
        assertTrue(
            runCatching {
                SkillPackageFiles.normalizeAndValidate(collected, limits = InlineSkillPackageLimits)
            }.isFailure
        )

        val bigFile = ByteArray(3 * 1024 * 1024) { 1 }
        val diskRoot = tempFolder.newFolder("disk-big")
        File(diskRoot, "SKILL.md").writeText(skillMarkdown("big-skill", "1"))
        File(diskRoot, "assets/big.bin").apply {
            parentFile.mkdirs()
            writeBytes(bigFile)
        }
        assertEquals(2, SkillPackageFiles.listEntries(diskRoot).size)
        assertTrue(
            runCatching {
                SkillPackageFiles.normalizeAndValidate(
                    mapOf(
                        "SKILL.md" to "---\nname: x\ndescription: d\n---\n".toByteArray(),
                        "assets/big.bin" to bigFile,
                    ),
                    limits = InlineSkillPackageLimits,
                )
            }.isFailure
        )
        assertEquals(
            2,
            SkillPackageFiles.normalizeAndValidate(
                mapOf(
                    "SKILL.md" to "---\nname: x\ndescription: d\n---\n".toByteArray(),
                    "assets/big.bin" to bigFile,
                ),
                limits = DiskSkillPackageLimits,
            ).size,
        )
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
