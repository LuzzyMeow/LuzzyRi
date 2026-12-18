package me.rerere.rikkahub.data.files

import android.content.Context
import androidx.core.content.edit
import kotlinx.serialization.Serializable
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.utils.JsonInstant
import kotlin.uuid.Uuid

private const val CHAT_DRAFT_PREFS_NAME = "chat_text_drafts"

@Serializable
enum class ChatDraftAttachmentKind {
    IMAGE,
    VIDEO,
    AUDIO,
    DOCUMENT,
}

@Serializable
data class ChatDraftAttachment(
    val kind: ChatDraftAttachmentKind,
    val url: String,
    val fileName: String = "",
    val mimeType: String = "",
    val sourceKey: String = "",
) {
    val dedupeKey: String
        get() = sourceKey.takeIf(String::isNotBlank) ?: url
}

@Serializable
data class ChatDraft(
    val text: String = "",
    val attachments: List<ChatDraftAttachment> = emptyList(),
) {
    val isEmpty: Boolean
        get() = text.isBlank() && attachments.isEmpty()

    val attachmentCount: Int
        get() = attachments.size

    fun normalized(): ChatDraft =
        if (isEmpty) ChatDraft() else copy(text = text.takeUnless(String::isBlank).orEmpty())
}

data class DraftAppendResult(
    val draft: ChatDraft,
    val acceptedAttachments: Int,
    val duplicateAttachments: List<ChatDraftAttachment>,
)

internal interface ChatDraftStorage {
    fun getString(key: String): String?
    fun apply(changes: Map<String, String?>)
    fun keys(): Set<String>
}

private class SharedPreferencesChatDraftStorage(
    private val context: Context,
) : ChatDraftStorage {
    private val prefs by lazy {
        context.getSharedPreferences(CHAT_DRAFT_PREFS_NAME, Context.MODE_PRIVATE)
    }

    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun keys(): Set<String> = prefs.all.keys.toSet()

    override fun apply(changes: Map<String, String?>) {
        if (changes.isEmpty()) return
        prefs.edit {
            changes.forEach { (key, value) ->
                if (value == null) remove(key) else putString(key, value)
            }
        }
    }
}

internal class ChatDraftStore(
    private val storage: ChatDraftStorage,
) {
    companion object {
        private const val ATTACHMENTS_SUFFIX = "#attachments"
        private const val PENDING_NEW_PREFIX = "__pending_new__:"
        private const val PENDING_NEW_OWNER_PREFIX = "__pending_new_owner__:"
    }

    private val lock = Any()

    fun read(id: Uuid): ChatDraft = synchronized(lock) {
        readUnlocked(id)
    }

    fun write(id: Uuid, draft: ChatDraft) = synchronized(lock) {
        writeUnlocked(id, draft)
    }

    fun updateText(id: Uuid, text: String?) = synchronized(lock) {
        val current = readUnlocked(id)
        val updated = current.copy(text = text?.takeUnless(String::isBlank).orEmpty())
        if (updated != current) writeUnlocked(id, updated)
    }

    fun appendShare(
        id: Uuid,
        text: String,
        attachments: List<ChatDraftAttachment>,
    ): DraftAppendResult = synchronized(lock) {
        val current = readUnlocked(id)
        val seenUrls = current.attachments.mapTo(mutableSetOf()) { it.url }
        val seenSourceKeys = current.attachments
            .mapTo(mutableSetOf()) { it.dedupeKey }
        val accepted = mutableListOf<ChatDraftAttachment>()
        val duplicates = mutableListOf<ChatDraftAttachment>()
        attachments.forEach { attachment ->
            if (attachment.url.isBlank()) return@forEach
            val duplicate = attachment.url in seenUrls || attachment.dedupeKey in seenSourceKeys
            if (duplicate) {
                duplicates += attachment
            } else {
                accepted += attachment
                seenUrls += attachment.url
                seenSourceKeys += attachment.dedupeKey
            }
        }
        val updated = ChatDraft(
            text = appendDraftText(current.text, text),
            attachments = current.attachments + accepted,
        ).normalized()
        if (updated != current) writeUnlocked(id, updated)
        DraftAppendResult(
            draft = updated,
            acceptedAttachments = accepted.size,
            duplicateAttachments = duplicates,
        )
    }

    fun clear(id: Uuid) = synchronized(lock) {
        clearUnlocked(id)
    }

    fun clearContent(id: Uuid) = synchronized(lock) {
        storage.apply(
            mapOf(
                id.toString() to null,
                attachmentsKey(id) to null,
            )
        )
    }

    fun releasePendingNewConversation(conversationId: Uuid) = synchronized(lock) {
        val changes = mutableMapOf<String, String?>(
            pendingNewOwnerKey(conversationId) to null,
        )
        storage.keys()
            .filter { key ->
                key.startsWith(PENDING_NEW_PREFIX) &&
                    storage.getString(key) == conversationId.toString()
            }
            .forEach { changes[it] = null }
        storage.apply(changes)
    }

    fun getOrCreatePendingNewConversation(
        assistantId: Uuid,
        generateId: () -> Uuid = { Uuid.random() },
    ): Uuid = synchronized(lock) {
        storage.getString(pendingNewKey(assistantId))
            ?.let { runCatching { Uuid.parse(it) }.getOrNull() }
            ?.let { existing ->
                if (storage.getString(pendingNewOwnerKey(existing)) != assistantId.toString()) {
                    storage.apply(mapOf(pendingNewOwnerKey(existing) to assistantId.toString()))
                }
                return@synchronized existing
            }
        val id = generateId()
        storage.apply(
            mapOf(
                pendingNewKey(assistantId) to id.toString(),
                pendingNewOwnerKey(id) to assistantId.toString(),
            )
        )
        id
    }

    fun peekPendingNewConversation(assistantId: Uuid): Uuid? = synchronized(lock) {
        storage.getString(pendingNewKey(assistantId))
            ?.let { runCatching { Uuid.parse(it) }.getOrNull() }
    }

    fun pendingNewConversationOwner(conversationId: Uuid): Uuid? = synchronized(lock) {
        storage.getString(pendingNewOwnerKey(conversationId))
            ?.let { runCatching { Uuid.parse(it) }.getOrNull() }
    }

    fun pendingNewConversationIds(assistantId: Uuid): List<Uuid> = synchronized(lock) {
        storage.getString(pendingNewKey(assistantId))
            ?.let { runCatching { Uuid.parse(it) }.getOrNull() }
            ?.let(::listOf)
            ?: emptyList()
    }

    private fun readUnlocked(id: Uuid): ChatDraft {
        val text = storage.getString(id.toString()).orEmpty()
        val attachments = storage.getString(attachmentsKey(id))
            ?.let { encoded ->
                runCatching {
                    JsonInstant.decodeFromString<List<ChatDraftAttachment>>(encoded)
                }.getOrNull()
            }
            .orEmpty()
            .filter { it.url.isNotBlank() }
        return ChatDraft(text = text, attachments = attachments)
    }

    private fun writeUnlocked(id: Uuid, draft: ChatDraft) {
        val normalized = draft.normalized()
        val changes = mutableMapOf<String, String?>(
            id.toString() to normalized.text.takeIf(String::isNotBlank),
            attachmentsKey(id) to normalized.attachments
                .takeIf(List<ChatDraftAttachment>::isNotEmpty)
                ?.let { attachments ->
                    runCatching {
                        JsonInstant.encodeToString(attachments)
                    }.getOrNull()
                },
        )
        storage.apply(changes)
    }

    private fun clearUnlocked(id: Uuid) {
        val changes = mutableMapOf<String, String?>(
            id.toString() to null,
            attachmentsKey(id) to null,
        )
        storage.keys()
            .filter { key ->
                key.startsWith(PENDING_NEW_PREFIX) && storage.getString(key) == id.toString()
            }
            .forEach { changes[it] = null }
        changes[pendingNewOwnerKey(id)] = null
        storage.apply(changes)
    }

    private fun attachmentsKey(id: Uuid): String = "${id}$ATTACHMENTS_SUFFIX"
    private fun pendingNewKey(assistantId: Uuid): String = "$PENDING_NEW_PREFIX$assistantId"
    private fun pendingNewOwnerKey(conversationId: Uuid): String =
        "$PENDING_NEW_OWNER_PREFIX$conversationId"
}

internal fun appendDraftText(existing: String, incoming: String): String {
    if (incoming.isBlank()) return existing
    if (existing.isBlank()) return incoming
    return if (existing.endsWith('\n')) existing + incoming else "$existing\n$incoming"
}

internal fun chatDraftAttachmentFrom(
    url: String,
    fileName: String,
    mimeType: String,
    sourceKey: String? = null,
): ChatDraftAttachment {
    val normalizedMime = mimeType.trim().lowercase()
    val kind = when {
        normalizedMime.startsWith("image/") -> ChatDraftAttachmentKind.IMAGE
        normalizedMime.startsWith("video/") -> ChatDraftAttachmentKind.VIDEO
        normalizedMime.startsWith("audio/") -> ChatDraftAttachmentKind.AUDIO
        else -> ChatDraftAttachmentKind.DOCUMENT
    }
    return ChatDraftAttachment(
        kind = kind,
        url = url,
        fileName = fileName.ifBlank { url.substringAfterLast('/').ifBlank { "file" } },
        mimeType = normalizedMime.ifBlank { "application/octet-stream" },
        sourceKey = sourceKey?.takeIf(String::isNotBlank) ?: url,
    )
}

internal fun ChatDraftAttachment.toMessagePart(): UIMessagePart = when (kind) {
    ChatDraftAttachmentKind.IMAGE -> UIMessagePart.Image(url)
    ChatDraftAttachmentKind.VIDEO -> UIMessagePart.Video(url)
    ChatDraftAttachmentKind.AUDIO -> UIMessagePart.Audio(url)
    ChatDraftAttachmentKind.DOCUMENT -> UIMessagePart.Document(
        url = url,
        fileName = fileName.ifBlank { url.substringAfterLast('/').ifBlank { "file" } },
        mime = mimeType.ifBlank { "application/octet-stream" },
    )
}

internal fun UIMessagePart.toChatDraftAttachment(
    existing: ChatDraftAttachment? = null,
): ChatDraftAttachment? = when (this) {
    is UIMessagePart.Image -> existing?.takeIf { it.url == url }?.copy(
        kind = ChatDraftAttachmentKind.IMAGE,
    ) ?: ChatDraftAttachment(
        kind = ChatDraftAttachmentKind.IMAGE,
        url = url,
        fileName = url.substringAfterLast('/'),
        mimeType = "image/*",
        sourceKey = url,
    )

    is UIMessagePart.Video -> existing?.takeIf { it.url == url }?.copy(
        kind = ChatDraftAttachmentKind.VIDEO,
    ) ?: ChatDraftAttachment(
        kind = ChatDraftAttachmentKind.VIDEO,
        url = url,
        fileName = url.substringAfterLast('/'),
        mimeType = "video/*",
        sourceKey = url,
    )

    is UIMessagePart.Audio -> existing?.takeIf { it.url == url }?.copy(
        kind = ChatDraftAttachmentKind.AUDIO,
    ) ?: ChatDraftAttachment(
        kind = ChatDraftAttachmentKind.AUDIO,
        url = url,
        fileName = url.substringAfterLast('/'),
        mimeType = "audio/*",
        sourceKey = url,
    )

    is UIMessagePart.Document -> existing?.takeIf { it.url == url }?.copy(
        kind = ChatDraftAttachmentKind.DOCUMENT,
        fileName = fileName,
        mimeType = mime,
    ) ?: ChatDraftAttachment(
        kind = ChatDraftAttachmentKind.DOCUMENT,
        url = url,
        fileName = fileName,
        mimeType = mime,
        sourceKey = url,
    )

    else -> null
}

private val draftStoreLock = Any()

@Volatile
private var appDraftStore: ChatDraftStore? = null

internal fun Context.chatDraftStore(): ChatDraftStore {
    appDraftStore?.let { return it }
    return synchronized(draftStoreLock) {
        appDraftStore ?: ChatDraftStore(SharedPreferencesChatDraftStorage(applicationContext))
            .also { appDraftStore = it }
    }
}

internal fun Context.readChatDraft(id: Uuid): String? =
    chatDraftStore().read(id).text.takeIf(String::isNotBlank)

internal fun Context.writeChatDraft(id: Uuid, text: String?) =
    chatDraftStore().updateText(id, text)

internal fun Context.clearChatDraft(id: Uuid) =
    chatDraftStore().clear(id)

internal fun Context.clearChatDraftContent(id: Uuid) =
    chatDraftStore().clearContent(id)

internal fun Context.releasePendingNewConversation(id: Uuid) =
    chatDraftStore().releasePendingNewConversation(id)

internal fun Context.hasChatDraft(id: Uuid): Boolean =
    !chatDraftStore().read(id).isEmpty
