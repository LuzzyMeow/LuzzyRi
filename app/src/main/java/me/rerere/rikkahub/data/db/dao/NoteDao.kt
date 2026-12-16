package me.rerere.rikkahub.data.db.dao

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import me.rerere.rikkahub.data.db.entity.NoteAttachmentEntity
import me.rerere.rikkahub.data.db.entity.NoteEntity
import me.rerere.rikkahub.data.db.entity.NoteFolderEntity
import me.rerere.rikkahub.data.db.entity.NoteLinkEntity
import me.rerere.rikkahub.data.db.entity.NoteTagEntity

data class NoteSummary(
    @ColumnInfo("id") val id: String,
    @ColumnInfo("folder_id") val folderId: String?,
    @ColumnInfo("title") val title: String,
    @ColumnInfo("excerpt") val excerpt: String,
    @ColumnInfo("is_pinned") val isPinned: Boolean,
    @ColumnInfo("is_trashed") val isTrashed: Boolean,
    @ColumnInfo("updated_at") val updatedAt: Long,
)

data class NoteTagRow(
    @ColumnInfo("note_id") val noteId: String,
    @ColumnInfo("tag") val tag: String,
)

data class NoteBacklinkRow(
    @ColumnInfo("source_id") val sourceId: String,
    @ColumnInfo("source_title") val sourceTitle: String,
    @ColumnInfo("target_heading") val targetHeading: String?,
    @ColumnInfo("target_title") val targetTitle: String,
)

data class NoteOutgoingLinkRow(
    @ColumnInfo("target_id") val targetId: String?,
    @ColumnInfo("title") val title: String,
    @ColumnInfo("target_heading") val targetHeading: String?,
    @ColumnInfo("target_trashed") val targetTrashed: Boolean?,
)

@Dao
interface NoteDao {
    // ---- folders ----

    @Query("SELECT * FROM note_folder ORDER BY sort_order ASC, created_at ASC, name COLLATE NOCASE ASC")
    fun observeFolders(): Flow<List<NoteFolderEntity>>

    @Query("SELECT * FROM note_folder ORDER BY sort_order ASC, created_at ASC")
    suspend fun listFolders(): List<NoteFolderEntity>

    @Query("SELECT * FROM note_folder WHERE id = :id")
    suspend fun getFolder(id: String): NoteFolderEntity?

    @Query(
        "SELECT COALESCE(MAX(sort_order), -1) FROM note_folder " +
            "WHERE (:parentId IS NULL AND parent_id IS NULL) OR parent_id = :parentId"
    )
    suspend fun maxFolderSortOrder(parentId: String?): Int

    @Upsert
    suspend fun upsertFolder(folder: NoteFolderEntity)

    @Query("UPDATE note_folder SET name = :name, updated_at = :updatedAt WHERE id = :id")
    suspend fun renameFolder(id: String, name: String, updatedAt: Long)

    @Query("DELETE FROM note_folder WHERE id IN (:ids)")
    suspend fun deleteFolders(ids: List<String>)

    @Transaction
    suspend fun deleteFolderTree(ids: List<String>, updatedAt: Long) {
        moveNotesInFoldersToRoot(ids, updatedAt)
        deleteFolders(ids)
    }

    // ---- notes ----

    @Query(
        """
        SELECT n.id AS id, n.folder_id AS folder_id, n.title AS title, n.excerpt AS excerpt,
            n.is_pinned AS is_pinned, n.is_trashed AS is_trashed, n.updated_at AS updated_at
        FROM note n
        WHERE n.is_trashed = :trashed
            AND (
                :query = ''
                OR n.title LIKE :pattern ESCAPE '\'
                OR n.markdown LIKE :pattern ESCAPE '\'
                OR EXISTS (
                    SELECT 1 FROM note_tag t
                    WHERE t.note_id = n.id AND t.tag LIKE :pattern ESCAPE '\'
                )
            )
            AND (
                :folderScope IS NULL
                OR (:folderScope = '' AND n.folder_id IS NULL)
                OR n.folder_id = :folderScope
            )
            AND (
                :tag IS NULL
                OR EXISTS (
                    SELECT 1 FROM note_tag t
                    WHERE t.note_id = n.id AND t.tag = :tag
                )
            )
        ORDER BY n.is_pinned DESC, n.updated_at DESC, n.id ASC
        """
    )
    fun observeSummaries(
        query: String,
        pattern: String,
        folderScope: String?,
        tag: String?,
        trashed: Boolean,
    ): Flow<List<NoteSummary>>

    @Query("SELECT * FROM note WHERE id = :id")
    suspend fun getNote(id: String): NoteEntity?

    @Query("SELECT * FROM note WHERE is_trashed = 0 ORDER BY is_pinned DESC, updated_at DESC")
    suspend fun listActiveNotes(): List<NoteEntity>

    @Query("SELECT * FROM note WHERE is_trashed = 0 AND lower(title) = lower(:title) ORDER BY updated_at DESC LIMIT 1")
    suspend fun findActiveByTitle(title: String): NoteEntity?

    @Query("SELECT * FROM note WHERE is_trashed = 1 ORDER BY trashed_at DESC, updated_at DESC")
    suspend fun listTrashedNotes(): List<NoteEntity>

    @Upsert
    suspend fun upsertNote(note: NoteEntity)

    @Query("UPDATE note SET is_pinned = :pinned, updated_at = :updatedAt WHERE id = :id")
    suspend fun setPinned(id: String, pinned: Boolean, updatedAt: Long)

    @Query("UPDATE note SET folder_id = :folderId, updated_at = :updatedAt WHERE id = :id")
    suspend fun setFolder(id: String, folderId: String?, updatedAt: Long)

    @Query("UPDATE note SET folder_id = NULL, updated_at = :updatedAt WHERE folder_id IN (:folderIds)")
    suspend fun moveNotesInFoldersToRoot(folderIds: List<String>, updatedAt: Long)

    @Query("UPDATE note SET is_trashed = 1, trashed_at = :now, updated_at = :now WHERE id = :id")
    suspend fun trash(id: String, now: Long)

    @Query("UPDATE note SET is_trashed = 0, trashed_at = NULL, updated_at = :now WHERE id = :id")
    suspend fun restore(id: String, now: Long)

    @Query("DELETE FROM note WHERE id = :id")
    suspend fun deleteForever(id: String)

    @Query("DELETE FROM note WHERE is_trashed = 1")
    suspend fun deleteAllTrashed()

    // ---- tags ----

    @Query(
        """
        SELECT DISTINCT t.tag AS tag
        FROM note_tag t
        INNER JOIN note n ON n.id = t.note_id
        WHERE n.is_trashed = 0
        ORDER BY t.tag COLLATE NOCASE ASC
        """
    )
    fun observeAllTags(): Flow<List<String>>

    @Query(
        """
        SELECT t.note_id AS note_id, t.tag AS tag
        FROM note_tag t
        INNER JOIN note n ON n.id = t.note_id
        WHERE n.is_trashed = 0
        ORDER BY t.tag COLLATE NOCASE ASC
        """
    )
    fun observeAllTagRows(): Flow<List<NoteTagRow>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTags(tags: List<NoteTagEntity>)

    @Query("SELECT tag FROM note_tag WHERE note_id = :noteId ORDER BY tag COLLATE NOCASE ASC")
    suspend fun listTags(noteId: String): List<String>

    @Query("DELETE FROM note_tag WHERE note_id = :noteId")
    suspend fun deleteTags(noteId: String)

    // ---- links ----

    @Query(
        """
        SELECT DISTINCT n.id AS source_id, n.title AS source_title,
            l.target_heading AS target_heading, l.target_title AS target_title
        FROM note_link l
        INNER JOIN note n ON n.id = l.source_note_id
        WHERE n.is_trashed = 0
            AND n.id != :noteId
            AND (
                l.target_note_id = :noteId
                OR (l.target_note_id IS NULL AND lower(l.target_title) = lower(:title))
            )
        ORDER BY n.updated_at DESC
        """
    )
    fun observeBacklinks(noteId: String, title: String): Flow<List<NoteBacklinkRow>>

    @Query(
        """
        SELECT l.target_note_id AS target_id,
            COALESCE(t.title, l.target_title) AS title,
            l.target_heading AS target_heading,
            t.is_trashed AS target_trashed
        FROM note_link l
        LEFT JOIN note t ON t.id = l.target_note_id
        WHERE l.source_note_id = :noteId
        ORDER BY l.target_title COLLATE NOCASE ASC, l.target_heading ASC
        """
    )
    fun observeOutgoingLinks(noteId: String): Flow<List<NoteOutgoingLinkRow>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLinks(links: List<NoteLinkEntity>)

    @Query("DELETE FROM note_link WHERE source_note_id = :noteId")
    suspend fun deleteLinks(noteId: String)

    @Query(
        """
        UPDATE note_link SET target_note_id = :targetId
        WHERE target_note_id IS NULL AND lower(target_title) = lower(:title)
        """
    )
    suspend fun resolveDanglingLinks(title: String, targetId: String)

    // ---- attachments ----

    @Query("SELECT * FROM note_attachment WHERE note_id = :noteId ORDER BY created_at ASC")
    fun observeAttachments(noteId: String): Flow<List<NoteAttachmentEntity>>

    @Query("SELECT * FROM note_attachment WHERE id = :id")
    suspend fun getAttachment(id: String): NoteAttachmentEntity?

    @Query("SELECT * FROM note_attachment WHERE note_id = :noteId")
    suspend fun listAttachments(noteId: String): List<NoteAttachmentEntity>

    @Upsert
    suspend fun upsertAttachment(attachment: NoteAttachmentEntity)

    @Query("DELETE FROM note_attachment WHERE id = :id")
    suspend fun deleteAttachment(id: String)

    // ---- atomic note + metadata write ----

    @Transaction
    suspend fun replaceNote(
        note: NoteEntity,
        tags: List<NoteTagEntity>,
        links: List<NoteLinkEntity>,
    ) {
        upsertNote(note)
        deleteTags(note.id)
        if (tags.isNotEmpty()) insertTags(tags)
        deleteLinks(note.id)
        if (links.isNotEmpty()) insertLinks(links)
        resolveDanglingLinks(note.title, note.id)
    }

    /**
     * Commits a portable note import in one transaction. Imported rows always use fresh IDs, so
     * this never overwrites an existing note or folder.
     */
    @Transaction
    suspend fun importNotesPackage(
        folders: List<NoteFolderEntity>,
        notes: List<NoteEntity>,
        tags: List<NoteTagEntity>,
        links: List<NoteLinkEntity>,
        attachments: List<NoteAttachmentEntity>,
    ) {
        folders.forEach { upsertFolder(it) }
        notes.forEach { upsertNote(it) }
        if (tags.isNotEmpty()) insertTags(tags)
        if (links.isNotEmpty()) insertLinks(links)
        notes.forEach { resolveDanglingLinks(it.title, it.id) }
        attachments.forEach { upsertAttachment(it) }
    }
}
