package me.rerere.rikkahub.ui.pages.setting

import kotlinx.serialization.json.Json
import me.rerere.ai.provider.Modality
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderBackend
import me.rerere.ai.provider.ProviderKeyEntry
import me.rerere.ai.provider.ProviderProtocol
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.ui.components.ai.showsChatMetadataTags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class SettingProviderDetailPageTest {
    @Test
    fun `input modalities always include audio while output modalities exclude it`() {
        val providers = listOf(
            ProviderSetting.OpenAI(),
            ProviderSetting.OpenAI(backend = ProviderBackend.LOCAL_LLAMA_CPP),
            ProviderSetting.OpenAI(
                keyEntries = listOf(
                    ProviderKeyEntry(
                        key = "sk-ant-only",
                        protocol = ProviderProtocol.ANTHROPIC,
                        enabled = true,
                    ),
                    ProviderKeyEntry(
                        key = "sk-disabled-chat",
                        protocol = ProviderProtocol.OPENAI_CHAT,
                        enabled = false,
                    ),
                ),
            ),
            ProviderSetting.Claude(),
            ProviderSetting.Google(),
            ProviderSetting.ChatGPT(),
            ProviderSetting.Grok(),
        )
        providers.forEach { provider ->
            assertEquals(
                listOf(Modality.TEXT, Modality.IMAGE, Modality.AUDIO),
                selectableModelInputModalities(provider),
            )
        }
        assertEquals(listOf(Modality.TEXT, Modality.IMAGE), selectableModelOutputModalities)
        assertFalse(Modality.AUDIO in selectableModelOutputModalities)
    }

    @Test
    fun `toggling input audio keeps audio in model input modalities`() {
        val enabled = toggleModelInputModality(listOf(Modality.TEXT), Modality.AUDIO, true)
        assertEquals(listOf(Modality.TEXT, Modality.AUDIO), enabled)

        val model = Model(modelId = "claude-custom", inputModalities = enabled)
        assertEquals(listOf(Modality.TEXT, Modality.AUDIO), model.inputModalities)
        val decoded = Json.decodeFromString<Model>(Json.encodeToString(model))
        assertEquals(listOf(Modality.TEXT, Modality.AUDIO), decoded.inputModalities)

        assertEquals(
            listOf(Modality.TEXT, Modality.IMAGE, Modality.AUDIO),
            toggleModelInputModality(listOf(Modality.TEXT, Modality.AUDIO), Modality.IMAGE, true),
        )
        assertEquals(
            listOf(Modality.TEXT),
            toggleModelInputModality(listOf(Modality.TEXT, Modality.AUDIO), Modality.AUDIO, false),
        )
    }

    @Test
    fun `toggling output modalities never adds audio`() {
        assertTrue(Modality.IMAGE in toggleModelOutputModality(listOf(Modality.TEXT), Modality.IMAGE, true))
        assertEquals(
            listOf(Modality.TEXT),
            toggleModelOutputModality(listOf(Modality.TEXT), Modality.AUDIO, true),
        )
        assertEquals(
            listOf(Modality.TEXT),
            toggleModelOutputModality(listOf(Modality.TEXT, Modality.AUDIO), Modality.IMAGE, false),
        )
    }

    @Test
    fun `custom model compaction threshold accepts positive integer tokens only`() {
        assertEquals(272_000, parsePositiveCompactionThreshold("272000"))
        assertEquals(null, parsePositiveCompactionThreshold(""))
        assertEquals(null, parsePositiveCompactionThreshold("0"))
        assertEquals(null, parsePositiveCompactionThreshold("-1"))
        assertEquals(null, parsePositiveCompactionThreshold("999999999999999999999"))
    }

    @Test
    fun `pricing editor is shown for chat and embedding models only`() {
        assertEquals(true, Model(type = ModelType.CHAT).showsModelPricingSettings())
        assertEquals(true, Model(type = ModelType.EMBEDDING).showsModelPricingSettings())
        assertEquals(false, Model(type = ModelType.IMAGE).showsModelPricingSettings())
    }

    @Test
    fun `new chat models receive the mobile defaults while non chat models stay unchanged`() {
        val modelId = Uuid.random()
        val chat = Model(
            modelId = "custom-chat",
            displayName = "Custom Chat",
            id = modelId,
            inputModalities = listOf(Modality.TEXT),
            outputModalities = listOf(Modality.IMAGE),
            abilities = emptyList(),
            contextLength = 32_000,
        ).withNewChatModelDefaults()

        assertEquals("custom-chat", chat.modelId)
        assertEquals("Custom Chat", chat.displayName)
        assertEquals(modelId, chat.id)
        assertEquals(listOf(Modality.TEXT, Modality.IMAGE), chat.inputModalities)
        assertEquals(listOf(Modality.TEXT), chat.outputModalities)
        assertEquals(listOf(ModelAbility.TOOL, ModelAbility.REASONING), chat.abilities)
        assertEquals(1_000_000, chat.contextLength)

        val embedding = Model(
            modelId = "text-embedding-3-small",
            type = ModelType.EMBEDDING,
            inputModalities = listOf(Modality.TEXT),
            outputModalities = listOf(Modality.TEXT),
            abilities = listOf(ModelAbility.TOOL),
            contextLength = 8_192,
        )
        assertEquals(embedding, embedding.withNewChatModelDefaults())
    }

    @Test
    fun `new model type switch applies chat defaults only when targeting chat and editing preserves values`() {
        val existing = Model(
            modelId = "existing-chat",
            type = ModelType.CHAT,
            inputModalities = listOf(Modality.TEXT, Modality.AUDIO),
            outputModalities = listOf(Modality.TEXT),
            abilities = listOf(ModelAbility.TOOL),
            contextLength = 128_000,
        )
        val editedToImage = existing.withSelectedModelType(ModelType.IMAGE, isEdit = true)
        assertEquals(existing.copy(type = ModelType.IMAGE), editedToImage)
        assertEquals(existing, editedToImage.withSelectedModelType(ModelType.CHAT, isEdit = true))

        val newImage = Model(
            type = ModelType.IMAGE,
            inputModalities = listOf(Modality.TEXT),
            outputModalities = listOf(Modality.TEXT),
            abilities = emptyList(),
            contextLength = 8_192,
        )
        assertEquals(newImage, newImage.withSelectedModelType(ModelType.IMAGE, isEdit = false))
        val newChat = newImage.withSelectedModelType(ModelType.CHAT, isEdit = false)
        assertEquals(ModelType.CHAT, newChat.type)
        assertEquals(listOf(Modality.TEXT, Modality.IMAGE), newChat.inputModalities)
        assertEquals(listOf(Modality.TEXT), newChat.outputModalities)
        assertEquals(listOf(ModelAbility.TOOL, ModelAbility.REASONING), newChat.abilities)
        assertEquals(1_000_000, newChat.contextLength)
    }

    @Test
    fun `configured models are grouped by chat image embedding while preserving original order`() {
        val chatA = Model(modelId = "chat-a", type = ModelType.CHAT)
        val imageA = Model(modelId = "image-a", type = ModelType.IMAGE)
        val embeddingA = Model(modelId = "embedding-a", type = ModelType.EMBEDDING)
        val chatB = Model(modelId = "chat-b", type = ModelType.CHAT)
        val imageB = Model(modelId = "image-b", type = ModelType.IMAGE)

        val groups = groupProviderModelsByType(
            listOf(imageA, chatA, embeddingA, chatB, imageB)
        )

        assertEquals(
            listOf(ModelType.CHAT, ModelType.IMAGE, ModelType.EMBEDDING),
            groups.map { it.type },
        )
        assertEquals(listOf("chat-a", "chat-b"), groups[0].models.map { it.modelId })
        assertEquals(listOf("image-a", "image-b"), groups[1].models.map { it.modelId })
        assertEquals(listOf("embedding-a"), groups[2].models.map { it.modelId })

        assertEquals(
            listOf(ModelType.CHAT),
            groupProviderModelsByType(listOf(chatA)).map { it.type },
        )
        assertTrue(groupProviderModelsByType(emptyList()).isEmpty())
    }

    @Test
    fun `grouped drag maps model keys to original indices and only permits same type`() {
        val chatA = Model(id = Uuid.random(), modelId = "chat-a", type = ModelType.CHAT)
        val imageA = Model(id = Uuid.random(), modelId = "image-a", type = ModelType.IMAGE)
        val embeddingA = Model(id = Uuid.random(), modelId = "embedding-a", type = ModelType.EMBEDDING)
        val chatB = Model(id = Uuid.random(), modelId = "chat-b", type = ModelType.CHAT)
        val chatC = Model(id = Uuid.random(), modelId = "chat-c", type = ModelType.CHAT)
        val models = listOf(imageA, chatA, embeddingA, chatB, chatC)

        val forward = resolveProviderModelReorder(
            models = models,
            fromKey = providerModelReorderKey(chatA),
            toKey = providerModelReorderKey(chatC),
        )
        assertEquals(ProviderModelReorder(fromIndex = 1, toIndex = 4), forward)

        val moved = models.toMutableList().apply {
            add(forward!!.toIndex, removeAt(forward.fromIndex))
        }
        assertEquals(
            listOf("chat-b", "chat-c", "chat-a"),
            groupProviderModelsByType(moved).single { it.type == ModelType.CHAT }.models.map { it.modelId },
        )

        assertEquals(
            ProviderModelReorder(fromIndex = 4, toIndex = 1),
            resolveProviderModelReorder(
                models = models,
                fromKey = providerModelReorderKey(chatC),
                toKey = providerModelReorderKey(chatA),
            ),
        )
        assertNull(
            resolveProviderModelReorder(
                models = models,
                fromKey = providerModelReorderKey(chatA),
                toKey = providerModelReorderKey(imageA),
            )
        )
        assertNull(
            resolveProviderModelReorder(
                models = models,
                fromKey = "group:CHAT",
                toKey = providerModelReorderKey(chatA),
            )
        )
        assertNull(
            resolveProviderModelReorder(
                models = models,
                fromKey = providerModelReorderKey(chatA),
                toKey = providerModelReorderKey(chatA),
            )
        )
    }

    @Test
    fun `chat metadata tags are reserved for chat models`() {
        assertTrue(Model(type = ModelType.CHAT).showsChatMetadataTags())
        assertFalse(Model(type = ModelType.IMAGE).showsChatMetadataTags())
        assertFalse(Model(type = ModelType.EMBEDDING).showsChatMetadataTags())
    }
}
