package me.rerere.rikkahub.ui.pages.mediacreation

import me.rerere.mediagen.model.MediaGenerationModel
import me.rerere.mediagen.model.MediaKind
import me.rerere.mediagen.provider.MediaGenerationCapabilities
import me.rerere.mediagen.provider.MediaGenerationParameter
import me.rerere.mediagen.provider.MediaGenerationProviderSetting
import me.rerere.mediagen.provider.capabilities
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.MediaCreationAsset
import me.rerere.rikkahub.data.model.MediaCreationDraft
import me.rerere.rikkahub.data.model.MediaCreationOutput
import me.rerere.rikkahub.data.model.MediaCreationParams
import me.rerere.rikkahub.data.model.MediaCreationRecord
import me.rerere.rikkahub.data.model.MediaCreationStatus
import me.rerere.rikkahub.data.model.supportedBy
import kotlin.uuid.Uuid

enum class ImageStudioMode {
    TEXT_TO_IMAGE,
    IMAGE_EDIT,
}

data class ImageStudioModelOption(
    val provider: MediaGenerationProviderSetting,
    val model: MediaGenerationModel,
    val capabilities: MediaGenerationCapabilities,
) {
    val displayName: String
        get() = model.displayName.trim().ifEmpty { model.modelId }

    val providerLabel: String
        get() = provider.name.ifBlank { provider.baseUrl }

    val supportsReference: Boolean
        get() = capabilities.imageRoles.isNotEmpty()

    val supportsAspectRatio: Boolean
        get() = MediaGenerationParameter.ASPECT_RATIO in capabilities.parameters

    val supportsResolution: Boolean
        get() = MediaGenerationParameter.RESOLUTION in capabilities.parameters

    val supportsCount: Boolean
        get() = MediaGenerationParameter.COUNT in capabilities.parameters

    val supportsServerPromptEnhancement: Boolean
        get() = MediaGenerationParameter.PROMPT_ENHANCEMENT in capabilities.parameters
}

data class ImageStudioArtwork(
    val record: MediaCreationRecord,
    val outputIndex: Int,
    val output: MediaCreationOutput,
) {
    val key: String
        get() = "${record.id}:$outputIndex"
}

object ImageStudioModelCatalog {
    fun configuredImageModels(settings: Settings): List<ImageStudioModelOption> =
        settings.mediaGenerationProviders.flatMap { provider ->
            val capabilities = provider.capabilities(MediaKind.IMAGE) ?: return@flatMap emptyList()
            if (!isConfigured(provider)) return@flatMap emptyList()
            provider.models
                .filter { it.kind == MediaKind.IMAGE && it.modelId.isNotBlank() }
                .map { model -> ImageStudioModelOption(provider, model, capabilities) }
        }

    fun reconcileDraft(
        draft: MediaCreationDraft,
        models: List<ImageStudioModelOption>,
    ): Pair<MediaCreationDraft, ImageStudioModelOption?> {
        val selected = models.firstOrNull { it.model.id == draft.modelId } ?: models.firstOrNull()
        if (selected == null) {
            return draft.copy(modelId = null) to null
        }
        return applyModel(draft, selected) to selected
    }

    fun applyModel(
        draft: MediaCreationDraft,
        option: ImageStudioModelOption,
    ): MediaCreationDraft = draft.copy(
        modelId = option.model.id,
        params = ImageStudioParameterPolicy.sanitizeParams(option, draft.params),
        assets = draft.assets.supportedBy(option.capabilities),
    )

    private fun isConfigured(provider: MediaGenerationProviderSetting): Boolean {
        if (provider.apiKey.isBlank() || provider.baseUrl.isBlank()) return false
        if (provider is MediaGenerationProviderSetting.Aliyun) {
            val placeholder = MediaGenerationProviderSetting.Aliyun.WORKSPACE_PLACEHOLDER
            if (placeholder in provider.baseUrl && provider.workspaceId.isBlank()) return false
        }
        return true
    }
}

object ImageStudioParameterPolicy {
    private val pixelSizePattern = Regex("""(\d+)\s*[xX]\s*(\d+)""")

    fun isPixelResolution(value: String?): Boolean = value != null && pixelSizePattern.matches(value.trim())

    fun resolutionOptions(option: ImageStudioModelOption): List<String?> {
        if (!option.supportsResolution) return emptyList()
        return when (option.provider) {
            is MediaGenerationProviderSetting.OpenAI -> listOf(
                null,
                "1024x1024",
                "1536x1024",
                "1024x1536",
            )

            is MediaGenerationProviderSetting.Aliyun -> listOf(
                null,
                "1K",
                "2K",
                "1536x1024",
            )

            is MediaGenerationProviderSetting.Volcengine -> listOf(
                null,
                "1K",
                "2K",
            )

            is MediaGenerationProviderSetting.OpenRouter -> listOf(
                null,
                "2K",
                "1536x1024",
            )

            is MediaGenerationProviderSetting.ApiMart -> listOf(
                null,
                "2K",
                "1536x1024",
            )

            is MediaGenerationProviderSetting.MiniMax -> emptyList()
        }
    }

    fun aspectRatioOptions(option: ImageStudioModelOption): List<String?> {
        if (!option.supportsAspectRatio) return emptyList()
        return listOf(null, "1:1", "4:3", "3:4", "16:9", "9:16")
    }

    fun countOptions(option: ImageStudioModelOption): List<Int> {
        if (!option.supportsCount) return emptyList()
        return listOf(1, 2)
    }

    fun sanitizeParams(
        option: ImageStudioModelOption,
        params: MediaCreationParams,
    ): MediaCreationParams {
        var cleaned = params.supportedBy(option.capabilities)
        val resolutions = resolutionOptions(option)
        if (cleaned.resolution != null && resolutions.isNotEmpty() && cleaned.resolution !in resolutions) {
            cleaned = cleaned.copy(resolution = null)
        }
        val ratios = aspectRatioOptions(option)
        if (cleaned.aspectRatio != null && ratios.isNotEmpty() && cleaned.aspectRatio !in ratios) {
            cleaned = cleaned.copy(aspectRatio = null)
        }
        if (cleaned.aspectRatio != null && isPixelResolution(cleaned.resolution)) {
            cleaned = cleaned.copy(aspectRatio = null)
        }
        val counts = countOptions(option)
        if (cleaned.count != null && cleaned.count !in counts) {
            cleaned = cleaned.copy(count = null)
        }
        if (cleaned.promptEnhancement != null && !option.supportsServerPromptEnhancement) {
            cleaned = cleaned.copy(promptEnhancement = null)
        }
        return cleaned
    }

    fun selectResolution(
        option: ImageStudioModelOption,
        params: MediaCreationParams,
        resolution: String?,
    ): MediaCreationParams {
        val base = params.supportedBy(option.capabilities)
        val aspectRatio = if (isPixelResolution(resolution)) null else base.aspectRatio
        return sanitizeParams(option, base.copy(resolution = resolution, aspectRatio = aspectRatio))
    }

    fun selectAspectRatio(
        option: ImageStudioModelOption,
        params: MediaCreationParams,
        aspectRatio: String?,
    ): MediaCreationParams {
        val base = params.supportedBy(option.capabilities)
        val resolution = if (aspectRatio != null && isPixelResolution(base.resolution)) null else base.resolution
        return sanitizeParams(option, base.copy(aspectRatio = aspectRatio, resolution = resolution))
    }

    fun formatResolution(value: String): String =
        pixelSizePattern.replace(value.trim()) { match ->
            "${match.groupValues[1]} × ${match.groupValues[2]}"
        }
}

object ImageStudioRecordUtils {
    fun newestFirst(records: List<MediaCreationRecord>): List<MediaCreationRecord> =
        records.asReversed().filter { it.kind == MediaKind.IMAGE }

    fun focusedRecord(
        records: List<MediaCreationRecord>,
        focusedRecordId: Uuid?,
    ): MediaCreationRecord? =
        records.firstOrNull { it.id == focusedRecordId }
            ?: records.firstOrNull { it.status == MediaCreationStatus.SUCCEEDED && it.outputs.isNotEmpty() }
            ?: records.firstOrNull()

    fun activeRecord(records: List<MediaCreationRecord>): MediaCreationRecord? =
        records.firstOrNull { it.status.isActive }

    fun artworksNewestFirst(records: List<MediaCreationRecord>): List<ImageStudioArtwork> =
        records.flatMap { record ->
            record.outputs.mapIndexed { index, output -> ImageStudioArtwork(record, index, output) }
        }

    fun focusedOutput(
        record: MediaCreationRecord?,
        outputIndex: Int,
    ): MediaCreationOutput? =
        record?.outputs?.getOrNull(outputIndex) ?: record?.outputs?.firstOrNull()
}

object ImagePromptEnhancer {
    const val DETAIL_CLAUSE = "光影层次丰富，构图考究，材质细节清晰，画面完成度高"
    const val LIGHTING_CLAUSE = "顶部筒灯聚焦照明，柔和暖白光，主体轮廓清晰"

    fun applyDetail(prompt: String): String = appendClause(prompt, DETAIL_CLAUSE)

    fun removeDetail(prompt: String): String = removeClause(prompt, DETAIL_CLAUSE)

    fun toggleLighting(prompt: String): String =
        if (isLightingApplied(prompt)) removeClause(prompt, LIGHTING_CLAUSE) else appendClause(prompt, LIGHTING_CLAUSE)

    fun isDetailApplied(prompt: String): Boolean = prompt.contains(DETAIL_CLAUSE)

    fun isLightingApplied(prompt: String): Boolean = prompt.contains(LIGHTING_CLAUSE)

    fun appendClause(prompt: String, clause: String): String {
        val base = prompt.trimEnd()
        if (base.contains(clause)) return base
        if (base.isEmpty()) return clause
        val separator = if (base.last() in "，,。.；;！!？?") " " else "，"
        return base + separator + clause
    }

    fun removeClause(prompt: String, clause: String): String {
        if (!prompt.contains(clause)) return prompt
        val without = prompt.replace(clause, "")
        return without
            .replace("，，", "，")
            .replace("， ", "，")
            .replace(", ", ",")
            .trim()
            .trimEnd('，', ',', '；', ';', ' ')
    }
}
