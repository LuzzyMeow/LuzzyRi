package me.rerere.rikkahub.data.skills

import java.io.File
import java.util.zip.ZipFile
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.DefaultAssistant
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BuiltinSkillsTest {
    @Test
    fun `local skill overrides builtin skill with same name`() {
        val local = SkillMetadata(name = "shared", description = "local", skillDir = File("skills/shared"))
        val merged = mergeWithBuiltinSkills(
            local = listOf(local),
            builtin = listOf(
                SkillMetadata(name = "shared", description = "builtin", skillDir = File("builtin/shared"), builtin = true),
                SkillMetadata(name = "only-builtin", description = "builtin", skillDir = File("builtin/only"), builtin = true),
            ),
        )

        assertEquals(listOf("shared", "only-builtin"), merged.map { it.name })
        assertEquals(local, merged.first())
    }

    @Test
    fun `complete luzzy distill skill is shipped as verified builtin package`() {
        val assetsRoot = File("src/main/assets/builtin_skills")
        val manifestFile = File(assetsRoot, "manifest.json")
        assertTrue("Missing builtin manifest", manifestFile.isFile)
        val manifest = JsonInstant.decodeFromString<BuiltinSkillsManifest>(manifestFile.readText())
        assertEquals(1, manifest.schema_version)
        val item = manifest.skills.single()
        assertEquals("luzzy-distill-skill", item.name)
        assertEquals("2.1.0", item.version)
        assertTrue(item.default_enabled_for_default_assistant)
        assertNotNull(item.prompt_description)
        assertTrue(item.prompt_description!!.length <= 1024)
        assertTrue(item.prompt_description!!.contains("蒸馏这本书/这个视频/这期播客"))
        assertTrue(item.prompt_description!!.contains("make a skill portable / shareable with others"))
        assertTrue(item.file_count >= 2000)
        assertTrue(item.total_bytes > 60L * 1024 * 1024)

        val zipFile = File(assetsRoot, item.zip)
        assertTrue(zipFile.isFile)
        assertEquals(item.sha256, sha256File(zipFile))
        ZipFile(zipFile).use { zip ->
            val entries = zip.entries().asSequence().filterNot { it.isDirectory }.toList()
            assertEquals(item.file_count, entries.size)
            assertEquals(item.total_bytes, entries.sumOf { it.size })
            assertTrue(entries.any { it.name == "SKILL.md" })
            assertTrue(entries.any { it.name.endsWith("/.gitignore") || it.name.startsWith(".") })
            assertFalse(entries.any { it.name.contains("__pycache__") || it.name.endsWith(".pyc") })
            assertFalse(entries.any { it.name == ".deja/live_rules.jsonl" })
            val skillMd = zip.getInputStream(zip.getEntry("SKILL.md"))
                .bufferedReader(Charsets.UTF_8)
                .use { it.readText() }
            val validation = SkillDocumentValidator.inspect(skillMd)
            assertTrue(validation.toString(), validation.valid)
            assertEquals("技能工坊", validation.category)
            assertEquals(listOf("元技能", "技能蒸馏", "技能创作"), validation.tags)
        }
    }

    @Test
    fun `default assistant auto enables builtin only once and respects later unbind`() {
        val previousNames = DefaultAssistant.builtinSkillNames
        val previousEnabled = DefaultAssistant.defaultEnabledBuiltinSkillNames
        DefaultAssistant.builtinSkillNames = setOf("luzzy-distill-skill")
        DefaultAssistant.defaultEnabledBuiltinSkillNames = setOf("luzzy-distill-skill")
        try {
            val defaults = DefaultAssistant.defaults()
            assertTrue("luzzy-distill-skill" in defaults.boundSkills)
            assertTrue("luzzy-distill-skill" in defaults.enabledSkills)
            assertTrue("luzzy-distill-skill" in defaults.builtInSkillsSeen)

            val oldUser = DefaultAssistant.defaults().copy(
                boundSkills = emptySet(),
                enabledSkills = emptySet(),
                builtInSkillsSeen = emptySet(),
            )
            val upgraded = DefaultAssistant.applyFixed(oldUser, embeddingModelId = null)
            assertTrue("luzzy-distill-skill" in upgraded.boundSkills)
            assertTrue("luzzy-distill-skill" in upgraded.enabledSkills)
            assertTrue("luzzy-distill-skill" in upgraded.builtInSkillsSeen)

            val unbound = upgraded.copy(boundSkills = emptySet(), enabledSkills = emptySet())
            val reapplied = DefaultAssistant.applyFixed(unbound, embeddingModelId = null)
            assertFalse("luzzy-distill-skill" in reapplied.boundSkills)
            assertFalse("luzzy-distill-skill" in reapplied.enabledSkills)

            val disabled = upgraded.copy(enabledSkills = emptySet())
            val reappliedDisabled = DefaultAssistant.applyFixed(disabled, embeddingModelId = null)
            assertTrue("luzzy-distill-skill" in reappliedDisabled.boundSkills)
            assertFalse("luzzy-distill-skill" in reappliedDisabled.enabledSkills)
        } finally {
            DefaultAssistant.builtinSkillNames = previousNames
            DefaultAssistant.defaultEnabledBuiltinSkillNames = previousEnabled
        }
    }

    @Test
    fun `default assistant fixed skills repair orphan enabled and legacy binding state`() {
        val previousNames = DefaultAssistant.builtinSkillNames
        val previousEnabled = DefaultAssistant.defaultEnabledBuiltinSkillNames
        DefaultAssistant.builtinSkillNames = setOf("luzzy-distill-skill")
        DefaultAssistant.defaultEnabledBuiltinSkillNames = setOf("luzzy-distill-skill")
        try {
            val seen = setOf("luzzy-distill-skill")
            val orphaned = Assistant(
                id = DefaultAssistant.id,
                name = DefaultAssistant.NAME,
                isBuiltIn = true,
                boundSkills = setOf("manual"),
                enabledSkills = setOf("manual", "orphan"),
                builtInSkillsSeen = seen,
            )
            val repaired = DefaultAssistant.applyFixed(orphaned, embeddingModelId = null)
            assertEquals(setOf("manual"), repaired.boundSkills)
            assertEquals(setOf("manual"), repaired.enabledSkills)

            val legacyEnabledOnly = Assistant(
                id = DefaultAssistant.id,
                name = DefaultAssistant.NAME,
                isBuiltIn = true,
                enabledSkills = setOf("legacy"),
                builtInSkillsSeen = seen,
            )
            val promoted = DefaultAssistant.applyFixed(legacyEnabledOnly, embeddingModelId = null)
            assertEquals(setOf("legacy"), promoted.boundSkills)
            assertEquals(setOf("legacy"), promoted.enabledSkills)

            val newDefault = Assistant(
                id = DefaultAssistant.id,
                name = DefaultAssistant.NAME,
                isBuiltIn = true,
            )
            val withNewDefault = DefaultAssistant.applyFixed(newDefault, embeddingModelId = null)
            assertEquals(setOf("luzzy-distill-skill"), withNewDefault.boundSkills)
            assertEquals(setOf("luzzy-distill-skill"), withNewDefault.enabledSkills)
        } finally {
            DefaultAssistant.builtinSkillNames = previousNames
            DefaultAssistant.defaultEnabledBuiltinSkillNames = previousEnabled
        }
    }
}
