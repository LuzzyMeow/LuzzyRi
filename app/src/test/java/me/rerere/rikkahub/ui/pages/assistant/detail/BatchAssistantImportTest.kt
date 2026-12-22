package me.rerere.rikkahub.ui.pages.assistant.detail

import me.rerere.rikkahub.data.ai.tools.local.LocalToolOption
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantMemoryMode
import me.rerere.rikkahub.data.model.Lorebook
import me.rerere.rikkahub.data.model.LuzzyExtraPresets
import me.rerere.rikkahub.data.model.LuzzyRpPresets
import me.rerere.rikkahub.data.model.UiScript
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class BatchAssistantImportTest {
    private fun pendingItem(
        assistant: Assistant,
        memoryMode: AssistantMemoryMode? = null,
        importedRoleCard: Boolean = true,
        source: AssistantImportSource = AssistantImportSource.PNG_CARD,
        lorebooks: List<Lorebook> = emptyList(),
        uiScript: UiScript? = null,
    ) = PendingAssistantImport(
        result = ImportResult(
            assistant = assistant,
            lorebooks = lorebooks,
            uiScript = uiScript,
        ),
        importedRoleCard = importedRoleCard,
        source = source,
        memoryMode = memoryMode,
    )

    @Test
    fun `batch waits until every character has chosen a memory mode`() {
        val first = pendingItem(Assistant(name = "First"), memoryMode = AssistantMemoryMode.RP)
        val second = pendingItem(Assistant(name = "Second"))

        assertNull(listOf(second).toConfirmedImportBatch())
        assertNull(listOf(first, second).toConfirmedImportBatch())

        val ready = listOf(first, second.copy(memoryMode = AssistantMemoryMode.NORMAL))
        assertNotNull(ready.toConfirmedImportBatch())
    }

    @Test
    fun `each character keeps its own mode and only RP role cards get RP defaults`() {
        val book = Lorebook(name = "Card book")
        val script = UiScript(name = "Card script")
        val batch = listOf(
            pendingItem(
                assistant = Assistant(name = "RP card"),
                memoryMode = AssistantMemoryMode.RP,
                lorebooks = listOf(book),
                uiScript = script,
            ),
            pendingItem(
                assistant = Assistant(name = "Normal card"),
                memoryMode = AssistantMemoryMode.NORMAL,
            ),
            pendingItem(
                assistant = Assistant(name = "Plain image"),
                memoryMode = AssistantMemoryMode.RP,
                importedRoleCard = false,
                source = AssistantImportSource.PLAIN_IMAGE,
            ),
        ).toConfirmedImportBatch()!!

        assertEquals(3, batch.assistants.size)
        val rpCard = batch.assistants[0]
        assertTrue(rpCard.memoryModeChosen)
        assertEquals(AssistantMemoryMode.RP, rpCard.memoryMode)
        assertTrue(rpCard.modeInjectionIds.containsAll(LuzzyRpPresets.allIds))
        assertTrue(LuzzyExtraPresets.luzzyId in rpCard.modeInjectionIds)
        assertTrue(LocalToolOption.RpGrep in rpCard.localTools)
        assertTrue(rpCard.enableWebSearch)
        assertFalse(rpCard.useGlobalMemory)

        val normalCard = batch.assistants[1]
        assertTrue(normalCard.memoryModeChosen)
        assertEquals(AssistantMemoryMode.NORMAL, normalCard.memoryMode)
        assertTrue(normalCard.modeInjectionIds.isEmpty())
        assertFalse(normalCard.enableWebSearch)
        assertFalse(normalCard.useGlobalMemory)

        val plainImage = batch.assistants[2]
        assertTrue(plainImage.memoryModeChosen)
        assertEquals(AssistantMemoryMode.RP, plainImage.memoryMode)
        assertTrue(plainImage.modeInjectionIds.isEmpty())
        assertFalse(plainImage.enableWebSearch)
        assertFalse(plainImage.useGlobalMemory)

        assertEquals(listOf(book.id), batch.lorebooks.map { it.id })
        assertEquals(listOf(script.id), batch.uiScripts.map { it.id })
    }

    @Test
    fun `locked memory mode is preserved when configuring a queued import`() {
        val lockedSource = Assistant(
            name = "Locked",
            memoryMode = AssistantMemoryMode.NORMAL,
            memoryModeChosen = true,
        )
        val configured = pendingItem(
            assistant = lockedSource,
            memoryMode = AssistantMemoryMode.RP,
        ).configuredAssistant()!!

        assertEquals(AssistantMemoryMode.NORMAL, configured.memoryMode)
        assertTrue(configured.modeInjectionIds.isEmpty())
        assertFalse(configured.enableWebSearch)
    }

    @Test
    fun `batch append keeps existing data and deduplicates imported resources`() {
        val existingAssistant = Assistant(name = "Existing")
        val existingBook = Lorebook(name = "Existing book")
        val existingScript = UiScript(name = "Existing script")
        val newBook = Lorebook(name = "New book")
        val newScript = UiScript(name = "New script")
        val settings = Settings(
            assistants = listOf(existingAssistant),
            lorebooks = listOf(existingBook),
            uiScripts = listOf(existingScript),
        )
        val updated = settings.withImportBatch(
            AssistantImportBatch(
                assistants = listOf(Assistant(name = "One"), Assistant(name = "Two")),
                lorebooks = listOf(newBook, existingBook, newBook),
                uiScripts = listOf(newScript, existingScript, newScript),
            )
        )

        assertEquals(3, updated.assistants.size)
        assertEquals(existingAssistant, updated.assistants.first())
        assertEquals(listOf(existingBook.id, newBook.id), updated.lorebooks.map { it.id })
        assertEquals(listOf(existingScript.id, newScript.id), updated.uiScripts.map { it.id })
    }

    @Test
    fun `existing IDs are skipped and duplicate IDs within a batch are reassigned`() {
        val sharedId = Uuid.random()
        val batchId = Uuid.random()
        val existing = Assistant(id = sharedId, name = "Existing")
        val updated = Settings(assistants = listOf(existing)).withImportBatch(
            AssistantImportBatch(
                assistants = listOf(
                    Assistant(id = sharedId, name = "Already exists"),
                    Assistant(id = batchId, name = "Imported one"),
                    Assistant(id = batchId, name = "Imported two"),
                    Assistant(name = "Imported three"),
                )
            )
        )

        assertEquals(4, updated.assistants.size)
        assertEquals(4, updated.assistants.map { it.id }.toSet().size)
        assertEquals(existing, updated.assistants.first())
        assertEquals(
            setOf("Imported one", "Imported two", "Imported three"),
            updated.assistants.drop(1).map { it.name }.toSet(),
        )
    }
}
