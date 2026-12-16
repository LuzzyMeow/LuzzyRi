package me.rerere.rikkahub.data.repository

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import me.rerere.common.android.Logging
import me.rerere.rikkahub.data.db.dao.NoteBacklinkRow
import me.rerere.rikkahub.data.db.dao.NoteDao
import me.rerere.rikkahub.data.db.dao.NoteOutgoingLinkRow
import me.rerere.rikkahub.data.db.dao.NoteSummary
import me.rerere.rikkahub.data.db.dao.NoteTagRow
import me.rerere.rikkahub.data.db.entity.NoteAttachmentEntity
import me.rerere.rikkahub.data.db.entity.NoteEntity
import me.rerere.rikkahub.data.db.entity.NoteFolderEntity
import me.rerere.rikkahub.data.db.entity.NoteLinkEntity
import me.rerere.rikkahub.data.db.entity.NoteTagEntity
import me.rerere.rikkahub.data.notes.NoteMarkdownParser
import java.io.File
import java.io.InputStream
import java.util.UUID

/**
 * Offline-first storage for local Markdown notes.
 *
 * Room is the source of truth for note content, folders, tags and link graphs. Attachment payloads
 * are copied into app-private `files/notes/attachments/<noteId>/`; knowledge bases never point at
 * these rows and instead receive an independent copy of the Markdown when explicitly imported.
 */
class NoteRepository(
    private val filesRoot: File,
    private val dao: NoteDao,
) {
    constructor(context: Context, dao: NoteDao) : this(
        filesRoot = context.applicationContext.filesDir,
        dao = dao,
    )

    companion object {
        private const val TAG = "NoteRepository"
        private const val NOTES_DIR = "notes"
        private const val ATTACHMENT_DIR = "attachments"
        const val MAX_ATTACHMENT_BYTES = 50L * 1024 * 1024
        const val DEFAULT_TITLE = "Untitled note"

        fun attachmentUri(attachmentId: String): String = "luzzi-note://attachment/$attachmentId"

        fun noteUri(noteId: String): String = "luzzi-note://note/$noteId"
    }

    // ---- folder/note observation ----

    fun observeFolders(): Flow<List<NoteFolderEntity>> = dao.observeFolders()

    fun observeTags(): Flow<List<String>> = dao.observeAllTags()

    fun observeTagRows(): Flow<List<NoteTagRow>> = dao.observeAllTagRows()

    /**
     * [folderScope] is `null` for all notes, `""` for uncategorized notes, otherwise a folder id.
     */
    fun observeNotes(
        query: String,
        folderScope: String?,
        tag: String?,
        trashed: Boolean,
    ): Flow<List<NoteSummary>> {
        val normalizedQuery = query.trim()
        val pattern = "%${escapeLike(normalizedQuery)}%"
        return dao.observeSummaries(
            query = normalizedQuery,
            pattern = pattern,
            folderScope = folderScope,
            tag = tag?.let { NoteMarkdownParser.normalizeTag(it) },
            trashed = trashed,
        )
    }

    // ---- folders ----

    suspend fun createFolder(name: String, parentId: String? = null): NoteFolderEntity {
        val now = System.currentTimeMillis()
        val validParentId = parentId?.takeIf { dao.getFolder(it) != null }
        val folder = NoteFolderEntity(
            id = UUID.randomUUID().toString(),
            parentId = validParentId,
            name = name.trim().ifBlank { "New folder" },
            sortOrder = dao.maxFolderSortOrder(validParentId) + 1,
            createdAt = now,
            updatedAt = now,
        )
        dao.upsertFolder(folder)
        return folder
    }

    suspend fun renameFolder(id: String, name: String) {
        val normalized = name.trim()
        if (normalized.isEmpty()) return
        dao.renameFolder(id, normalized, System.currentTimeMillis())
    }

    /**
     * Deleting a folder never deletes notes. Notes inside the subtree move back to uncategorized
     * and the deleted folder ids are removed together after the move.
     */
    suspend fun deleteFolder(id: String) {
        val folders = dao.listFolders()
        val descendants = mutableSetOf(id)
        var changed = true
        while (changed) {
            changed = false
            folders.forEach { folder ->
                val parentId = folder.parentId
                if (parentId != null && parentId in descendants && folder.id !in descendants) {
                    descendants += folder.id
                    changed = true
                }
            }
        }
        val ids = descendants.toList()
        val now = System.currentTimeMillis()
        dao.deleteFolderTree(ids, now)
    }

    suspend fun moveNoteToFolder(noteId: String, folderId: String?) {
        if (folderId != null && dao.getFolder(folderId) == null) return
        dao.setFolder(noteId, folderId, System.currentTimeMillis())
    }

    // ---- note content ----

    suspend fun getNote(id: String): NoteEntity? = dao.getNote(id)

    suspend fun getStoredTags(noteId: String): List<String> = dao.listTags(noteId)

    suspend fun listActiveNotes(): List<NoteEntity> = dao.listActiveNotes()

    suspend fun createNote(
        folderId: String? = null,
        title: String? = null,
        markdown: String = "",
        explicitTags: Collection<String> = emptyList(),
    ): String {
        return saveNote(
            noteId = null,
            folderId = folderId,
            title = title ?: DEFAULT_TITLE,
            markdown = markdown,
            explicitTags = explicitTags,
        )
    }

    /**
     * Saves the note and atomically replaces its tag/link indexes. Notes are always saved locally;
     * no network or knowledge-base operation is part of this path.
     */
    suspend fun saveNote(
        noteId: String?,
        folderId: String?,
        title: String,
        markdown: String,
        explicitTags: Collection<String> = emptyList(),
    ): String {
        require(markdown.length <= NoteEntity.MAX_MARKDOWN_LENGTH) {
            "Markdown exceeds ${NoteEntity.MAX_MARKDOWN_LENGTH} characters"
        }
        val now = System.currentTimeMillis()
        val existing = noteId?.let { dao.getNote(it) }
        val id = existing?.id ?: noteId ?: UUID.randomUUID().toString()
        val normalizedTitle = title.trim().ifBlank { DEFAULT_TITLE }
        val normalizedFolderId = folderId
            ?.takeIf { it.isNotBlank() && dao.getFolder(it) != null }
        val note = NoteEntity(
            id = id,
            folderId = normalizedFolderId,
            title = normalizedTitle,
            markdown = markdown,
            excerpt = NoteMarkdownParser.excerpt(markdown),
            isPinned = existing?.isPinned ?: false,
            isTrashed = false,
            trashedAt = null,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
        )

        val tags = NoteMarkdownParser.extractTags(markdown, explicitTags).map { tag ->
            NoteTagEntity(noteId = id, tag = tag, createdAt = now)
        }
        val links = NoteMarkdownParser.extractLinks(markdown).mapNotNull { ref ->
            val resolved = ref.targetId?.let { targetId ->
                dao.getNote(targetId)?.takeIf { !it.isTrashed }
            } ?: ref.targetTitle.takeIf { it.isNotBlank() }?.let { targetTitle ->
                dao.findActiveByTitle(targetTitle)
            }
            val targetTitle = resolved?.title ?: ref.targetTitle.trim()
            if (resolved == null && targetTitle.isBlank()) return@mapNotNull null
            NoteLinkEntity(
                id = UUID.randomUUID().toString(),
                sourceNoteId = id,
                targetNoteId = resolved?.id,
                targetTitle = targetTitle,
                targetHeading = ref.targetHeading,
                createdAt = now,
            )
        }.distinctBy {
            Triple(it.targetNoteId, it.targetTitle.lowercase(), it.targetHeading)
        }

        dao.replaceNote(note = note, tags = tags, links = links)
        return id
    }

    suspend fun togglePinned(noteId: String) {
        val note = dao.getNote(noteId) ?: return
        dao.setPinned(noteId, !note.isPinned, System.currentTimeMillis())
    }

    // ---- trash ----

    suspend fun trashNote(noteId: String) {
        dao.trash(noteId, System.currentTimeMillis())
    }

    suspend fun restoreNote(noteId: String) {
        dao.restore(noteId, System.currentTimeMillis())
    }

    suspend fun deleteNoteForever(noteId: String) {
        dao.deleteForever(noteId)
        deleteAttachmentDirectory(noteId)
    }

    suspend fun emptyTrash() {
        val trashed = dao.listTrashedNotes()
        dao.deleteAllTrashed()
        trashed.forEach { note -> deleteAttachmentDirectory(note.id) }
    }

    // ---- links ----

    fun observeBacklinks(noteId: String, title: String): Flow<List<NoteBacklinkRow>> =
        dao.observeBacklinks(noteId, title)

    fun observeOutgoingLinks(noteId: String): Flow<List<NoteOutgoingLinkRow>> =
        dao.observeOutgoingLinks(noteId)

    // ---- attachments ----

    fun observeAttachments(noteId: String): Flow<List<NoteAttachmentEntity>> =
        dao.observeAttachments(noteId)

    suspend fun importAttachment(
        noteId: String,
        displayName: String,
        mime: String?,
        input: InputStream,
    ): NoteAttachmentEntity = withContext(Dispatchers.IO) {
        val attachmentId = UUID.randomUUID().toString()
        val safeName = safeAttachmentName(displayName)
        val relativePath = "$NOTES_DIR/$ATTACHMENT_DIR/$noteId/$attachmentId-$safeName"
        val target = File(filesRoot, relativePath)
        target.parentFile?.mkdirs()
        try {
            var total = 0L
            input.use { source ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        val read = source.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > MAX_ATTACHMENT_BYTES) {
                            throw IllegalArgumentException(
                                "Attachment exceeds ${MAX_ATTACHMENT_BYTES / (1024 * 1024)} MB"
                            )
                        }
                        output.write(buffer, 0, read)
                    }
                }
            }
            val attachment = NoteAttachmentEntity(
                id = attachmentId,
                noteId = noteId,
                displayName = displayName.trim().ifBlank { safeName },
                mime = mime,
                sizeBytes = total,
                relativePath = relativePath,
                createdAt = System.currentTimeMillis(),
            )
            dao.upsertAttachment(attachment)
            attachment
        } catch (t: Throwable) {
            runCatching { target.delete() }
            throw t
        }
    }

    suspend fun getAttachment(id: String): NoteAttachmentEntity? = dao.getAttachment(id)

    fun resolveAttachmentFile(attachment: NoteAttachmentEntity): File? {
        val root = File(File(filesRoot, NOTES_DIR), ATTACHMENT_DIR).canonicalFile
        val file = runCatching { File(filesRoot, attachment.relativePath).canonicalFile }.getOrNull()
            ?: return null
        if (!file.path.startsWith(root.path + File.separator)) return null
        return file.takeIf { it.isFile }
    }

    suspend fun deleteAttachment(id: String) {
        val attachment = dao.getAttachment(id) ?: return
        dao.deleteAttachment(id)
        val file = runCatching { File(filesRoot, attachment.relativePath) }.getOrNull()
        if (file != null) {
            withContext(Dispatchers.IO) { runCatching { file.delete() } }
        }
    }

    private suspend fun deleteAttachmentDirectory(noteId: String) {
        val dir = File(File(File(filesRoot, NOTES_DIR), ATTACHMENT_DIR), noteId)
        withContext(Dispatchers.IO) {
            runCatching { if (dir.exists()) dir.deleteRecursively() }
                .onFailure { Logging.log(TAG, "删除笔记附件目录失败：${dir.path}（${it.message}）") }
        }
    }

    private fun escapeLike(raw: String): String = buildString(raw.length + 8) {
        raw.forEach { char ->
            when (char) {
                '\\' -> append("\\\\")
                '%' -> append("\\%")
                '_' -> append("\\_")
                else -> append(char)
            }
        }
    }

    private fun safeAttachmentName(raw: String): String {
        val cleaned = raw.trim()
            .replace(Regex("""[\\/:*?"<>|\u0000-\u001f]"""), "_")
            .trim('.')
            .takeLast(96)
        return cleaned.ifBlank { "attachment" }
    }
}
