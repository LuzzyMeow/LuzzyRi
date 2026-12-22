package me.rerere.rikkahub.data.model

import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderSetting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class SubAgentModelCatalogTest {
    private fun uuid(value: Int): Uuid =
        Uuid.parse("00000000-0000-0000-0000-${value.toString().padStart(12, '0')}")

    private fun model(
        id: Int,
        modelId: String,
        type: ModelType = ModelType.CHAT,
        displayName: String = modelId,
    ): Model = Model(
        modelId = modelId,
        displayName = displayName,
        id = uuid(id),
        type = type,
    )

    private fun provider(
        id: Int,
        name: String,
        enabled: Boolean = true,
        models: List<Model>,
    ): ProviderSetting = ProviderSetting.OpenAI(
        id = uuid(id),
        enabled = enabled,
        name = name,
        models = models,
    )

    @Test
    fun catalogGroupsOnlyEnabledChatModelsByProvider() {
        val alphaChat1 = model(101, "alpha-chat-1")
        val alphaChat2 = model(102, "alpha-chat-2")
        val alphaImage = model(103, "alpha-image", ModelType.IMAGE)
        val alphaEmbedding = model(104, "alpha-embedding", ModelType.EMBEDDING)
        val betaChat = model(201, "beta-chat")
        val disabledChat = model(301, "disabled-chat")
        val embeddingOnly = model(401, "embedding-only", ModelType.EMBEDDING)
        val unnamedChat = model(501, "unnamed-chat")

        val catalog = buildSubAgentModelCatalog(
            listOf(
                provider(1, "Alpha", models = listOf(alphaChat1, alphaImage, alphaEmbedding, alphaChat2)),
                provider(2, "Beta", models = listOf(betaChat)),
                provider(3, "Disabled", enabled = false, models = listOf(disabledChat)),
                provider(4, "Embedding only", models = listOf(embeddingOnly)),
                provider(5, "  ", models = listOf(unnamedChat)),
            ),
            unnamedProviderLabel = "未命名供应商",
        )

        assertEquals(
            listOf(
                SubAgentModelRoute(uuid(1), alphaChat1.id),
                SubAgentModelRoute(uuid(1), alphaChat2.id),
                SubAgentModelRoute(uuid(2), betaChat.id),
                SubAgentModelRoute(uuid(5), unnamedChat.id),
            ),
            catalog.options.map { it.route },
        )
        assertEquals(listOf(uuid(1), uuid(2), uuid(5)), catalog.providers.map { it.providerId })
        assertEquals(
            listOf(
                SubAgentModelRoute(uuid(1), alphaChat1.id),
                SubAgentModelRoute(uuid(1), alphaChat2.id),
            ),
            catalog.providers[0].options.map { it.route },
        )
        assertEquals(listOf(betaChat.id), catalog.providers[1].options.map { it.route.modelId })
        assertEquals("未命名供应商", catalog.providers[2].providerName)
        assertEquals("未命名供应商", catalog.providers[2].options.single().providerName)
        assertTrue(catalog.providers.none { it.providerId == uuid(3) || it.providerId == uuid(4) })
        assertTrue(catalog.options.none { it.model.type != ModelType.CHAT })
    }

    @Test
    fun duplicateAndMissingProviderNamesProduceDistinctLabels() {
        val duplicateCatalog = buildSubAgentModelCatalog(
            listOf(
                provider(11, "Shared", models = listOf(model(1101, "model-a"))),
                provider(12, " Shared ", models = listOf(model(1201, "model-b"))),
                provider(13, "  ", models = listOf(model(1301, "model-c"))),
                provider(14, "", models = listOf(model(1401, "model-d"))),
            ),
            unnamedProviderLabel = "Unnamed",
        )

        val labels = duplicateCatalog.providers.map { it.label }
        assertEquals(4, labels.size)
        assertEquals(labels.size, labels.toSet().size)
        assertTrue(labels[0].startsWith("Shared"))
        assertTrue(labels[1].startsWith("Shared"))
        assertNotEquals(labels[0], labels[1])
        assertTrue(labels[2].startsWith("Unnamed"))
        assertTrue(labels[3].startsWith("Unnamed"))
        assertNotEquals(labels[2], labels[3])
        assertTrue(labels.all { it.isNotBlank() })
    }

    @Test
    fun filterSupportsAllSpecificMissingAndNoMatchWithoutChangingSelection() {
        val alphaChat = model(1001, "alpha-chat")
        val alphaEmbedding = model(1002, "alpha-embedding", ModelType.EMBEDDING)
        val betaChat = model(2001, "beta-chat")
        val disabledChat = model(3001, "disabled-chat")
        val catalog = buildSubAgentModelCatalog(
            listOf(
                provider(20, "Alpha", models = listOf(alphaChat, alphaEmbedding)),
                provider(21, "Beta", models = listOf(betaChat)),
                provider(22, "Disabled", enabled = false, models = listOf(disabledChat)),
                provider(23, "Embedding only", models = listOf(model(2301, "embedding-only", ModelType.EMBEDDING))),
            ),
        )

        val availableAlpha = SubAgentModelRoute(uuid(20), alphaChat.id)
        val unavailableDisabled = SubAgentModelRoute(uuid(22), disabledChat.id)
        val unavailableNonChat = SubAgentModelRoute(uuid(20), alphaEmbedding.id)
        val unavailableMissing = SubAgentModelRoute(uuid(99), uuid(9901))
        val savedSelection = linkedSetOf(availableAlpha, unavailableDisabled, unavailableNonChat, unavailableMissing)
        val originalSelection = savedSelection.toList()

        assertEquals(catalog.options, catalog.optionsFor(null))
        assertEquals(
            listOf(SubAgentModelRoute(uuid(21), betaChat.id)),
            catalog.optionsFor(uuid(21)).map { it.route },
        )
        assertTrue(catalog.optionsFor(uuid(23)).isEmpty())
        assertTrue(catalog.optionsFor(uuid(99)).isEmpty())
        assertEquals(originalSelection, savedSelection.toList())

        val unavailable = catalog.unavailableRoutes(savedSelection)
        assertEquals(listOf(unavailableDisabled, unavailableNonChat, unavailableMissing), unavailable)
        assertEquals(unavailable, catalog.unavailableRoutes(savedSelection.toSet()))

        val removedOne = savedSelection - unavailableDisabled
        assertFalse(unavailableDisabled in removedOne)
        assertEquals(listOf(unavailableNonChat, unavailableMissing), catalog.unavailableRoutes(removedOne))
        assertEquals(originalSelection, savedSelection.toList())
    }
}
