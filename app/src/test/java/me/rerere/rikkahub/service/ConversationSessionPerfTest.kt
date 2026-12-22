package me.rerere.rikkahub.service

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.toMessageNode
import me.rerere.rikkahub.utils.HistoryPerfEvent
import me.rerere.rikkahub.utils.HistoryPerfTrace
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class ConversationSessionPerfTest {
    private val events = mutableListOf<HistoryPerfEvent>()

    @After
    fun tearDown() {
        HistoryPerfTrace.clearSink()
    }

    @Test
    fun `initialize records load and publish timings without reloading`() = runBlocking {
        HistoryPerfTrace.setSink { events += it }
        val id = Uuid.random()
        val nodes = listOf(
            UIMessage.user("question").toMessageNode(),
            UIMessage.assistant("answer").toMessageNode(),
        )
        val loaded = Conversation.ofId(id, messages = nodes)
        val store = FakeConversationStore(loaded)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ConversationSession(id, Conversation.ofId(id), scope, store, {})
            var loads = 0
            session.initialize(load = {
                loads++
                loaded
            })
            session.initialize(load = {
                loads++
                error("already initialized session must not reload")
            })

            assertEquals(1, loads)
            assertTrue(session.isInitialized)
            assertEquals(nodes, session.state.value.messageNodes)
            assertTrue(session.initialized.value)
            assertEquals(
                2L,
                events.first { it.name == "history.session.initialize_load" }.fields["nodes"],
            )
            assertEquals(
                1L,
                events.first { it.name == "history.session.initialize_load" }.fields["loaded_from_db"],
            )
            assertEquals(
                2L,
                events.first { it.name == "history.session.publish_state" }.fields["nodes"],
            )
            assertTrue(events.all { event -> event.fields.values.all { value -> value >= 0L } })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `initialize reports created conversations as not loaded from database`() = runBlocking {
        HistoryPerfTrace.setSink { events += it }
        val id = Uuid.random()
        val store = FakeConversationStore()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ConversationSession(id, Conversation.ofId(id), scope, store, {})
            session.initialize(
                load = { null },
                create = { Conversation.ofId(id, newConversation = true) },
            )

            assertTrue(session.isInitialized)
            assertEquals(
                0L,
                events.first { it.name == "history.session.initialize_load" }.fields["loaded_from_db"],
            )
            assertEquals(0L, events.first { it.name == "history.session.publish_state" }.fields["nodes"])
        } finally {
            scope.cancel()
        }
    }
}
