package me.rerere.rikkahub.ui.pages.mediacreation

import me.rerere.mediagen.model.MediaGenerationModel
import me.rerere.mediagen.model.MediaKind
import me.rerere.mediagen.provider.MediaGenerationProviderSetting
import me.rerere.mediagen.provider.capabilities
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.MediaCreationDraft
import me.rerere.rikkahub.data.model.MediaCreationParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageStudioModelsTest {
    private val openAiProvider = MediaGenerationProviderSetting.OpenAI(
        apiKey = "key",
        models = listOf(
            MediaGenerationModel(modelId = "gpt-image-test", kind = MediaKind.IMAGE, displayName = "GPT Image Test"),
            MediaGenerationModel(modelId = "gpt-video-test", kind = MediaKind.VIDEO),
        ),
    )
    private val apimartProvider = MediaGenerationProviderSetting.ApiMart(
        apiKey = "key",
        models = listOf(
            MediaGenerationModel(modelId = "apimart-image", kind = MediaKind.IMAGE, displayName = "APIMart Image"),
        ),
    )
    private val volcengineProvider = MediaGenerationProviderSetting.Volcengine(
        apiKey = "key",
        models = listOf(
            MediaGenerationModel(modelId = "seedream-test", kind = MediaKind.IMAGE),
        ),
    )
    private val aliyunProvider = MediaGenerationProviderSetting.Aliyun(
        apiKey = "key",
        workspaceId = "workspace",
        models = listOf(
            MediaGenerationModel(modelId = "qwen-image-test", kind = MediaKind.IMAGE),
        ),
    )

    private fun option(provider: MediaGenerationProviderSetting, modelIndex: Int = 0): ImageStudioModelOption {
        val model = provider.models.filter { it.kind == MediaKind.IMAGE }[modelIndex]
        return ImageStudioModelOption(
            provider = provider,
            model = model,
            capabilities = requireNotNull(provider.capabilities(MediaKind.IMAGE)),
        )
    }

    @Test
    fun `configured image models exclude missing keys video models and incomplete workspaces`() {
        val settings = Settings(
            mediaGenerationProviders = listOf(
                openAiProvider,
                MediaGenerationProviderSetting.OpenAI(
                    apiKey = "",
                    models = listOf(MediaGenerationModel(modelId = "no-key", kind = MediaKind.IMAGE)),
                ),
                MediaGenerationProviderSetting.Aliyun(
                    apiKey = "key",
                    workspaceId = "",
                    models = listOf(MediaGenerationModel(modelId = "no-workspace", kind = MediaKind.IMAGE)),
                ),
                aliyunProvider,
                apimartProvider,
            )
        )

        val models = ImageStudioModelCatalog.configuredImageModels(settings)

        assertEquals(
            listOf("gpt-image-test", "qwen-image-test", "apimart-image"),
            models.map { it.model.modelId },
        )
        assertTrue(models.all { it.model.kind == MediaKind.IMAGE })
        assertEquals("GPT Image Test", models.first().displayName)
    }

    @Test
    fun `parameter options follow each adapter's declared capabilities`() {
        val openAi = option(openAiProvider)
        assertTrue(openAi.supportsResolution)
        assertFalse(openAi.supportsAspectRatio)
        assertFalse(openAi.supportsServerPromptEnhancement)
        assertEquals(listOf(null, "1024x1024", "1536x1024", "1024x1536"), ImageStudioParameterPolicy.resolutionOptions(openAi))
        assertTrue(ImageStudioParameterPolicy.aspectRatioOptions(openAi).isEmpty())

        val aliyun = option(aliyunProvider)
        assertTrue(aliyun.supportsServerPromptEnhancement)
        assertEquals(listOf(null, "1K", "2K", "1536x1024"), ImageStudioParameterPolicy.resolutionOptions(aliyun))
        assertTrue(ImageStudioParameterPolicy.aspectRatioOptions(aliyun).isEmpty())

        val volcengine = option(volcengineProvider)
        assertFalse(volcengine.supportsCount)
        assertTrue(ImageStudioParameterPolicy.countOptions(volcengine).isEmpty())
        assertEquals(listOf(null, "1K", "2K"), ImageStudioParameterPolicy.resolutionOptions(volcengine))

        val apimart = option(apimartProvider)
        assertTrue(apimart.supportsAspectRatio)
        assertTrue(apimart.supportsCount)
        assertEquals(listOf(1, 2), ImageStudioParameterPolicy.countOptions(apimart))
        assertEquals(listOf(null, "1:1", "4:3", "3:4", "16:9", "9:16"), ImageStudioParameterPolicy.aspectRatioOptions(apimart))
        assertEquals(listOf(null, "2K", "1536x1024"), ImageStudioParameterPolicy.resolutionOptions(apimart))
        assertEquals("1536 × 1024", ImageStudioParameterPolicy.formatResolution("1536x1024"))
        assertEquals("2K", ImageStudioParameterPolicy.formatResolution("2K"))
    }

    @Test
    fun `tier and aspect ratio can coexist while pixel size clears the ratio`() {
        val option = option(apimartProvider)
        val initial = MediaCreationParams(resolution = "2K", aspectRatio = "16:9")
        assertEquals(initial, ImageStudioParameterPolicy.sanitizeParams(option, initial))

        val pixel = ImageStudioParameterPolicy.selectResolution(option, initial, "1536x1024")
        assertEquals("1536x1024", pixel.resolution)
        assertNull(pixel.aspectRatio)

        val ratio = ImageStudioParameterPolicy.selectAspectRatio(option, pixel, "16:9")
        assertEquals("16:9", ratio.aspectRatio)
        assertNull(ratio.resolution)
    }

    @Test
    fun `switching models drops unsupported parameters and assets`() {
        val draft = MediaCreationDraft(
            prompt = "cat",
            params = MediaCreationParams(
                count = 2,
                resolution = "2K",
                aspectRatio = "16:9",
                promptEnhancement = true,
            ),
        )
        val target = option(volcengineProvider)
        val switched = ImageStudioModelCatalog.applyModel(draft, target)

        assertEquals(target.model.id, switched.modelId)
        assertNull(switched.params.count)
        assertNull(switched.params.aspectRatio)
        assertNull(switched.params.promptEnhancement)
        assertEquals("2K", switched.params.resolution)
    }

    @Test
    fun `reconcile keeps a valid draft model and falls back to the first configured one`() {
        val openAi = option(openAiProvider)
        val apimart = option(apimartProvider)
        val models = listOf(openAi, apimart)

        val kept = ImageStudioModelCatalog.reconcileDraft(
            MediaCreationDraft(modelId = apimart.model.id),
            models,
        )
        assertEquals(apimart, kept.second)
        assertEquals(apimart.model.id, kept.first.modelId)

        val fallback = ImageStudioModelCatalog.reconcileDraft(
            MediaCreationDraft(modelId = null),
            models,
        )
        assertEquals(openAi, fallback.second)
        assertEquals(openAi.model.id, fallback.first.modelId)

        val empty = ImageStudioModelCatalog.reconcileDraft(MediaCreationDraft(modelId = openAi.model.id), emptyList())
        assertNull(empty.second)
        assertNull(empty.first.modelId)
    }
}
