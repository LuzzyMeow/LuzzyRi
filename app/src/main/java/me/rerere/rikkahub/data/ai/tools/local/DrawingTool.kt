package me.rerere.rikkahub.data.ai.tools.local

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.ImageGenerationParams
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.model.effectiveLocalTools

internal const val DRAW_IMAGE_TOOL = "draw_image"

internal fun buildDrawingTool(
    store: SettingsStore,
    providers: ProviderManager,
    files: FilesManager,
    ownerId: String,
) = Tool(
    name = DRAW_IMAGE_TOOL,
    description = "Generate a downloadable image in this chat using the configured image model. Discuss the desired subject and style with the user before calling.",
    parameters = {
        InputSchema.Obj(buildJsonObject {
            put("prompt", buildJsonObject { put("type", "string"); put("description", "Description of the agreed image") })
        }, listOf("prompt"))
    },
    needsApproval = { true },
    execute = { input ->
        val settings = store.awaitLoaded()
        require(settings.assistants.any { it.id.toString() == ownerId && LocalToolOption.Drawing in it.effectiveLocalTools }) {
            "Drawing is disabled for this role."
        }
        val prompt = (input.jsonObject["prompt"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        require(prompt.length in 1..8000) { "Provide a drawing prompt of 1–8000 characters." }
        val (provider, model) = settings.providers.filter { it.enabled }.filterIsInstance<ProviderSetting.OpenAI>()
            .asSequence().flatMap { provider -> provider.models.asSequence().map { provider to it } }
            .firstOrNull { (_, model) -> model.id == settings.imageGenerationModelId && model.type == ModelType.IMAGE }
            ?: error("Select an OpenAI-compatible image model in Default models first.")
        val image = providers.getProviderByType(provider).generateImage(provider, ImageGenerationParams(
            model = model, prompt = prompt, partialImages = 0,
            customHeaders = model.customHeaders, customBody = model.customBodies,
        )).firstOrNull { !it.partial } ?: error("The image provider returned no image.")
        val uri = withContext(Dispatchers.IO) {
            val data = image.data.substringAfter(',')
            require(data.length <= 34_000_000 && image.mimeType in setOf("image/png", "image/jpeg", "image/webp")) {
                "The image provider returned an unsupported image format or size."
            }
            val extension = image.mimeType.substringAfter('/')
            files.createChatFilesByByteArrays(listOf(Base64.decode(data, Base64.DEFAULT)),
                displayName = "drawing.$extension", mimeType = image.mimeType).single().toString()
        }
        listOf(UIMessagePart.Text("Image generated and attached to the chat."), UIMessagePart.Image(uri))
    },
)
