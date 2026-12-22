package me.rerere.rikkahub.data.ai.tools.local

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.provider.CustomBody
import me.rerere.ai.provider.CustomHeader
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.DefaultAssistant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class AssistantLifecycleSupportTest {
    private val chatModel = Model(modelId = "chat", displayName = "Chat", type = ModelType.CHAT)
    private val embeddingModel = Model(modelId = "embed", displayName = "Embed", type = ModelType.EMBEDDING)
    private val settings = Settings(
        providers = listOf(
            ProviderSetting.OpenAI(
                name = "test",
                models = listOf(chatModel, embeddingModel),
            ),
        ),
    )

    @Test
    fun `null arrays are rejected instead of clearing bindings`() {
        val assistant = Assistant(name = "role", enabledSkills = setOf("keep"))
        val error = runCatching {
            assistant.applyAssistantPatch(
                settings = settings,
                args = buildJsonObject { put("skills", JsonNull) },
                installedSkills = setOf("keep"),
            )
        }.exceptionOrNull()

        assertTrue(error is SelfResourceToolException)
        assertEquals("invalid_argument", (error as SelfResourceToolException).code)
    }

    @Test
    fun `sensitive custom headers and bodies are masked and masked roundtrip preserves values`() {
        val assistant = Assistant(
            name = "role",
            customHeaders = listOf(
                CustomHeader("X-Goog-Api-Key", "header-secret"),
                CustomHeader("X-Trace", "plain"),
            ),
            customBodies = listOf(
                CustomBody("api_key", JsonPrimitive("body-secret")),
                CustomBody("mode", JsonPrimitive("safe")),
            ),
        )

        val json = assistant.toFullJson(settings, includeFieldMetadata = false)
        val headers = json.getValue("custom_headers").toString()
        val bodies = json.getValue("custom_bodies").toString()
        assertFalse(headers.contains("header-secret"))
        assertFalse(bodies.contains("body-secret"))
        assertTrue(headers.contains(ASSISTANT_MASKED_SECRET))
        assertTrue(bodies.contains(ASSISTANT_MASKED_SECRET))

        val patched = assistant.applyAssistantPatch(
            settings = settings,
            args = buildJsonObject {
                put("custom_headers", json.getValue("custom_headers"))
                put("custom_bodies", json.getValue("custom_bodies"))
            },
            installedSkills = emptySet(),
        ).assistant

        assertEquals("header-secret", patched.customHeaders.first { it.name == "X-Goog-Api-Key" }.value)
        assertEquals("plain", patched.customHeaders.first { it.name == "X-Trace" }.value)
        assertEquals("body-secret", (patched.customBodies.first { it.key == "api_key" }.value as JsonPrimitive).content)
    }

    @Test
    fun `masked secret without existing value is rejected`() {
        val error = runCatching {
            Assistant(name = "role").applyAssistantPatch(
                settings = settings,
                args = buildJsonObject {
                    put(
                        "custom_headers",
                        kotlinx.serialization.json.buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("name", "Authorization")
                                    put("value", ASSISTANT_MASKED_SECRET)
                                },
                            )
                        },
                    )
                },
                installedSkills = emptySet(),
            )
        }.exceptionOrNull()

        assertEquals("invalid_argument", (error as SelfResourceToolException).code)
    }

    @Test
    fun `built-in restore keeps fixed fields and removes stale references`() {
        val preset = Uuid.random()
        val lorebook = Uuid.random()
        val current = Assistant(
            id = DefaultAssistant.id,
            name = "鹿溪",
            isBuiltIn = true,
            modeInjectionIds = setOf(preset),
            lorebookIds = setOf(lorebook),
            workspaceId = DefaultAssistant.workspaceUuid,
            enableTimeReminder = true,
            localTools = listOf(LocalToolOption.TimeInfo),
        )
        val candidate = current.copy(
            name = "被篡改",
            modeInjectionIds = setOf(Uuid.random()),
            lorebookIds = setOf(Uuid.random()),
            chatModelId = Uuid.random(),
            enabledSkills = setOf("keep", "missing"),
            mcpServers = setOf(Uuid.random()),
            enableTimeReminder = false,
            localTools = emptyList(),
        )

        val plan = planAssistantRestore(
            settings = settings,
            current = current,
            candidate = candidate,
            installedSkills = setOf("keep"),
            availableWorkspaceIds = setOf(DefaultAssistant.workspaceUuid),
        )

        assertEquals("鹿溪", plan.assistant.name)
        assertEquals(setOf(preset), plan.assistant.modeInjectionIds)
        assertEquals(setOf(lorebook), plan.assistant.lorebookIds)
        assertEquals(DefaultAssistant.workspaceUuid, plan.assistant.workspaceId)
        assertTrue(plan.assistant.enableTimeReminder)
        assertTrue(LocalToolOption.TimeInfo in plan.assistant.localTools)
        assertNull(plan.assistant.chatModelId)
        assertEquals(setOf("keep"), plan.assistant.enabledSkills)
        assertTrue(plan.assistant.mcpServers.isEmpty())
        assertTrue(plan.warnings.isNotEmpty())
    }

    @Test
    fun `custom restore keeps valid models and workspaces but drops missing ones`() {
        val workspace = Uuid.random()
        val current = Assistant(id = Uuid.random(), name = "current", memoryModeChosen = true)
        val validPlan = planAssistantRestore(
            settings = settings,
            current = current,
            candidate = current.copy(
                name = "restored",
                chatModelId = chatModel.id,
                memoryEmbeddingModelId = embeddingModel.id,
                workspaceId = workspace,
                enableTimeReminder = true,
                localTools = emptyList(),
            ),
            installedSkills = emptySet(),
            availableWorkspaceIds = setOf(workspace),
        )
        assertEquals(chatModel.id, validPlan.assistant.chatModelId)
        assertEquals(embeddingModel.id, validPlan.assistant.memoryEmbeddingModelId)
        assertEquals(workspace, validPlan.assistant.workspaceId)
        assertTrue(validPlan.assistant.enableTimeReminder)
        assertTrue(LocalToolOption.TimeInfo in validPlan.assistant.localTools)

        val missingPlan = planAssistantRestore(
            settings = settings,
            current = current,
            candidate = current.copy(
                chatModelId = Uuid.random(),
                memoryEmbeddingModelId = Uuid.random(),
                workspaceId = Uuid.random(),
            ),
            installedSkills = emptySet(),
            availableWorkspaceIds = setOf(workspace),
        )
        assertNull(missingPlan.assistant.chatModelId)
        assertNull(missingPlan.assistant.memoryEmbeddingModelId)
        assertNull(missingPlan.assistant.workspaceId)
        assertTrue(missingPlan.removedReferences.isNotEmpty())
    }

    @Test
    fun `configuration revision changes with configuration and schema carries defaults`() {
        val assistant = Assistant(name = "role")
        val first = assistantConfigRevision(assistant)
        val second = assistantConfigRevision(assistant.copy(name = "role 2"))
        assertTrue(first != second)
        assertTrue(assistantFieldSchemaJson().all { it.containsKey("default") })
        val toolOptions = assistantAllToolOptions.distinct()
        assertNotNull(toolOptions.firstOrNull { it.assistantToolKey() == "worldbook" })
        // KnowledgeBase 仅保留反序列化兼容，不再出现在可选工具目录。
        assertTrue(toolOptions.none { it.assistantToolKey() == "knowledge_base" })
        assertNotNull(toolOptions.firstOrNull { it.assistantToolKey() == "assistant_management" })
        assertTrue(InputSchema.Obj(kotlinx.serialization.json.JsonObject(emptyMap())).properties.isEmpty())
    }

    @Test
    fun `skills patch writes bound truth and defaults newly bound skills to enabled`() {
        val assistant = Assistant(
            name = "role",
            boundSkills = setOf("alpha", "beta"),
            enabledSkills = setOf("alpha"),
        )
        val outcome = assistant.applyAssistantPatch(
            settings = settings,
            args = buildJsonObject {
                put(
                    "skills",
                    buildJsonArray {
                        add(JsonPrimitive("alpha"))
                        add(JsonPrimitive("beta"))
                        add(JsonPrimitive("gamma"))
                    },
                )
            },
            installedSkills = setOf("alpha", "beta", "gamma"),
        )
        assertEquals(setOf("alpha", "beta", "gamma"), outcome.assistant.boundSkills)
        assertEquals(setOf("alpha", "gamma"), outcome.assistant.enabledSkills)
        assertTrue("skills" in outcome.changedFields)

        val unbound = outcome.assistant.applyAssistantPatch(
            settings = settings,
            args = buildJsonObject {
                put("skills", buildJsonArray { add(JsonPrimitive("beta")) })
            },
            installedSkills = setOf("alpha", "beta", "gamma"),
        )
        assertEquals(setOf("beta"), unbound.assistant.boundSkills)
        assertTrue(unbound.assistant.enabledSkills.isEmpty())
    }

    @Test
    fun `restore removes missing skills from both sets and keeps disabled bindings disabled`() {
        val current = Assistant(id = Uuid.random(), name = "current", memoryModeChosen = true)
        val plan = planAssistantRestore(
            settings = settings,
            current = current,
            candidate = current.copy(
                boundSkills = setOf("keep", "missing"),
                enabledSkills = emptySet(),
            ),
            installedSkills = setOf("keep"),
            availableWorkspaceIds = null,
        )
        assertEquals(setOf("keep"), plan.assistant.boundSkills)
        assertTrue(plan.assistant.enabledSkills.isEmpty())
        assertTrue(plan.removedReferences.any { it == "skill:missing" })
    }
}
