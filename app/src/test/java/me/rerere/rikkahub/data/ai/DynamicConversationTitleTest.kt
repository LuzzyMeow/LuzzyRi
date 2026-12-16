package me.rerere.rikkahub.data.ai

import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class DynamicConversationTitleTest {
    private fun conversation(turns: Int, title: String = "", manuallyEdited: Boolean = false) =
        Conversation.ofId(
            id = Uuid.random(),
            messages = List(turns) { MessageNode(messages = emptyList()) },
        ).copy(title = title, titleManuallyEdited = manuallyEdited)

    @Test
    fun firstTurnDoesNotRunTheDynamicRefreshLoop() {
        assertFalse(shouldRefreshDynamicTitle(conversation(turns = 1, title = "A")))
    }

    @Test
    fun dynamicRefreshRunsEveryThirdCompletedTurn() {
        assertFalse(shouldRefreshDynamicTitle(conversation(turns = 2, title = "A")))
        assertTrue(shouldRefreshDynamicTitle(conversation(turns = 3, title = "A")))
        assertFalse(shouldRefreshDynamicTitle(conversation(turns = 4, title = "A")))
        assertTrue(shouldRefreshDynamicTitle(conversation(turns = 6, title = "A")))
    }

    @Test
    fun manuallyEditedTitlesAreNeverAutomaticallyRefreshed() {
        assertFalse(
            shouldRefreshDynamicTitle(conversation(turns = 6, title = "Custom", manuallyEdited = true))
        )
    }
}
