package me.rerere.rikkahub.data.model

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import me.rerere.rikkahub.data.ai.tools.local.LocalToolOption
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.normalized
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.Assert.*
import org.junit.Test
import kotlin.uuid.Uuid

class DefaultAssistantToolsTest {
    @Test
    fun `Luxi defaults and normalization always enable bilibili even before assets are ready`() {
        assertTrue(LocalToolOption.BilibiliVideo in DefaultAssistant.defaults().localTools)
        val source = DefaultAssistant.defaults().copy(localTools = emptyList())
        val restored = Settings(assistants = listOf(source)).normalized(false).assistants.single()
        assertTrue(LocalToolOption.BilibiliVideo in restored.localTools)
        assertTrue(LocalToolOption.BilibiliVideo in source.effectiveLocalTools)
    }

    @Test
    fun `other assistants preserve both switch states across serialization and normalization`() {
        for (enabled in listOf(false, true)) {
            val source = Assistant(isBuiltIn = true, localTools = if (enabled) listOf(LocalToolOption.BilibiliVideo) else emptyList())
            val settings = Settings(assistants = listOf(source))
            val restored = JsonInstant.decodeFromString<Settings>(JsonInstant.encodeToString(settings)).normalized(false)
            assertEquals(enabled, LocalToolOption.BilibiliVideo in restored.assistants.single().localTools)
            assertEquals(enabled, LocalToolOption.BilibiliVideo in source.effectiveLocalTools)
        }
    }

    @Test
    fun `Luxi defaults enable agent team and closing it is preserved`() {
        val defaults = DefaultAssistant.defaults()
        assertTrue(LocalToolOption.AgentTeam in defaults.localTools)
        assertTrue(defaults.agentTeamDefaultMigrationDone)

        val appliedDefaults = DefaultAssistant.applyFixed(defaults, null)
        assertTrue(LocalToolOption.AgentTeam in appliedDefaults.localTools)
        assertTrue(appliedDefaults.agentTeamDefaultMigrationDone)

        val userClosed = defaults.copy(localTools = defaults.localTools - LocalToolOption.AgentTeam)
        val reapplied = DefaultAssistant.applyFixed(userClosed, null)
        assertFalse(LocalToolOption.AgentTeam in reapplied.localTools)
        assertTrue(reapplied.agentTeamDefaultMigrationDone)
    }

    @Test
    fun `legacy Luxi agent team default migrates once and later close survives normalization`() {
        val previousAssetsReady = DefaultAssistant.assetsReady
        try {
            DefaultAssistant.assetsReady = true
            val legacyClosed = DefaultAssistant.defaults().copy(
                agentTeamDefaultMigrationDone = false,
                localTools = DefaultAssistant.defaults().localTools - LocalToolOption.AgentTeam,
            )
            val migrated = Settings(assistants = listOf(legacyClosed)).normalized(false).assistants.single()
            assertTrue(LocalToolOption.AgentTeam in migrated.localTools)
            assertTrue(migrated.agentTeamDefaultMigrationDone)

            val userClosed = migrated.copy(localTools = migrated.localTools - LocalToolOption.AgentTeam)
            val normalizedAgain = Settings(assistants = listOf(userClosed)).normalized(false).assistants.single()
            assertFalse(LocalToolOption.AgentTeam in normalizedAgain.localTools)
            assertTrue(normalizedAgain.agentTeamDefaultMigrationDone)

            val startupAgain = DefaultAssistant.applyFixed(normalizedAgain, null)
            assertFalse(LocalToolOption.AgentTeam in startupAgain.localTools)
            assertTrue(startupAgain.agentTeamDefaultMigrationDone)
        } finally {
            DefaultAssistant.assetsReady = previousAssetsReady
        }
    }

    @Test
    fun `legacy assistant json without agent team migration field decodes false and migrates`() {
        val encoded = JsonInstant.encodeToJsonElement(Assistant.serializer(), DefaultAssistant.defaults()).jsonObject
        assertTrue(encoded.containsKey("agentTeamDefaultMigrationDone"))
        val legacyJson = JsonObject(encoded - "agentTeamDefaultMigrationDone")
        val decoded = JsonInstant.decodeFromJsonElement(Assistant.serializer(), legacyJson)
        assertFalse(decoded.agentTeamDefaultMigrationDone)
        assertTrue(LocalToolOption.AgentTeam in decoded.localTools)

        val legacyClosed = decoded.copy(localTools = decoded.localTools - LocalToolOption.AgentTeam)
        val migrated = DefaultAssistant.applyFixed(legacyClosed, null)
        assertTrue(LocalToolOption.AgentTeam in migrated.localTools)
        assertTrue(migrated.agentTeamDefaultMigrationDone)
    }

    @Test
    fun `agent team migration does not affect other built-in assistants`() {
        val other = Assistant(
            id = Uuid.random(),
            name = "Other built-in",
            isBuiltIn = true,
            agentTeamDefaultMigrationDone = false,
            localTools = listOf(LocalToolOption.TimeInfo),
        )
        val applied = DefaultAssistant.applyFixed(other, null)
        assertFalse(LocalToolOption.AgentTeam in applied.localTools)
        assertFalse(applied.agentTeamDefaultMigrationDone)
    }
}
