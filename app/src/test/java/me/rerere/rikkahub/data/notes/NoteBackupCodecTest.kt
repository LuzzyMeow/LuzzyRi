package me.rerere.rikkahub.data.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NoteBackupCodecTest {
    @Test
    fun `manifest round trips folders tags and attachment metadata`() {
        val manifest = NoteBackupManifest(
            exportedAt = 1234L,
            folders = listOf(
                NoteBackupFolder(id = "folder", name = "Projects", sortOrder = 2),
            ),
            notes = listOf(
                NoteBackupNote(
                    id = "note",
                    folderId = "folder",
                    title = "Plan",
                    markdownPath = "notes/note.md",
                    tags = listOf("work", "plan"),
                    isPinned = true,
                    createdAt = 10L,
                    updatedAt = 20L,
                ),
            ),
            attachments = listOf(
                NoteBackupAttachment(
                    id = "attachment",
                    noteId = "note",
                    archivePath = "attachments/note/attachment-a.png",
                    displayName = "a.png",
                    mime = "image/png",
                    sizeBytes = 12L,
                ),
            ),
        )

        val encoded = NoteBackupCodec.encodeManifest(manifest)
        val decoded = NoteBackupCodec.decodeManifest(encoded)

        assertEquals(manifest, decoded)
    }

    @Test
    fun `archive paths reject traversal and absolute locations`() {
        assertNull(NoteBackupCodec.normalizeArchivePath("../secret.md"))
        assertNull(NoteBackupCodec.normalizeArchivePath("/etc/passwd"))
        assertNull(NoteBackupCodec.normalizeArchivePath("C:\\secret.md"))
        assertNull(NoteBackupCodec.normalizeArchivePath("notes/../../secret.md"))
        assertEquals(
            "folder/note.md",
            NoteBackupCodec.normalizeArchivePath("./folder\\note.md"),
        )
    }
}
