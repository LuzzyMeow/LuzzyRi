package me.rerere.rikkahub.ui.pages.mediacreation

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import me.rerere.mediagen.model.MediaGenerationModel
import me.rerere.mediagen.model.MediaKind
import me.rerere.mediagen.provider.MediaGenerationProviderSetting
import me.rerere.mediagen.provider.capabilities
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.model.MediaCreationDraft
import me.rerere.rikkahub.data.model.MediaCreationOutput
import me.rerere.rikkahub.data.model.MediaCreationRecord
import me.rerere.rikkahub.data.model.MediaCreationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant
import kotlin.uuid.Uuid

@RunWith(AndroidJUnit4::class)
class ImageStudioScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val model = MediaGenerationModel(
        modelId = "gpt-image-test",
        kind = MediaKind.IMAGE,
        displayName = "GPT Image Test",
    )
    private val provider = MediaGenerationProviderSetting.OpenAI(
        apiKey = "key",
        models = listOf(model),
    )
    private val option = ImageStudioModelOption(
        provider = provider,
        model = model,
        capabilities = requireNotNull(provider.capabilities(MediaKind.IMAGE)),
    )
    private val sessionId = Uuid.random()

    private fun baseState(
        prompt: String = "",
        selected: ImageStudioModelOption? = option,
        mode: ImageStudioMode = ImageStudioMode.TEXT_TO_IMAGE,
        records: List<MediaCreationRecord> = emptyList(),
        focusedRecordId: Uuid? = null,
    ) = ImageStudioUiState(
        isLoading = false,
        sessionId = sessionId,
        draft = MediaCreationDraft(prompt = prompt),
        models = listOf(option),
        selectedModel = selected,
        records = records,
        focusedRecordId = focusedRecordId,
        mode = mode,
    )

    @Test
    fun promptLightingAndModelSelectionAreInteractive() {
        var selectedOption: ImageStudioModelOption? = null
        var latestState = baseState(selected = null)

        composeRule.setContent {
            var studioState by remember { mutableStateOf(baseState(selected = null)) }
            latestState = studioState
            MaterialTheme {
                ImageStudioScreen(
                    state = studioState,
                    actions = ImageStudioActions(
                        onPromptChange = { value ->
                            studioState = studioState.copy(draft = studioState.draft.copy(prompt = value))
                        },
                        onToggleLighting = {
                            studioState = studioState.copy(
                                draft = studioState.draft.copy(
                                    prompt = ImagePromptEnhancer.toggleLighting(studioState.draft.prompt)
                                )
                            )
                        },
                        onSelectModel = { value ->
                            selectedOption = value
                            studioState = studioState.copy(
                                selectedModel = value,
                                draft = studioState.draft.copy(modelId = value.model.id),
                            )
                        },
                    ),
                    snackbarHostState = remember { SnackbarHostState() },
                    resolveFile = { File(it) },
                )
            }
        }

        composeRule.onNodeWithTag("image_studio_prompt").performTextInput("Rainy street")
        composeRule.onNodeWithTag("image_studio_lighting_chip").performScrollTo().performClick()
        composeRule.onNodeWithText("筒灯").assertExists()
        composeRule.onNodeWithTag("image_studio_model_selector").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("GPT Image Test").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onAllNodesWithText("GPT Image Test")[0].performClick()
        composeRule.runOnIdle {
            assertEquals("gpt-image-test", selectedOption?.model?.modelId)
            assertTrue(latestState.draft.prompt.contains("筒灯"))
        }
        composeRule.onNodeWithText("GPT Image Test").assertExists()
        composeRule.onNodeWithTag("image_studio_lighting_chip").performScrollTo().performClick()
        composeRule.runOnIdle {
            assertFalse(latestState.draft.prompt.contains("筒灯"))
            assertTrue(latestState.draft.prompt.contains("Rainy street"))
        }
    }

    @Test
    fun editModeRequiresReferenceAndGeneratingShowsCancel() {
        var pickedReference = false
        var cancelRequested = false
        var replaceState: ((ImageStudioUiState) -> ImageStudioUiState) -> Unit = {}
        val running = MediaCreationRecord(
            sessionId = sessionId,
            providerId = provider.id,
            providerName = provider.name,
            modelId = model.modelId,
            kind = MediaKind.IMAGE,
            prompt = "Edit this image",
            status = MediaCreationStatus.RUNNING,
            createAt = Instant.now(),
        )

        composeRule.setContent {
            var studioState by remember {
                mutableStateOf(
                    baseState(
                        prompt = "Edit this image",
                        mode = ImageStudioMode.IMAGE_EDIT,
                    )
                )
            }
            replaceState = { transform -> studioState = transform(studioState) }
            MaterialTheme {
                ImageStudioScreen(
                    state = studioState,
                    actions = ImageStudioActions(
                        onPickReference = { pickedReference = true },
                        onCancel = { cancelRequested = true },
                    ),
                    snackbarHostState = remember { SnackbarHostState() },
                    resolveFile = { File(it) },
                )
            }
        }

        composeRule.onNodeWithTag("image_studio_generate").assertIsNotEnabled()
        composeRule.onNodeWithTag("image_studio_pick_reference").performClick()
        composeRule.runOnIdle { assertTrue(pickedReference) }

        composeRule.runOnIdle {
            replaceState { current ->
                current.copy(
                    records = listOf(running),
                    focusedRecordId = running.id,
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("image_studio_cancel").assertExists().performClick()
        composeRule.onNodeWithTag("image_studio_cancel_stage").assertExists()
        composeRule.runOnIdle { assertTrue(cancelRequested) }
    }

    @Test
    fun missingModelsShowsSetupStateAndDisablesGeneration() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext

        composeRule.setContent {
            var studioState by remember {
                mutableStateOf(
                    baseState(selected = null).copy(models = emptyList())
                )
            }
            MaterialTheme {
                ImageStudioScreen(
                    state = studioState,
                    actions = ImageStudioActions(),
                    snackbarHostState = remember { SnackbarHostState() },
                    resolveFile = { File(it) },
                )
            }
        }

        composeRule.onNodeWithText(context.getString(R.string.image_studio_setup_title)).assertExists()
        composeRule.onNodeWithTag("image_studio_generate").assertIsNotEnabled()
    }

    @Test
    fun resultActionsPreviewAndOverviewAreInteractive() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val imageFile = File(context.cacheDir, "image-studio-ui-test.png")
        Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).apply {
            eraseColor(android.graphics.Color.DKGRAY)
            imageFile.outputStream().use { compress(Bitmap.CompressFormat.PNG, 100, it) }
            recycle()
        }
        val prompt = "Studio test prompt"
        val success = MediaCreationRecord(
            sessionId = sessionId,
            providerId = provider.id,
            providerName = provider.name,
            modelId = model.modelId,
            kind = MediaKind.IMAGE,
            prompt = prompt,
            status = MediaCreationStatus.SUCCEEDED,
            outputs = listOf(
                MediaCreationOutput(
                    path = imageFile.name,
                    mimeType = "image/png",
                    width = 2,
                    height = 2,
                )
            ),
            createAt = Instant.now(),
        )
        var saved: Uuid? = null
        var shared: Uuid? = null
        var referenced: Pair<Uuid, Int>? = null
        var overviewSelected: Pair<Uuid, Int>? = null

        composeRule.setContent {
            MaterialTheme {
                ImageStudioScreen(
                    state = baseState(
                        prompt = prompt,
                        records = listOf(success),
                        focusedRecordId = success.id,
                    ),
                    actions = ImageStudioActions(
                        onSave = { record, _ -> saved = record.id },
                        onShare = { record, _ -> shared = record.id },
                        onUseAsReference = { record, index -> referenced = record.id to index },
                        onSelectArtwork = { recordId, index -> overviewSelected = recordId to index },
                    ),
                    snackbarHostState = remember { SnackbarHostState() },
                    resolveFile = { name -> File(context.cacheDir, name) },
                )
            }
        }

        composeRule.onNodeWithTag("image_studio_save").assertExists().performScrollTo().performClick()
        composeRule.onNodeWithTag("image_studio_share").assertExists().performScrollTo().performClick()
        composeRule.onNodeWithTag("image_studio_use_reference").assertExists().performScrollTo().performClick()
        composeRule.runOnIdle {
            assertEquals(success.id, saved)
            assertEquals(success.id, shared)
            assertEquals(success.id to 0, referenced)
        }

        composeRule.onNodeWithTag("image_studio_open_preview").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(prompt).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule
            .onNodeWithContentDescription(context.getString(R.string.image_studio_close_preview))
            .performClick()
        composeRule.waitForIdle()

        composeRule
            .onNodeWithContentDescription(context.getString(R.string.image_studio_view_all))
            .performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule
                .onAllNodesWithText(context.getString(R.string.image_studio_overview_title))
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        composeRule
            .onNodeWithTag("image_studio_overview_${success.id}_0")
            .performScrollTo()
            .performClick()
        composeRule.runOnIdle {
            assertEquals(success.id to 0, overviewSelected)
        }
    }
}
