package me.rerere.rikkahub.data.notes

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.InputStream

const val NOTE_BACKUP_FORMAT = "luzzi-note-backup"
const val NOTE_BACKUP_VERSION = 1

@Serializable
data class NoteBackupManifest(
    val format: String = NOTE_BACKUP_FORMAT,
    val version: Int = NOTE_BACKUP_VERSION,
    val exportedAt: Long,
    val folders: List<NoteBackupFolder> = emptyList(),
    val notes: List<NoteBackupNote> = emptyList(),
    val attachments: List<NoteBackupAttachment> = emptyList(),
)

@Serializable
data class NoteBackupFolder(
    val id: String,
    val parentId: String? = null,
    val name: String,
    val sortOrder: Int = 0,
)

@Serializable
data class NoteBackupNote(
    val id: String,
    val folderId: String? = null,
    val title: String,
    val markdownPath: String,
    val tags: List<String> = emptyList(),
    val isPinned: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
data class NoteBackupAttachment(
    val id: String,
    val noteId: String,
    val archivePath: String,
    val displayName: String,
    val mime: String? = null,
    val sizeBytes: Long = 0L,
)

data class NoteExportStats(
    val notes: Int,
    val folders: Int,
    val attachments: Int,
)

data class NoteImportStats(
    val notes: Int,
    val folders: Int,
    val attachments: Int,
)

/**
 * A provider-neutral view of files chosen through SAF. [open] is lazy so unreferenced files in an
 * imported folder are never read into memory.
 */
data class NoteImportTree(
    val rootName: String? = null,
    val directories: List<String> = emptyList(),
    val entries: List<NoteImportEntry> = emptyList(),
)

data class NoteImportEntry(
    val relativePath: String,
    val displayName: String,
    val mime: String? = null,
    val open: () -> InputStream?,
)

object NoteBackupCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encodeManifest(manifest: NoteBackupManifest): String {
        return json.encodeToString(NoteBackupManifest.serializer(), manifest)
    }

    fun decodeManifest(raw: String): NoteBackupManifest {
        return json.decodeFromString(NoteBackupManifest.serializer(), raw)
    }

    /**
     * Normalizes a ZIP path and returns null for absolute paths, drive-prefixed paths, control
     * characters and any `..` traversal segment.
     */
    fun normalizeArchivePath(raw: String): String? {
        val replaced = raw.replace('\\', '/')
        if (replaced.isBlank()) return null
        if (replaced.startsWith('/')) return null
        if (Regex("""^[A-Za-z]:""").containsMatchIn(replaced)) return null
        if (replaced.any { it == '\u0000' || it == '\r' || it == '\n' }) return null
        val parts = ArrayList<String>()
        replaced.split('/').forEach { part ->
            when (part) {
                "", "." -> Unit
                ".." -> return null
                else -> {
                    if (part.length > 255) return null
                    parts += part
                }
            }
        }
        if (parts.isEmpty()) return null
        return parts.joinToString("/")
    }
}
