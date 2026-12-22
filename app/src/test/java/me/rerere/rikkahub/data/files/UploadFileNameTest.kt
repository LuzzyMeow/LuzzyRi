package me.rerere.rikkahub.data.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class UploadFileNameTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `sanitizes paths control characters reserved characters and length`() {
        assertEquals("evil.txt", FileUtils.sanitizeUploadFileName("../dir/evil\u0000.txt"))
        assertEquals("file.txt", FileUtils.sanitizeUploadFileName("C:\\temp\\..\\file.txt"))
        assertEquals("a_b_c_.txt", FileUtils.sanitizeUploadFileName("a:b*c?.txt"))
        assertEquals("file", FileUtils.sanitizeUploadFileName(".."))
        assertEquals("file", FileUtils.sanitizeUploadFileName(""))
        assertEquals("photo.png", FileUtils.sanitizeUploadFileName("photo", "image/png"))

        val longName = "a".repeat(200) + ".docx"
        val sanitized = FileUtils.sanitizeUploadFileName(longName)
        assertTrue(sanitized.length <= FileUtils.MAX_UPLOAD_FILE_NAME_CHARS)
        assertTrue(sanitized.endsWith(".docx"))
        assertFalse(sanitized.contains('/') || sanitized.contains('\\'))

        val longUnicode = FileUtils.sanitizeUploadFileName("测".repeat(200) + ".pdf")
        assertTrue(longUnicode.toByteArray(Charsets.UTF_8).size <= 220)
        assertTrue(longUnicode.endsWith(".pdf"))
    }

    @Test
    fun `collisions keep a readable suffix before the extension`() {
        assertEquals("report-1.pdf", FileUtils.sanitizeUploadFileName("report.pdf", conflictIndex = 1))
        assertEquals("archive-1.tar.gz", FileUtils.sanitizeUploadFileName("archive.tar.gz", conflictIndex = 1))
        assertEquals(
            "报告-2.docx",
            FileUtils.sanitizeUploadFileName("报告.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", conflictIndex = 2),
        )
    }

    @Test
    fun `allocates unique files atomically without overwriting existing uploads`() {
        val dir = folder.newFolder("upload")
        val first = FileUtils.allocateSafeUploadFile(dir, "report.pdf", null)
        val second = FileUtils.allocateSafeUploadFile(dir, "report.pdf", null)
        val third = FileUtils.allocateSafeUploadFile(dir, "report.pdf", null)
        assertEquals("report.pdf", first.name)
        assertEquals("report-1.pdf", second.name)
        assertEquals("report-2.pdf", third.name)
        assertEquals(3, dir.listFiles()!!.size)
    }

    @Test
    fun `safe upload files stay inside the managed upload folder`() {
        val filesDir = folder.newFolder("files")
        val uploadDir = File(filesDir, FileFolders.UPLOAD).apply { mkdirs() }
        val file = FileUtils.allocateSafeUploadFile(uploadDir, "../evil/report.pdf", "application/pdf")
        assertEquals("report.pdf", file.name)
        assertEquals("upload/report.pdf", FileUtils.getRelativePathInFilesDir(filesDir, file))
        assertEquals("upload/report.pdf", FileUtils.buildRelativePath(FileFolders.UPLOAD, file))
        assertEquals(file.canonicalPath, File(uploadDir, "report.pdf").canonicalPath)
    }

    @Test
    fun `infers mime types from file names`() {
        assertEquals("image/jpeg", FileUtils.inferMimeTypeFromFileName("photo.JPG"))
        assertEquals("audio/mp4", FileUtils.inferMimeTypeFromFileName("voice.m4a"))
        assertEquals("video/mp4", FileUtils.inferMimeTypeFromFileName("clip.MP4"))
        assertEquals("application/zip", FileUtils.inferMimeTypeFromFileName("pack.zip"))
        assertEquals("application/java-archive", FileUtils.inferMimeTypeFromFileName("app.jar"))
        assertEquals("application/vnd.android.package-archive", FileUtils.inferMimeTypeFromFileName("app.apk"))
        assertEquals("application/zip", FileUtils.inferMimeTypeFromFileName("package.whl"))
        assertEquals("application/x-tar", FileUtils.inferMimeTypeFromFileName("bundle.tar"))
        assertEquals("application/gzip", FileUtils.inferMimeTypeFromFileName("bundle.tar.gz"))
        assertEquals("application/x-7z-compressed", FileUtils.inferMimeTypeFromFileName("pack.7z"))
        assertEquals("application/vnd.rar", FileUtils.inferMimeTypeFromFileName("pack.rar"))
        assertEquals("text/markdown", FileUtils.inferMimeTypeFromFileName("README.md"))
        assertNull(FileUtils.inferMimeTypeFromFileName("blob.unknown"))
        assertTrue(FileUtils.isArchiveFileName("bundle.tar.gz"))
        assertTrue(FileUtils.isArchiveFileName("data.XZ"))
        assertFalse(FileUtils.isArchiveFileName("notes.md"))
    }

    @Test
    fun `resolves generic missing and wrong text plain mime from name or sniffing`() {
        assertEquals("image/jpeg", FileUtils.resolveUploadMimeType("photo.jpg", "text/plain"))
        assertEquals("audio/mpeg", FileUtils.resolveUploadMimeType("sound.mp3", null, "application/octet-stream"))
        assertEquals("application/zip", FileUtils.resolveUploadMimeType("pack.zip", "application/octet-stream"))
        assertEquals("application/pdf", FileUtils.resolveUploadMimeType("report.pdf", "application/pdf", "image/png"))
        assertEquals("image/png", FileUtils.resolveUploadMimeType("blob.unknown", "text/plain", "image/png"))
        assertEquals(
            "application/octet-stream",
            FileUtils.resolveUploadMimeType("blob.unknown", "application/octet-stream", "application/octet-stream"),
        )
        assertEquals("text/plain", FileUtils.resolveUploadMimeType("camera.agc", "text/plain", "text/plain"))
    }
}
