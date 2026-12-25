package me.rerere.rikkahub.data.ai.tools.local

import android.util.Base64
import android.net.Uri
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.ImageEditParams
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
internal const val MAX_REFERENCE_IMAGES = 4
internal const val DRAWING_FILE_PREFIX = "drawing_"
private const val DRAWING_OWNER_PREFIX = "drawing_owner_"
private const val MAX_REFERENCE_IMAGE_BYTES = 20L * 1024 * 1024
private val SUPPORTED_REFERENCE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp")
private val IMAGE_SIZE_REGEX = Regex("^auto$|^\\d{3,4}x\\d{3,4}$")

internal fun buildDrawingTools(
    store: SettingsStore,
    providers: ProviderManager,
    files: FilesManager,
    ownerId: String,
    conversationId: String = "",
    conversationImages: suspend () -> List<String> = { emptyList() },
    conversationReferencedImages: suspend () -> Set<String> = { emptySet() },
) = listOf(
    buildDrawImageTool(store, providers, files, ownerId, conversationId, conversationImages, conversationReferencedImages),
    buildDrawImageShowTool(store, files, ownerId, conversationId, conversationReferencedImages),
)

private fun buildDrawImageTool(
    store: SettingsStore,
    providers: ProviderManager,
    files: FilesManager,
    ownerId: String,
    conversationId: String,
    conversationImages: suspend () -> List<String>,
    conversationReferencedImages: suspend () -> Set<String>,
) = Tool(
    name = DRAW_IMAGE_TOOL,
    description = "Generate a downloadable image, or edit/reference existing images (image-to-image), " +
        "in this chat using the configured image model. " +
        "Discuss the desired subject and style with the user before calling. " +
        "For image-to-image, pass reference_images (image_id/file name/path), or reference_source=" +
        "conversation_latest_user to use images attached to the latest user message, or " +
        "reference_source=latest_generated to edit the newest image from $DRAW_IMAGE_TOOL. " +
        "Generation alone does not show the image in the reply: after draw_image succeeds, call " +
        "$DRAW_IMAGE_SHOW_TOOL with the returned image_id or path to embed it in the assistant reply.",
    parameters = {
        InputSchema.Obj(buildJsonObject {
            put("prompt", buildJsonObject { put("type", "string"); put("description", "Description of the agreed image") })
            put("size", buildJsonObject {
                put("type", "string")
                put("description", "Optional output size: auto, 1024x1024, 1536x1024, 1024x1536, etc.")
            })
            put("reference_images", buildJsonObject {
                put("type", "array")
                put("items", buildJsonObject { put("type", "string") })
                put(
                    "description",
                    "Optional reference images for image-to-image: image_id, file name, or app file path " +
                        "from uploads or generated drawings. Up to $MAX_REFERENCE_IMAGES images.",
                )
            })
            put("reference_source", buildJsonObject {
                put("type", "string")
                put(
                    "enum",
                    buildJsonArray {
                        add(JsonPrimitive("conversation_latest_user"))
                        add(JsonPrimitive("latest_generated"))
                    },
                )
                put(
                    "description",
                    "Optional automatic reference selection. conversation_latest_user uses images attached " +
                        "to the latest user message; latest_generated uses the newest image created by " +
                        "$DRAW_IMAGE_TOOL.",
                )
            })
        }, listOf("prompt"))
    },
    needsApproval = { false },
    execute = { input ->
        val settings = store.awaitLoaded()
        require(settings.assistants.any { it.id.toString() == ownerId && LocalToolOption.Drawing in it.effectiveLocalTools }) {
            "Drawing is disabled for this role."
        }
        val args = input.jsonObject
        val prompt = (args["prompt"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        require(prompt.length in 1..8000) { "Provide a drawing prompt of 1–8000 characters." }
        val size = (args["size"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty().ifBlank { "auto" }
        require(IMAGE_SIZE_REGEX.matches(size) && isValidImageSize(size)) {
            "Unsupported image size: $size. Use auto or WIDTHxHEIGHT within 256–4096."
        }
        val explicitRefs = (args["reference_images"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
            .orEmpty()
            .let { refs ->
                val alias = (args["reference_image"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                if (alias.isNotEmpty()) refs + alias else refs
            }
        val referenceSource = (args["reference_source"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        require(referenceSource.isEmpty() || referenceSource in setOf("conversation_latest_user", "latest_generated")) {
            "Unsupported reference_source: $referenceSource. Use conversation_latest_user or latest_generated."
        }
        val (provider, model) = settings.providers.filter { it.enabled }.filterIsInstance<ProviderSetting.OpenAI>()
            .asSequence().flatMap { provider -> provider.models.asSequence().map { provider to it } }
            .firstOrNull { (_, model) -> model.id == settings.imageGenerationModelId && model.type == ModelType.IMAGE }
            ?: error("Select an OpenAI-compatible image model in Default models first.")
        val referenceFiles = withContext(Dispatchers.IO) {
            resolveReferenceImages(
                files = files,
                explicitReferences = explicitRefs,
                referenceSource = referenceSource,
                conversationImages = conversationImages,
                conversationId = conversationId,
                conversationReferencedImages = conversationReferencedImages,
            )
        }
        require(referenceFiles.size <= MAX_REFERENCE_IMAGES) {
            "Too many reference images (${referenceFiles.size}); at most $MAX_REFERENCE_IMAGES are allowed."
        }
        val editParams = ImageEditParams(
            model = model,
            prompt = prompt,
            images = referenceFiles.map { it.absolutePath },
            partialImages = 0,
            size = size,
            customHeaders = model.customHeaders,
            customBody = model.customBodies,
        )
        val image = if (referenceFiles.isNotEmpty()) {
            providers.getProviderByType(provider).editImage(provider, editParams)
        } else {
            providers.getProviderByType(provider).generateImage(provider, ImageGenerationParams(
                model = model, prompt = prompt, partialImages = 0, size = size,
                customHeaders = model.customHeaders, customBody = model.customBodies,
            ))
        }.firstOrNull { !it.partial } ?: error("The image provider returned no image.")
        val saved = withContext(Dispatchers.IO) {
            val data = image.data.substringAfter(',')
            require(data.length <= 34_000_000 && image.mimeType in setOf("image/png", "image/jpeg", "image/webp")) {
                "The image provider returned an unsupported image format or size."
            }
            val extension = image.mimeType.substringAfter('/')
            val bytes = Base64.decode(data, Base64.DEFAULT)
            val displayName = drawingOwnerDisplayName(conversationId, extension)
            val generated = files.createChatFilesByByteArrays(
                listOf(bytes),
                displayName = displayName,
                mimeType = image.mimeType,
            ).single()
            Uri.parse(generated.toString()).path?.let(::File)?.let { generatedFile ->
                files.ensureManagedFile(
                    folder = FileFolders.UPLOAD,
                    file = generatedFile,
                    displayName = displayName,
                    mimeType = image.mimeType,
                )
            }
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
                    put("mode", if (referenceFiles.isEmpty()) "text_to_image" else "image_to_image")
                    put("reference_count", referenceFiles.size)
                    put("requested_size", size)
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
    conversationId: String,
    conversationReferencedImages: suspend () -> Set<String>,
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
        val referenced = runCatching { conversationReferencedImages() }.getOrDefault(emptySet())
        val resolved = withContext(Dispatchers.IO) {
            resolveGeneratedImage(files, reference, conversationId, referenced)
        }
            ?: error("Generated image not found: $reference. Pass the image_id or path returned by $DRAW_IMAGE_TOOL.")
        val mime = when (resolved.extension.lowercase(Locale.ROOT)) {
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            else -> error("Unsupported generated image format: ${resolved.name}")
        }
        require(resolved.length() in 1..MAX_DISPLAY_IMAGE_BYTES) {
            "Generated image is missing or too large to display."
        }
        val metadata = buildJsonObject {
            put("source", "draw_image")
            put("fileName", resolved.name)
            if (altText.isNotEmpty()) put("alt", altText)
            if (caption.isNotEmpty()) put("caption", caption)
        }
        listOf(
            UIMessagePart.Text(
                buildJsonObject {
                    put("status", "ok")
                    put("displayed", true)
                    put("image_id", resolved.name)
                    put("file_name", resolved.name)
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

internal fun isValidImageSize(size: String): Boolean {
    if (size == "auto") return true
    val parts = size.split('x')
    if (parts.size != 2) return false
    val width = parts[0].toIntOrNull() ?: return false
    val height = parts[1].toIntOrNull() ?: return false
    return width in 256..4096 && height in 256..4096
}

private suspend fun resolveReferenceImages(
    files: FilesManager,
    explicitReferences: List<String>,
    referenceSource: String,
    conversationImages: suspend () -> List<String>,
    conversationId: String,
    conversationReferencedImages: suspend () -> Set<String>,
): List<File> {
    val candidates = mutableListOf<String>()
    candidates += explicitReferences
    if (referenceSource == "conversation_latest_user") {
        val attached = runCatching { conversationImages() }.getOrDefault(emptyList())
        require(attached.isNotEmpty()) {
            "No images were found in the latest user message for image-to-image."
        }
        candidates += attached
    } else if (referenceSource == "latest_generated") {
        val newest = withContext(Dispatchers.IO) {
            runCatching { files.list(FileFolders.UPLOAD) }.getOrDefault(emptyList())
                .filter { isGeneratedImageNameForConversation(it.displayName, conversationId) }
                .sortedByDescending { it.createdAt }
                .firstOrNull()
                ?.let { files.getFile(it).let { file -> Uri.fromFile(file).toString() } }
        }
        require(newest != null) {
            "No previously generated image was found for image-to-image."
        }
        candidates += newest!!
    }
    if (candidates.isEmpty()) return emptyList()

    val resolved = LinkedHashMap<String, File>()
    val missing = mutableListOf<String>()
    val referenced = runCatching { conversationReferencedImages() }.getOrDefault(emptySet())
    candidates.forEach { reference ->
        val file = withContext(Dispatchers.IO) {
            resolveReferenceFile(files, reference, conversationId, referenced)
        }
        if (file == null) {
            missing += reference
        } else {
            resolved.putIfAbsent(file.canonicalPath, file)
        }
    }
    require(missing.isEmpty()) {
        "Reference image not found or not allowed: ${missing.joinToString(", ")}. " +
            "Use an image_id/file name returned by $DRAW_IMAGE_TOOL or an image uploaded in this chat."
    }
    return resolved.values.toList()
}

private suspend fun resolveReferenceFile(
    files: FilesManager,
    reference: String,
    conversationId: String,
    conversationReferencedImages: Set<String>,
): File? {
    val uploadDir = files.uploadDirectory()
    val protectedDir = uploadDir.parentFile?.resolve(FileFolders.PROTECTED_MEDIA)
    val allowedRoots = listOfNotNull(uploadDir, protectedDir)
        .map { it.canonicalFile.toPath() }

    fun isOwnedGenerated(fileName: String, file: File): Boolean {
        if (!isGeneratedImageName(fileName)) return true
        if (isGeneratedImageNameForConversation(fileName, conversationId)) return true
        return isConversationReferenced(file, conversationReferencedImages)
    }

    fun isAllowedCandidate(file: File): Boolean {
        if (!file.isFile) return false
        val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return false
        if (allowedRoots.none { canonical.toPath().startsWith(it) }) return false
        if (!isOwnedGenerated(canonical.name, canonical)) return false
        val extension = canonical.extension.lowercase(Locale.ROOT)
        return extension in SUPPORTED_REFERENCE_EXTENSIONS && canonical.length() in 1..MAX_REFERENCE_IMAGE_BYTES
    }

    val normalized = reference.trim()
    val direct = runCatching {
        when {
            normalized.startsWith("file://") -> Uri.parse(normalized).path?.let(::File)
            normalized.startsWith("/") -> File(normalized)
            normalized.contains('/') -> File(normalized)
            else -> null
        }
    }.getOrNull()
    if (direct != null && isAllowedCandidate(direct)) return direct

    val managed = (runCatching { files.list(FileFolders.UPLOAD) }.getOrDefault(emptyList()) +
        runCatching { files.list(FileFolders.PROTECTED_MEDIA) }.getOrDefault(emptyList()))
    // 直接路径也必须按托管记录的 displayName 校验归属：真实文件名是 UUID，
    // 生成类型与 conversation 的绑定记录在 managed_files.display_name 上。
    if (direct != null && direct.isFile) {
        val matching = managed.firstOrNull { entity ->
            runCatching {
                files.getFile(entity).canonicalPath == direct.canonicalPath
            }.getOrDefault(false)
        }
        if (matching != null && !isOwnedGenerated(matching.displayName, direct)) return null
    }
    managed.firstOrNull { entity ->
        entity.relativePath.substringAfterLast('/') == normalized ||
            entity.displayName == normalized ||
            runCatching { Uri.fromFile(files.getFile(entity)).toString() == normalized }.getOrDefault(false)
    }?.let { entity ->
        val file = files.getFile(entity)
        if (isAllowedCandidate(file)) return file
    }
    val directByName = allowedRoots
        .map { it.toFile().resolve(normalized) }
        .firstOrNull(::isAllowedCandidate)
    return directByName
}

private suspend fun resolveGeneratedImage(
    files: FilesManager,
    reference: String,
    conversationId: String,
    conversationReferencedImages: Set<String>,
): File? {
    val uploadDir = files.uploadDirectory()
    val entities = runCatching { files.list(FileFolders.UPLOAD) }.getOrDefault(emptyList())
    fun isAllowed(file: File): Boolean {
        if (!file.isFile || !isWithinDirectory(file, uploadDir)) return false
        if (isGeneratedImageName(file.name)) {
            return isGeneratedImageNameForConversation(file.name, conversationId) ||
                isConversationReferenced(file, conversationReferencedImages)
        }
        val entity = entities.firstOrNull { candidate ->
            val candidateFile = files.getFile(candidate)
            candidateFile.absolutePath == file.absolutePath ||
                candidate.relativePath.substringAfterLast('/') == file.name
        }
        return entity != null && isGeneratedImageName(entity.displayName) &&
            (isGeneratedImageNameForConversation(entity.displayName, conversationId) ||
                isConversationReferenced(file, conversationReferencedImages))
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

internal fun isGeneratedImageName(fileName: String): Boolean {
    val lower = fileName.lowercase(Locale.ROOT)
    return (lower.startsWith("drawing.") || lower.startsWith(DRAWING_OWNER_PREFIX)) &&
        lower.substringAfterLast('.', "") in setOf("png", "jpg", "jpeg", "webp", "gif")
}

/**
 * 新生成图的托管 displayName 绑定会话（`drawing_owner_<conversation>.ext`），真实磁盘文件仍为 UUID。
 * 旧版 `drawing.*` 没有归属，只能通过当前会话历史中已引用的 URL 兼容，不再作为新图来源。
 */
internal fun drawingOwnerToken(conversationId: String): String {
    val normalized = conversationId.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
    return normalized.ifEmpty { "unscoped" }
}

internal fun drawingOwnerDisplayName(conversationId: String, extension: String): String =
    "$DRAWING_OWNER_PREFIX${drawingOwnerToken(conversationId)}.${extension.lowercase(Locale.ROOT)}"

internal fun isGeneratedImageNameForConversation(displayName: String, conversationId: String): Boolean {
    if (!isGeneratedImageName(displayName) || conversationId.isBlank()) return false
    val lower = displayName.lowercase(Locale.ROOT)
    if (!lower.startsWith(DRAWING_OWNER_PREFIX)) return false
    val stem = lower.removePrefix(DRAWING_OWNER_PREFIX).substringBeforeLast('.')
    return stem.isNotEmpty() && stem == drawingOwnerToken(conversationId)
}

private fun isConversationReferenced(file: File, referenced: Set<String>): Boolean {
    if (referenced.isEmpty()) return false
    val uri = runCatching { Uri.fromFile(file).toString() }.getOrNull()
    return (uri != null && uri in referenced) ||
        referenced.any { item ->
            item == file.name || item.endsWith("/${file.name}") || item == file.absolutePath
        }
}
