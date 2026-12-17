package me.rerere.rikkahub.data.ai.tools.local

import android.util.Base64
import android.net.Uri
import androidx.core.net.toUri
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
import me.rerere.rikkahub.data.files.FileFolders
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.model.effectiveLocalTools
import java.io.File
import java.util.Locale

internal const val DRAW_IMAGE_TOOL = "draw_image"
internal const val DRAW_IMAGE_SHOW_TOOL = "draw_image_show"

internal fun buildDrawingTools(
    store: SettingsStore,
    providers: ProviderManager,
    files: FilesManager,
    ownerId: String,
) = listOf(
    buildDrawImageTool(store, providers, files, ownerId),
    buildDrawImageShowTool(store, files, ownerId),
)

private fun buildDrawImageTool(
    store: SettingsStore,
    providers: ProviderManager,
    files: FilesManager,
    ownerId: String,
) = Tool(
    name = DRAW_IMAGE_TOOL,
    description = "Generate a downloadable image in this chat using the configured image model. " +
        "Discuss the desired subject and style with the user before calling. " +
        "Generation alone does not show the image in the reply: after draw_image succeeds, call " +
        "$DRAW_IMAGE_SHOW_TOOL with the returned image_id or path to embed it in the assistant reply.",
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
        val saved = withContext(Dispatchers.IO) {
            val data = image.data.substringAfter(',')
            require(data.length <= 34_000_000 && image.mimeType in setOf("image/png", "image/jpeg", "image/webp")) {
                "The image provider returned an unsupported image format or size."
            }
            val extension = image.mimeType.substringAfter('/')
            val bytes = Base64.decode(data, Base64.DEFAULT)
            val generated = files.createChatFilesByByteArrays(
                listOf(bytes),
                displayName = "drawing.$extension",
                mimeType = image.mimeType,
            ).single()
            val fileName = Uri.parse(generated.toString()).lastPathSegment.orEmpty()
            buildJsonObject {
                put("uri", generated.toString())
                put("fileName", fileName)
                put("sizeBytes", bytes.size)
            }
        }
        val uriText = (saved["uri"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val fileName = (saved["fileName"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val sizeBytes = (saved["sizeBytes"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: 0L
        listOf(
            UIMessagePart.Text(
                buildJsonObject {
                    put("status", "ok")
                    put("image_id", fileName)
                    put("file_name", fileName)
                    put("display_name", "drawing.${image.mimeType.substringAfter('/')}")
                    put("path", uriText)
                    put("mime_type", image.mimeType)
                    put("size_bytes", sizeBytes)
                    put("displayed", false)
                    put(
                        "next_step",
                        "Call $DRAW_IMAGE_SHOW_TOOL with image=\"$fileName\" (or path=\"$uriText\") " +
                            "to embed the generated image in the final assistant reply.",
                    )
                }.toString()
            ),
        )
    },
)

private fun buildDrawImageShowTool(
    store: SettingsStore,
    files: FilesManager,
    ownerId: String,
) = Tool(
    name = DRAW_IMAGE_SHOW_TOOL,
    description = "Embed an image generated by $DRAW_IMAGE_TOOL into the assistant's visible reply. " +
        "Call this after generation when the image is ready to show. Only images created by " +
        "$DRAW_IMAGE_TOOL in this app are accepted. Provide image_id (or path) returned by $DRAW_IMAGE_TOOL, " +
        "and optionally alt_text and caption for accessibility and context.",
    parameters = {
        InputSchema.Obj(
            buildJsonObject {
                put("image", buildJsonObject {
                    put("type", "string")
                    put("description", "image_id, file name, or path returned by $DRAW_IMAGE_TOOL")
                })
                put("path", buildJsonObject {
                    put("type", "string")
                    put("description", "Optional path returned by $DRAW_IMAGE_TOOL (alias for image)")
                })
                put("alt_text", buildJsonObject {
                    put("type", "string")
                    put("description", "Optional Chinese/English accessibility description of the image")
                })
                put("caption", buildJsonObject {
                    put("type", "string")
                    put("description", "Optional short caption shown under the image")
                })
            },
            required = emptyList(),
        )
    },
    needsApproval = { false },
    execute = { input ->
        val settings = store.awaitLoaded()
        require(settings.assistants.any { it.id.toString() == ownerId && LocalToolOption.Drawing in it.effectiveLocalTools }) {
            "Drawing is disabled for this role."
        }
        val args = input.jsonObject
        val reference = (args["image"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            .ifEmpty { (args["path"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty() }
        require(reference.isNotEmpty()) { "image (or path) is required. Use the image_id returned by $DRAW_IMAGE_TOOL." }
        val altText = (args["alt_text"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val caption = (args["caption"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val resolved = withContext(Dispatchers.IO) { resolveGeneratedImage(files, reference) }
            ?: error("Generated image not found: $reference. Pass the image_id or path returned by $DRAW_IMAGE_TOOL.")
        val fileName = resolved.name
        val mime = when (fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            else -> error("Unsupported generated image format: $fileName")
        }
        require(resolved.length() in 1..MAX_DISPLAY_IMAGE_BYTES) {
            "Generated image is missing or too large to display."
        }
        val metadata = buildJsonObject {
            put("source", "draw_image")
            put("fileName", fileName)
            if (altText.isNotEmpty()) put("alt", altText)
            if (caption.isNotEmpty()) put("caption", caption)
        }
        listOf(
            UIMessagePart.Text(
                buildJsonObject {
                    put("status", "ok")
                    put("displayed", true)
                    put("image_id", fileName)
                    put("file_name", fileName)
                    put("mime_type", mime)
                    put("size_bytes", resolved.length())
                    put("note", "The image will be embedded in the assistant reply.")
                }.toString()
            ),
            UIMessagePart.Image(url = Uri.fromFile(resolved).toString(), metadata = metadata),
        )
    },
)

private const val MAX_DISPLAY_IMAGE_BYTES = 34L * 1024 * 1024

private suspend fun resolveGeneratedImage(files: FilesManager, reference: String): File? {
    val uploadDir = files.uploadDirectory()
    val entities = runCatching { files.list(FileFolders.UPLOAD) }.getOrDefault(emptyList())
    fun isAllowed(file: File): Boolean {
        if (!file.isFile || !isWithinDirectory(file, uploadDir)) return false
        if (isGeneratedImageName(file.name)) return true
        val entity = entities.firstOrNull { candidate ->
            val candidateFile = files.getFile(candidate)
            candidateFile.absolutePath == file.absolutePath ||
                candidate.relativePath.substringAfterLast('/') == file.name
        }
        return entity != null && isGeneratedImageName(entity.displayName)
    }
    val directFile = runCatching {
        when {
            reference.startsWith("file://") -> Uri.parse(reference).path?.let(::File)
            reference.startsWith("/") -> File(reference)
            else -> File(uploadDir, reference)
        }
    }.getOrNull()
    if (directFile != null && isAllowed(directFile)) {
        return directFile
    }
    val normalized = reference.trim()
    val matched = entities.firstOrNull { entity ->
        val file = files.getFile(entity)
        entity.relativePath.substringAfterLast('/') == normalized ||
            entity.displayName == normalized ||
            file.toUri().toString() == normalized
    } ?: return null
    return files.getFile(matched).takeIf(::isAllowed)
}

private fun isWithinDirectory(file: File, directory: File): Boolean =
    runCatching {
        file.canonicalFile.toPath().startsWith(directory.canonicalFile.toPath())
    }.getOrDefault(false)

private fun isGeneratedImageName(fileName: String): Boolean {
    val lower = fileName.lowercase(Locale.ROOT)
    return lower.startsWith("drawing.") &&
        lower.substringAfterLast('.', "") in setOf("png", "jpg", "jpeg", "webp", "gif")
}
