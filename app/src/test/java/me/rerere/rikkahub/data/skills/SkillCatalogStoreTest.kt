package me.rerere.rikkahub.data.skills

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SkillCatalogStoreTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `catalog stores technical origin fields and sanitizes source`() {
        val dir = tempFolder.newFolder("skill_catalog")
        val store = SkillCatalogStore(dir)
        val record = SkillCatalogRecord(
            directory_name = "demo",
            origin = SkillOrigins.IMPORT,
            source = "https://user:pass@github.com/owner/repo/archive.zip?access_token=secret",
            imported_at = 1234L,
            package_digest = "a".repeat(64),
            file_count = 3,
            total_bytes = 512L,
            fingerprint = "fp",
        )

        assertTrue(store.save(listOf(record)))
        val loaded = store.load()
        assertTrue(loaded.valid)
        val restored = loaded.entries.single()
        assertEquals("demo", restored.directory_name)
        assertEquals(SkillOrigins.IMPORT, restored.origin)
        assertEquals(1234L, restored.imported_at)
        assertEquals("a".repeat(64), restored.package_digest)
        assertEquals(3, restored.file_count)
        assertEquals(512L, restored.total_bytes)
        assertEquals("https://github.com/owner/repo/archive.zip", restored.source)
        assertFalse(restored.source!!.contains("secret"))
        assertFalse(restored.source!!.contains("pass"))
    }

    @Test
    fun `missing or corrupt catalog is reported invalid and can be rebuilt`() {
        val dir = tempFolder.newFolder("rebuild_catalog")
        val store = SkillCatalogStore(dir)
        assertFalse(store.load().valid)
        store.file.writeText("{ not-json")
        assertFalse(store.load().valid)
        assertTrue(store.load().entries.isEmpty())

        val rebuilt = listOf(
            SkillCatalogRecord(
                directory_name = "local-skill",
                origin = SkillOrigins.USER,
                source = null,
                imported_at = 1L,
                package_digest = "b".repeat(64),
                file_count = 2,
                total_bytes = 42L,
            )
        )
        assertTrue(store.save(rebuilt))
        assertEquals(rebuilt, store.load().entries)
    }

    @Test
    fun `local source paths are reduced to a file name`() {
        assertEquals("demo.zip", sanitizeSkillSource("file:///storage/emulated/0/Download/demo.zip"))
        assertEquals("skill.md", sanitizeSkillSource("C:\\Users\\tester\\Desktop\\skill.md"))
        assertNull(sanitizeSkillSource("   "))
        assertEquals("user", sanitizeSkillSource("  user  "))
    }

    @Suppress("unused")
    private fun unusedFile() = File("unused")
}
