package me.rerere.rikkahub.data.files

import org.junit.Assert.assertEquals
import org.junit.Test

class AttachmentMimeTypeTest {
    @Test
    fun `uses concrete provider MIME and lowers its case`() {
        assertEquals(
            "application/pdf",
            resolveAttachmentMimeType("Application/PDF", "application/octet-stream"),
        )
    }

    @Test
    fun `falls back to guessed MIME when provider omits a concrete type`() {
        assertEquals("image/jpeg", resolveAttachmentMimeType(null, "image/jpeg"))
        assertEquals("image/jpeg", resolveAttachmentMimeType("*/*", "image/jpeg"))
        assertEquals("image/jpeg", resolveAttachmentMimeType("application/octet-stream", "IMAGE/JPEG"))
        assertEquals(
            "application/octet-stream",
            resolveAttachmentMimeType(null, null),
        )
    }
}
