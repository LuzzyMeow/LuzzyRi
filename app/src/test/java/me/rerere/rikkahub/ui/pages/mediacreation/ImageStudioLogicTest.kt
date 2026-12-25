package me.rerere.rikkahub.ui.pages.mediacreation

import me.rerere.mediagen.model.MediaGenerationModel
import me.rerere.mediagen.model.MediaKind
import me.rerere.mediagen.provider.MediaGenerationProviderSetting
import me.rerere.mediagen.provider.capabilities
import me.rerere.rikkahub.data.model.MediaCreationAsset
import me.rerere.rikkahub.data.model.MediaCreationAssetType
import me.rerere.rikkahub.data.model.MediaCreationDraft
import me.rerere.rikkahub.data.model.MediaCreationOutput
import me.rerere.rikkahub.data.model.MediaCreationRecord
import me.rerere.rikkahub.data.model.MediaCreationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import kotlin.uuid.Uuid

class ImageStudioLogicTest {
    private fun record(
        prompt: String,
        status: MediaCreationStatus = MediaCreationStatus.SUCCEEDED,
        outputs: List<MediaCreationOutput> = emptyList(),
        at: Long = 1L,
        kind: MediaKind = MediaKind.IMAGE,
    ) = MediaCreationRecord(
        sessionId = Uuid.random(),
        providerId = Uuid.random(),
        providerName = "provider",
        modelId = "model",
        kind = kind,
        prompt = prompt,
        status = status,
        outputs = outputs,
        createAt = Instant.ofEpochMilli(at),
    )

    @Test
    fun `records are shown newest first and non-image records are ignored`() {
        val first = record("first", at = 1)
        val video = record("video", at = 2, kind = MediaKind.VIDEO)
        val last = record("last", at = 3)

        val ordered = ImageStudioRecordUtils.newestFirst(listOf(first, video, last))

        assertEquals(listOf(last.id, first.id), ordered.map { it.id })
    }

    @Test
    fun `focus falls back to the latest successful output then the first record`() {
        val failed = record("failed", status = MediaCreationStatus.FAILED, at = 3)
        val success = record(
            "success",
            outputs = listOf(MediaCreationOutput("a.png", "image/png")),
            at = 2,
        )
        val newFailed = record("new failed", status = MediaCreationStatus.FAILED, at = 4)
        val records = listOf(newFailed, failed, success)

        assertEquals(success.id, ImageStudioRecordUtils.focusedRecord(records, null)?.id)
        assertEquals(failed.id, ImageStudioRecordUtils.focusedRecord(records, failed.id)?.id)
        assertNull(ImageStudioRecordUtils.focusedRecord(emptyList(), null))
    }

    @Test
    fun `artworks preserve every output from a multi-image record`() {
        val multi = record(
            "two",
            outputs = listOf(
                MediaCreationOutput("a.png", "image/png", width = 1024, height = 1024),
                MediaCreationOutput("b.png", "image/png", width = 1024, height = 1024),
            ),
        )

        val artworks = ImageStudioRecordUtils.artworksNewestFirst(listOf(multi))

        assertEquals(listOf(0, 1), artworks.map { it.outputIndex })
        assertEquals(listOf("a.png", "b.png"), artworks.map { it.output.path })
        assertEquals(artworks[1].output, ImageStudioRecordUtils.focusedOutput(multi, 1))
        assertEquals(artworks[0].output, ImageStudioRecordUtils.focusedOutput(multi, 99))
    }

    @Test
    fun `lighting and detail presets append and remove only their own clause`() {
        val original = "雨夜街角，电影感构图"
        val enhanced = ImagePromptEnhancer.applyDetail(original)
        assertTrue(ImagePromptEnhancer.isDetailApplied(enhanced))
        assertTrue(enhanced.startsWith(original))
        assertEquals(enhanced, ImagePromptEnhancer.applyDetail(enhanced))

        val edited = "$enhanced，保留手写补充"
        val removed = ImagePromptEnhancer.removeDetail(edited)
        assertEquals("$original，保留手写补充", removed)

        val lit = ImagePromptEnhancer.toggleLighting(original)
        assertTrue(ImagePromptEnhancer.isLightingApplied(lit))
        assertTrue(lit.contains(ImagePromptEnhancer.LIGHTING_CLAUSE))
        val unlit = ImagePromptEnhancer.toggleLighting(lit)
        assertFalse(ImagePromptEnhancer.isLightingApplied(unlit))
        assertEquals(original, unlit)
    }

    @Test
    fun `prompt enhancer starts cleanly on blank prompts and handles punctuation`() {
        assertEquals(ImagePromptEnhancer.DETAIL_CLAUSE, ImagePromptEnhancer.applyDetail("   "))
        assertEquals(
            "一只猫。 ${ImagePromptEnhancer.DETAIL_CLAUSE}",
            ImagePromptEnhancer.applyDetail("一只猫。"),
        )
        assertEquals(
            "一只猫",
            ImagePromptEnhancer.removeDetail("一只猫，${ImagePromptEnhancer.DETAIL_CLAUSE}，"),
        )
    }

    @Test
    fun `blocking reasons drive capability and reference gating`() {
        val provider = MediaGenerationProviderSetting.ApiMart(
            apiKey = "key",
            models = listOf(MediaGenerationModel("image", MediaKind.IMAGE)),
        )
        val option = ImageStudioModelOption(
            provider = provider,
            model = provider.models.single(),
            capabilities = requireNotNull(provider.capabilities(MediaKind.IMAGE)),
        )
        val base = ImageStudioUiState(
            isLoading = false,
            sessionId = Uuid.random(),
            selectedModel = option,
            draft = MediaCreationDraft(prompt = "cat"),
        )

        assertTrue(base.canGenerate)
        assertEquals(
            ImageStudioBlockingReason.NO_MODEL,
            base.copy(selectedModel = null).blockingReason,
        )
        assertEquals(
            ImageStudioBlockingReason.MISSING_PROMPT,
            base.copy(draft = base.draft.copy(prompt = "   ")).blockingReason,
        )
        val editWithoutReference = base.copy(mode = ImageStudioMode.IMAGE_EDIT)
        assertEquals(ImageStudioBlockingReason.MISSING_REFERENCE, editWithoutReference.blockingReason)

        val withReference = editWithoutReference.copy(
            draft = editWithoutReference.draft.copy(
                assets = listOf(
                    MediaCreationAsset(
                        path = "media_creation/session/draft/ref.png",
                        type = MediaCreationAssetType.IMAGE,
                    )
                )
            )
        )
        assertTrue(withReference.canGenerate)
    }
}
