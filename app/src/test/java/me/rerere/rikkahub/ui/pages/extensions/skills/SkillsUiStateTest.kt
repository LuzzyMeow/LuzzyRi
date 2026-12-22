package me.rerere.rikkahub.ui.pages.extensions.skills

import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.rerere.rikkahub.data.skills.SkillMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SkillsUiStateTest {
    @get:Rule
    val tempFolder = TemporaryFolder()
    private var skillDirCounter = 0

    private fun skill(name: String) =
        SkillMetadata(
            name = name,
            description = "desc-$name",
            skillDir = File(tempFolder.root, "skill-$name-${skillDirCounter++}"),
        )

    @Test
    fun `initial state without cache is Loading until the first load completes`() = runTest {
        val gate = CompletableDeferred<SkillsSnapshot>()
        val controller = SkillsStateController(
            cachedSkills = { null },
            loadSnapshot = { gate.await() },
            errorMessage = { it.message ?: "failed" },
        )
        assertEquals(SkillsUiState.Loading, controller.state.value)

        val refresh = async { controller.refresh() }
        assertEquals(SkillsUiState.Loading, controller.state.value)
        gate.complete(SkillsSnapshot(listOf(skill("alpha"))))
        refresh.await()

        val loaded = controller.state.value as SkillsUiState.Loaded
        assertEquals(listOf("alpha"), loaded.skills.map { it.name })
        assertFalse(loaded.refreshing)
    }

    @Test
    fun `cached snapshot renders Loaded immediately while background refresh updates it`() = runTest {
        val cached = listOf(skill("cached"))
        val gate = CompletableDeferred<SkillsSnapshot>()
        val controller = SkillsStateController(
            cachedSkills = { cached },
            loadSnapshot = { gate.await() },
            errorMessage = { it.message ?: "failed" },
        )
        val first = controller.state.value as SkillsUiState.Loaded
        assertEquals(listOf("cached"), first.skills.map { it.name })
        assertFalse(first.refreshing)

        val refresh = async { controller.refresh() }
        runCurrent()
        val refreshing = controller.state.value as SkillsUiState.Loaded
        assertEquals(listOf("cached"), refreshing.skills.map { it.name })
        assertTrue(refreshing.refreshing)

        val refreshedSkills = listOf(skill("cached"), skill("fresh"))
        gate.complete(SkillsSnapshot(refreshedSkills))
        refresh.await()
        val updated = controller.state.value as SkillsUiState.Loaded
        assertEquals(listOf("cached", "fresh"), updated.skills.map { it.name })
        assertFalse(updated.refreshing)
    }

    @Test
    fun `real empty skills directory ends in Loaded empty rather than Loading`() = runTest {
        val emptyDir = tempFolder.newFolder("real-empty-skills")
        assertTrue(emptyDir.isDirectory)
        assertTrue(emptyDir.listFiles().isNullOrEmpty())
        val controller = SkillsStateController(
            cachedSkills = { null },
            loadSnapshot = { SkillsSnapshot(emptyList()) },
            errorMessage = { it.message ?: "failed" },
        )
        assertTrue(controller.state.value is SkillsUiState.Loading)
        controller.refresh()
        val loaded = controller.state.value as SkillsUiState.Loaded
        assertTrue(loaded.skills.isEmpty())
        assertFalse(loaded.refreshing)
        assertNull(loaded.refreshError)
    }

    @Test
    fun `builtin extraction completion enters the loaded list once`() = runTest {
        val extracted = CompletableDeferred<List<SkillMetadata>>()
        val controller = SkillsStateController(
            cachedSkills = { null },
            loadSnapshot = { SkillsSnapshot(extracted.await()) },
            errorMessage = { it.message ?: "failed" },
        )
        val refresh = async { controller.refresh() }
        assertEquals(SkillsUiState.Loading, controller.state.value)

        extracted.complete(listOf(skill("luzzy-distill-skill")))
        refresh.await()
        val loaded = controller.state.value as SkillsUiState.Loaded
        assertEquals(listOf("luzzy-distill-skill"), loaded.skills.map { it.name })
    }

    @Test
    fun `refresh failure keeps cached list for retry and initial failure is recoverable`() = runTest {
        var fail = true
        val controller = SkillsStateController(
            cachedSkills = { listOf(skill("cached")) },
            loadSnapshot = {
                if (fail) error("disk busy")
                SkillsSnapshot(listOf(skill("cached"), skill("recovered")))
            },
            errorMessage = { it.message ?: "failed" },
        )

        controller.refresh()
        val failedRefresh = controller.state.value as SkillsUiState.Loaded
        assertEquals(listOf("cached"), failedRefresh.skills.map { it.name })
        assertEquals("disk busy", failedRefresh.refreshError)
        assertFalse(failedRefresh.refreshing)

        fail = false
        controller.refresh()
        val recovered = controller.state.value as SkillsUiState.Loaded
        assertEquals(listOf("cached", "recovered"), recovered.skills.map { it.name })
        assertNull(recovered.refreshError)

        var failInitial = true
        val coldController = SkillsStateController(
            cachedSkills = { null },
            loadSnapshot = {
                if (failInitial) error("cold failure")
                SkillsSnapshot(listOf(skill("after-retry")))
            },
            errorMessage = { it.message ?: "failed" },
        )
        coldController.refresh()
        assertEquals(SkillsUiState.Failed("cold failure"), coldController.state.value)
        failInitial = false
        coldController.refresh()
        val recoveredCold = coldController.state.value as SkillsUiState.Loaded
        assertEquals(listOf("after-retry"), recoveredCold.skills.map { it.name })
    }

    @Test
    fun `external cache update replaces initial loading before the refresh finishes`() = runTest {
        val gate = CompletableDeferred<SkillsSnapshot>()
        val controller = SkillsStateController(
            cachedSkills = { null },
            loadSnapshot = { gate.await() },
            errorMessage = { it.message ?: "failed" },
        )
        val refresh = async { controller.refresh() }
        runCurrent()
        assertEquals(SkillsUiState.Loading, controller.state.value)

        val warmed = listOf(skill("warmed"))
        controller.applyCachedSkills(warmed)
        val loaded = controller.state.value as SkillsUiState.Loaded
        assertEquals(listOf("warmed"), loaded.skills.map { it.name })

        gate.complete(SkillsSnapshot(listOf(skill("warmed"), skill("settled"))))
        refresh.await()
        val settled = controller.state.value as SkillsUiState.Loaded
        assertEquals(listOf("warmed", "settled"), settled.skills.map { it.name })
    }
}
