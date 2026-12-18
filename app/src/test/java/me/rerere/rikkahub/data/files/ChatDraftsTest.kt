package me.rerere.rikkahub.data.files

import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.uuid.Uuid

class ChatDraftsTest {
    private class MemoryStorage(
        initial: Map<String, String> = emptyMap(),
    ) : ChatDraftStorage {
        val values = LinkedHashMap(initial)

        override fun getString(key: String): String? = synchronized(values) {
            values[key]
        }

        override fun apply(changes: Map<String, String?>) = synchronized(values) {
            changes.forEach { (key, value) ->
                if (value == null) values.remove(key) else values[key] = value
            }
        }

        override fun keys(): Set<String> = synchronized(values) { values.keys.toSet() }
    }

    private fun file(
        url: String,
        sourceKey: String = url,
        fileName: String = url.substringAfterLast('/'),
        mimeType: String = "application/octet-stream",
    ) = ChatDraftAttachment(
        kind = ChatDraftAttachmentKind.DOCUMENT,
        url = url,
        fileName = fileName,
        mimeType = mimeType,
        sourceKey = sourceKey,
    )

    @Test
    fun `pending new conversation ids are scoped to their assistant and cleared with draft`() {
        val store = ChatDraftStore(MemoryStorage())
        val firstAssistant = Uuid.random()
        val secondAssistant = Uuid.random()

        val firstId = store.getOrCreatePendingNewConversation(firstAssistant)
        val secondId = store.getOrCreatePendingNewConversation(secondAssistant)

        assertEquals(firstId, store.getOrCreatePendingNewConversation(firstAssistant))
        assertEquals(listOf(firstId), store.pendingNewConversationIds(firstAssistant))
        assertEquals(listOf(secondId), store.pendingNewConversationIds(secondAssistant))

        store.clear(firstId)

        assertTrue(store.pendingNewConversationIds(firstAssistant).isEmpty())
        assertEquals(listOf(secondId), store.pendingNewConversationIds(secondAssistant))
    }

    @Test
    fun `append share preserves existing text and keeps attachment order`() {
        val store = ChatDraftStore(MemoryStorage())
        val conversationId = Uuid.random()
        store.write(
            conversationId,
            ChatDraft(
                text = "已有文字",
                attachments = listOf(file("file:///a", "content://a", "a.zip")),
            ),
        )

        val result = store.appendShare(
            conversationId,
            "补充文字",
            listOf(
                file("file:///b", "content://b", "b.pdf"),
                file("file:///c", "content://c", "c.txt"),
            ),
        )

        assertEquals("已有文字\n补充文字", result.draft.text)
        assertEquals(listOf("file:///a", "file:///b", "file:///c"), result.draft.attachments.map { it.url })
        assertEquals(2, result.acceptedAttachments)
        assertTrue(result.duplicateAttachments.isEmpty())
    }

    @Test
    fun `same source uri is skipped while distinct files remain in order`() {
        val store = ChatDraftStore(MemoryStorage())
        val conversationId = Uuid.random()
        store.appendShare(
            conversationId,
            "",
            listOf(file("file:///one", "content://same", "one.zip")),
        )

        val result = store.appendShare(
            conversationId,
            "",
            listOf(
                file("file:///duplicate-copy", "content://same", "one.zip"),
                file("file:///two", "content://other", "two.zip"),
            ),
        )

        assertEquals(listOf("file:///one", "file:///two"), result.draft.attachments.map { it.url })
        assertEquals(1, result.acceptedAttachments)
        assertEquals(listOf("file:///duplicate-copy"), result.duplicateAttachments.map { it.url })
    }

    @Test
    fun `repeated shares to a new conversation reuse one pending id per assistant`() {
        val store = ChatDraftStore(MemoryStorage())
        val assistantA = Uuid.random()
        val assistantB = Uuid.random()
        val newIdA = Uuid.random()
        val newIdB = Uuid.random()

        val first = store.getOrCreatePendingNewConversation(assistantA) { newIdA }
        val second = store.getOrCreatePendingNewConversation(assistantA) { error("must reuse") }
        val other = store.getOrCreatePendingNewConversation(assistantB) { newIdB }

        assertEquals(newIdA, first)
        assertEquals(first, second)
        assertEquals(newIdB, other)
        assertNotEquals(first, other)

        store.appendShare(first, "第一份", listOf(file("file:///first", "content://first")))
        store.appendShare(second, "第二份", listOf(file("file:///second", "content://second")))
        val draft = store.read(second)
        assertEquals("第一份\n第二份", draft.text)
        assertEquals(listOf("file:///first", "file:///second"), draft.attachments.map { it.url })
    }

    @Test
    fun `concurrent appends retain every distinct file and text block`() {
        val store = ChatDraftStore(MemoryStorage())
        val conversationId = Uuid.random()
        val threads = 16
        val pool = Executors.newFixedThreadPool(threads)
        val ready = CountDownLatch(threads)
        val start = CountDownLatch(1)
        try {
            val futures = (1..threads).map { index ->
                pool.submit {
                    ready.countDown()
                    start.await(5, TimeUnit.SECONDS)
                    store.appendShare(
                        conversationId,
                        "text-$index",
                        listOf(file("file:///file-$index", "content://source-$index")),
                    )
                }
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            start.countDown()
            futures.forEach { it.get(10, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }

        val draft = store.read(conversationId)
        assertEquals(threads, draft.attachments.size)
        assertEquals(
            (1..threads).map { "file:///file-$it" }.toSet(),
            draft.attachments.map { it.url }.toSet(),
        )
        assertEquals(threads, draft.text.lines().size)
    }

    @Test
    fun `drafts and pending new slots are isolated by conversation and assistant`() {
        val store = ChatDraftStore(MemoryStorage())
        val conversationA = Uuid.random()
        val conversationB = Uuid.random()
        val assistantA = Uuid.random()
        val assistantB = Uuid.random()
        val pendingA = Uuid.random()
        val pendingB = Uuid.random()

        store.appendShare(conversationA, "A", listOf(file("file:///a")))
        store.appendShare(conversationB, "B", listOf(file("file:///b")))
        store.getOrCreatePendingNewConversation(assistantA) { pendingA }
        store.getOrCreatePendingNewConversation(assistantB) { pendingB }

        assertEquals("A", store.read(conversationA).text)
        assertEquals(listOf("file:///a"), store.read(conversationA).attachments.map { it.url })
        assertEquals("B", store.read(conversationB).text)
        assertEquals(listOf("file:///b"), store.read(conversationB).attachments.map { it.url })
        assertEquals(pendingA, store.peekPendingNewConversation(assistantA))
        assertEquals(pendingB, store.peekPendingNewConversation(assistantB))
        assertEquals(assistantA, store.pendingNewConversationOwner(pendingA))
        assertEquals(assistantB, store.pendingNewConversationOwner(pendingB))
    }

    @Test
    fun `retrying a failed share only appends new files and skips already imported ones`() {
        val store = ChatDraftStore(MemoryStorage())
        val conversationId = Uuid.random()
        store.appendShare(
            conversationId,
            "",
            listOf(file("file:///retry-ok", "content://retry-ok")),
        )

        val result = store.appendShare(
            conversationId,
            "",
            listOf(
                file("file:///retry-ok-again", "content://retry-ok"),
                file("file:///retry-new", "content://retry-new"),
            ),
        )

        assertEquals(
            listOf("file:///retry-ok", "file:///retry-new"),
            result.draft.attachments.map { it.url },
        )
        assertEquals(1, result.acceptedAttachments)
        assertEquals(1, result.duplicateAttachments.size)
    }

    @Test
    fun `clearing a sent new conversation drops its pending slot and draft`() {
        val store = ChatDraftStore(MemoryStorage())
        val assistantId = Uuid.random()
        val firstId = Uuid.random()
        val nextId = Uuid.random()
        val pending = store.getOrCreatePendingNewConversation(assistantId) { firstId }
        store.appendShare(pending, "待发送", listOf(file("file:///draft-file")))

        store.clear(pending)

        assertTrue(store.read(pending).isEmpty)
        assertNull(store.peekPendingNewConversation(assistantId))
        assertNull(store.pendingNewConversationOwner(pending))
        val newlyAllocated = store.getOrCreatePendingNewConversation(assistantId) { nextId }
        assertEquals(nextId, newlyAllocated)
    }

    @Test
    fun `clearing sent draft content keeps pending slot until the conversation is persisted`() {
        val store = ChatDraftStore(MemoryStorage())
        val assistantId = Uuid.random()
        val firstId = Uuid.random()
        val nextId = Uuid.random()
        val pending = store.getOrCreatePendingNewConversation(assistantId) { firstId }
        store.appendShare(pending, "草稿", emptyList())

        store.clearContent(pending)

        assertTrue(store.read(pending).isEmpty)
        assertEquals(pending, store.peekPendingNewConversation(assistantId))
        assertEquals(assistantId, store.pendingNewConversationOwner(pending))

        store.releasePendingNewConversation(pending)

        assertNull(store.peekPendingNewConversation(assistantId))
        assertNull(store.pendingNewConversationOwner(pending))
        assertEquals(
            nextId,
            store.getOrCreatePendingNewConversation(assistantId) { nextId },
        )
    }

    @Test
    fun `clearing a stale pending pointer without owner removes the pointer`() {
        val assistantId = Uuid.random()
        val staleId = Uuid.random()
        val storage = MemoryStorage(
            mapOf("__pending_new__:$assistantId" to staleId.toString())
        )
        val store = ChatDraftStore(storage)

        store.clear(staleId)

        assertTrue(storage.values.keys.none { it.startsWith("__pending_new__:") })
        assertNull(store.pendingNewConversationOwner(staleId))
    }

    @Test
    fun `attachments round trip with media kind and document metadata`() {
        val storage = MemoryStorage()
        val store = ChatDraftStore(storage)
        val conversationId = Uuid.random()
        val attachments = listOf(
            ChatDraftAttachment(
                kind = ChatDraftAttachmentKind.IMAGE,
                url = "file:///upload/photo.png",
                fileName = "photo.png",
                mimeType = "image/png",
                sourceKey = "content://photos/1",
            ),
            ChatDraftAttachment(
                kind = ChatDraftAttachmentKind.DOCUMENT,
                url = "file:///upload/report.pdf",
                fileName = "report.pdf",
                mimeType = "application/pdf",
                sourceKey = "content://docs/2",
            ),
        )
        store.write(conversationId, ChatDraft(text = "查看附件", attachments = attachments))

        val reloaded = ChatDraftStore(storage).read(conversationId)

        assertEquals("查看附件", reloaded.text)
        assertEquals(attachments, reloaded.attachments)
        assertEquals(UIMessagePart.Image("file:///upload/photo.png"), attachments[0].toMessagePart())
        assertEquals(
            UIMessagePart.Document(
                url = "file:///upload/report.pdf",
                fileName = "report.pdf",
                mime = "application/pdf",
            ),
            attachments[1].toMessagePart(),
        )
        assertEquals(
            attachments[1],
            attachments[1].toMessagePart().toChatDraftAttachment(attachments[1]),
        )
    }

    @Test
    fun `legacy text-only draft remains readable and keeps text when attachments are saved`() {
        val conversationId = Uuid.random()
        val storage = MemoryStorage(
            mapOf(conversationId.toString() to "旧版草稿"),
        )
        val store = ChatDraftStore(storage)
        assertEquals("旧版草稿", store.read(conversationId).text)

        store.appendShare(conversationId, "", listOf(file("file:///legacy-file")))

        val draft = store.read(conversationId)
        assertEquals("旧版草稿", draft.text)
        assertEquals(listOf("file:///legacy-file"), draft.attachments.map { it.url })
    }
}
