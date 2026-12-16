package me.rerere.rikkahub.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Local Markdown notes are an offline-first workspace independent from knowledge bases and from
 * NORMAL/RP memory. Knowledge bases only import snapshots of these notes.
 */

@Entity(
    tableName = "note_folder",
    indices = [
        Index("parent_id"),
        Index("sort_order"),
    ],
)
data class NoteFolderEntity(
    @PrimaryKey
    @ColumnInfo("id")
    val id: String,
    @ColumnInfo("parent_id")
    val parentId: String? = null,
    @ColumnInfo("name")
    val name: String,
    @ColumnInfo("sort_order", defaultValue = "0")
    val sortOrder: Int = 0,
    @ColumnInfo("created_at")
    val createdAt: Long,
    @ColumnInfo("updated_at")
    val updatedAt: Long,
)

@Entity(
    tableName = "note",
    indices = [
        Index("folder_id"),
        Index("updated_at"),
        Index("is_trashed"),
        Index("is_pinned"),
    ],
)
data class NoteEntity(
    @PrimaryKey
    @ColumnInfo("id")
    val id: String,
    @ColumnInfo("folder_id")
    val folderId: String? = null,
    @ColumnInfo("title")
    val title: String,
    @ColumnInfo("markdown")
    val markdown: String,
    @ColumnInfo("excerpt")
    val excerpt: String = "",
    @ColumnInfo("is_pinned", defaultValue = "0")
    val isPinned: Boolean = false,
    @ColumnInfo("is_trashed", defaultValue = "0")
    val isTrashed: Boolean = false,
    @ColumnInfo("trashed_at")
    val trashedAt: Long? = null,
    @ColumnInfo("created_at")
    val createdAt: Long,
    @ColumnInfo("updated_at")
    val updatedAt: Long,
) {
    companion object {
        const val MAX_MARKDOWN_LENGTH = 2_000_000
    }
}

@Entity(
    tableName = "note_tag",
    primaryKeys = ["note_id", "tag"],
    foreignKeys = [
        ForeignKey(
            entity = NoteEntity::class,
            parentColumns = ["id"],
            childColumns = ["note_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("tag")],
)
data class NoteTagEntity(
    @ColumnInfo("note_id")
    val noteId: String,
    @ColumnInfo("tag")
    val tag: String,
    @ColumnInfo("created_at")
    val createdAt: Long,
)

/**
 * Outgoing wiki/internal links. `target_note_id` is nullable so dangling [[links]] survive until
 * a note with that title is created or the source note is edited.
 */
@Entity(
    tableName = "note_link",
    foreignKeys = [
        ForeignKey(
            entity = NoteEntity::class,
            parentColumns = ["id"],
            childColumns = ["source_note_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = NoteEntity::class,
            parentColumns = ["id"],
            childColumns = ["target_note_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [
        Index("source_note_id"),
        Index("target_note_id"),
        Index("target_title"),
    ],
)
data class NoteLinkEntity(
    @PrimaryKey
    @ColumnInfo("id")
    val id: String,
    @ColumnInfo("source_note_id")
    val sourceNoteId: String,
    @ColumnInfo("target_note_id")
    val targetNoteId: String? = null,
    @ColumnInfo("target_title")
    val targetTitle: String,
    @ColumnInfo("target_heading")
    val targetHeading: String? = null,
    @ColumnInfo("created_at")
    val createdAt: Long,
)

/**
 * Attachment bytes live in app-private storage under `files/notes/attachments/<noteId>/`.
 * Only metadata is stored in Room so note listing never loads attachment payloads.
 */
@Entity(
    tableName = "note_attachment",
    foreignKeys = [
        ForeignKey(
            entity = NoteEntity::class,
            parentColumns = ["id"],
            childColumns = ["note_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("note_id")],
)
data class NoteAttachmentEntity(
    @PrimaryKey
    @ColumnInfo("id")
    val id: String,
    @ColumnInfo("note_id")
    val noteId: String,
    @ColumnInfo("display_name")
    val displayName: String,
    @ColumnInfo("mime")
    val mime: String? = null,
    @ColumnInfo("size_bytes", defaultValue = "0")
    val sizeBytes: Long = 0L,
    @ColumnInfo("relative_path")
    val relativePath: String,
    @ColumnInfo("created_at")
    val createdAt: Long,
)
