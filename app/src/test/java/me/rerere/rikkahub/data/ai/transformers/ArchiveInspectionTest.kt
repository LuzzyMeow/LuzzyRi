package me.rerere.rikkahub.data.ai.transformers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ArchiveInspectionTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Before
    fun setUp() {
        DocumentAttachmentReader.resetCacheForTests()
    }

    @Test
    fun `structured zip inspection exposes entries warnings and bounded text and image previews`() {
        val pngMagic = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(32)
        val file = File(folder.root, "mixed.zip")
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putBytes("notes/hello.txt", "hello structured archive".toByteArray())
            zip.putBytes("pictures/pic.png", pngMagic)
            zip.putBytes("inner.zip", zipBytes("inner.txt" to "nested".toByteArray()))
            zip.putBytes("../evil.txt", "TOPSECRET".toByteArray())
            zip.putBytes("/absolute.txt", "ABS".toByteArray())
            zip.putBytes("bomb.bin", ByteArray(17 * 1024 * 1024))
            zip.putBytes("long.txt", "A".repeat(20_000).toByteArray())
        }

        val withoutImages = DocumentAttachmentReader.inspectArchive(
            file = file,
            fileName = "mixed.zip",
            mime = "application/zip",
            includeImagePreviews = false,
        )
        assertEquals("zip", withoutImages.format)
        assertEquals(7, withoutImages.totalEntries)
        assertEquals(7, withoutImages.entries.size)
        assertTrue(withoutImages.entries.first { it.name == "../evil.txt" }.unsafePath)
        assertTrue(withoutImages.entries.first { it.name == "inner.zip" }.nestedArchive)
        assertTrue(withoutImages.entries.first { it.name == "bomb.bin" }.suspiciousRatio)
        assertTrue(withoutImages.warnings.any { it.contains("unsafe paths (absolute/traversal)") })
        assertTrue(withoutImages.warnings.any { it.contains("nested archives were not expanded") })
        assertTrue(withoutImages.warnings.any { it.contains("suspicious compression ratio") })
        assertTrue(withoutImages.previews.any { it.kind == "text" && it.name == "notes/hello.txt" })
        assertTrue(withoutImages.previews.any { it.kind == "text" && it.name == "long.txt" && it.truncated })
        assertFalse(withoutImages.previews.any { it.kind == "image" })
        assertFalse(withoutImages.toString().contains("TOPSECRET"))

        val withImages = DocumentAttachmentReader.inspectArchive(
            file = file,
            fileName = "mixed.zip",
            mime = "application/zip",
            includeImagePreviews = true,
        )
        val image = withImages.previews.single { it.kind == "image" }
        assertEquals("pictures/pic.png", image.name)
        assertNotNull(image.imageBytes)
        assertTrue(image.imageBytes!!.isNotEmpty())
        assertTrue(withImages.previews.filter { it.kind == "text" }.all { (it.text?.length ?: 0) <= 4_000 })
    }

    @Test
    fun `zip listing is capped at one hundred entries while scan count remains accurate`() {
        val file = File(folder.root, "many.zip")
        ZipOutputStream(file.outputStream()).use { zip ->
            repeat(110) { index -> zip.putBytes("entry-$index.txt", "x".toByteArray()) }
        }
        val inspection = DocumentAttachmentReader.inspectArchive(file, "many.zip", "application/zip")
        assertEquals(110, inspection.totalEntries)
        assertEquals(100, inspection.entries.size)
        assertEquals(10, inspection.listingOmitted)
        assertTrue(inspection.warnings.any { it.contains("10 entries omitted from the listing") })
    }

    @Test
    fun `tar and tar gz inspect entries previews unsafe paths and size limits`() {
        val pngMagic = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(32)
        val tarBytes = buildTar(
            TarSpec("docs/", ByteArray(0), '5'),
            TarSpec("docs/note.txt", "tar preview text".toByteArray(), '0'),
            TarSpec("pictures/pic.png", pngMagic, '0'),
            TarSpec("../evil.txt", "TOPSECRET".toByteArray(), '0'),
            TarSpec("inner.zip", byteArrayOf(1, 2, 3), '0'),
        )
        val tar = File(folder.root, "bundle.tar").apply { writeBytes(tarBytes) }
        val tarGz = File(folder.root, "bundle.tar.gz")
        GZIPOutputStream(FileOutputStream(tarGz)).use { it.write(tarBytes) }

        val tarInspection = DocumentAttachmentReader.inspectArchive(
            tar, "bundle.tar", "application/x-tar", includeImagePreviews = true,
        )
        assertEquals("tar", tarInspection.format)
        assertEquals(5, tarInspection.totalEntries)
        assertTrue(tarInspection.entries.first { it.name == "../evil.txt" }.unsafePath)
        assertTrue(tarInspection.entries.first { it.name == "inner.zip" }.nestedArchive)
        assertTrue(tarInspection.previews.any { it.kind == "text" && it.text == "tar preview text" })
        assertTrue(tarInspection.previews.any { it.kind == "image" && it.imageBytes?.isNotEmpty() == true })
        assertTrue(tarInspection.warnings.any { it.contains("unsafe paths were listed but never read") })

        val gzInspection = DocumentAttachmentReader.inspectArchive(
            tarGz, "bundle.tar.gz", "application/gzip", includeImagePreviews = false,
        )
        assertEquals("tar.gz", gzInspection.format)
        assertTrue(gzInspection.entries.any { it.name == "docs/note.txt" })
        assertTrue(gzInspection.previews.any { it.text == "tar preview text" })

        val oversizedHeader = buildTarHeader("giant.bin", 300L * 1024 * 1024)
        val oversized = File(folder.root, "giant.tar").apply { writeBytes(oversizedHeader) }
        val oversizedInspection = DocumentAttachmentReader.inspectArchive(
            oversized, "giant.tar", "application/x-tar",
        )
        assertEquals(1, oversizedInspection.totalEntries)
        assertTrue(oversizedInspection.entries.single().oversized)
        assertTrue(oversizedInspection.warnings.any { it.contains("entries exceed") })
        assertTrue(oversizedInspection.warnings.any { it.contains("declared uncompressed size exceeds") })
        assertTrue(oversizedInspection.previews.isEmpty())
    }

    @Test
    fun `gzip text previews truncate and binary gzip stays metadata only`() {
        val textGz = File(folder.root, "note.txt.gz")
        GZIPOutputStream(FileOutputStream(textGz)).use { it.write("A".repeat(20_000).toByteArray()) }
        val textInspection = DocumentAttachmentReader.inspectArchive(
            textGz, "note.txt.gz", "application/gzip",
        )
        assertEquals("gzip", textInspection.format)
        assertEquals(ArchiveGzipVariant.TEXT, textInspection.gzipVariant)
        assertFalse(textInspection.metadataOnly)
        assertEquals("note.txt", textInspection.entries.single().name)
        val preview = textInspection.previews.single()
        assertEquals("text", preview.kind)
        assertEquals(4_000, preview.text!!.length)
        assertTrue(preview.truncated)

        val binaryGz = File(folder.root, "blob.bin.gz")
        GZIPOutputStream(FileOutputStream(binaryGz)).use { output ->
            output.write(ByteArray(2048) { (it % 256).toByte() })
        }
        val binaryInspection = DocumentAttachmentReader.inspectArchive(
            binaryGz, "blob.bin.gz", "application/gzip",
        )
        assertEquals(ArchiveGzipVariant.BINARY, binaryInspection.gzipVariant)
        assertTrue(binaryInspection.metadataOnly)
        assertEquals("binary", binaryInspection.entries.single().kind)
        assertTrue(binaryInspection.previews.isEmpty())
    }

    @Test
    fun `unsupported archive formats report metadata and signature warnings without extracting`() {
        val sevenZip = File(folder.root, "pack.7z").apply {
            writeBytes(byteArrayOf(0x37, 0x7A, 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C) + "SECRET_7Z".toByteArray())
        }
        val inspection = DocumentAttachmentReader.inspectArchive(
            sevenZip, "pack.7z", "application/x-7z-compressed",
        )
        assertEquals("7z", inspection.format)
        assertTrue(inspection.metadataOnly)
        assertTrue(inspection.entries.isEmpty())
        assertTrue(inspection.warnings.isEmpty())
        assertFalse(inspection.toString().contains("SECRET_7Z"))

        val fakeRar = File(folder.root, "fake.rar").apply { writeText("not rar") }
        val rarInspection = DocumentAttachmentReader.inspectArchive(
            fakeRar, "fake.rar", "application/vnd.rar",
        )
        assertEquals("rar", rarInspection.format)
        assertTrue(rarInspection.metadataOnly)
        assertTrue(rarInspection.warnings.single().contains("file signature does not match"))

        val prompt = DocumentAttachmentReader.read(
            file = sevenZip,
            fileName = "pack.7z",
            mime = "application/x-7z-compressed",
            workspacePath = "/upload/pack.7z",
        )
        assertTrue(prompt.text.contains("[Archive attachment (metadata only)]"))
        assertTrue(prompt.text.contains("format: 7z"))
        assertFalse(prompt.text.contains("SECRET_7Z"))
    }

    @Test
    fun `zip corruption and oversized archive errors stay explicit`() {
        val corrupt = File(folder.root, "bad.zip").apply { writeText("not a zip") }
        val inspection = DocumentAttachmentReader.inspectArchive(
            corrupt, "bad.zip", "application/zip", displayPath = "/upload/bad.zip",
        )
        assertTrue(inspection.error.orEmpty().contains("[ERROR, archive"))
        assertTrue(inspection.error.orEmpty().contains("Raw bytes were not sent"))
        assertTrue(inspection.error.orEmpty().contains("/upload/bad.zip"))
        assertTrue(inspection.entries.isEmpty())
    }

    private fun ZipOutputStream.putBytes(name: String, bytes: ByteArray) {
        putNextEntry(ZipEntry(name))
        if (bytes.isNotEmpty()) write(bytes)
        closeEntry()
    }

    private fun zipBytes(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            entries.forEach { (name, bytes) -> zip.putBytes(name, bytes) }
        }
        return out.toByteArray()
    }

    private data class TarSpec(val name: String, val content: ByteArray, val type: Char)

    private fun buildTar(vararg entries: TarSpec): ByteArray {
        val out = ByteArrayOutputStream()
        entries.forEach { spec ->
            val header = ByteArray(512)
            spec.name.toByteArray(StandardCharsets.UTF_8).copyInto(
                header,
                destinationOffset = 0,
                endIndex = minOf(100, spec.name.toByteArray(StandardCharsets.UTF_8).size),
            )
            writeTarOctal(header, 100, 8, 420)
            writeTarOctal(header, 124, 12, spec.content.size.toLong())
            writeTarOctal(header, 136, 12, 1_700_000_000L)
            header[156] = spec.type.code.toByte()
            "ustar".toByteArray(StandardCharsets.US_ASCII).copyInto(header, 257)
            out.write(header)
            if (spec.content.isNotEmpty()) out.write(spec.content)
            out.write(ByteArray((512 - spec.content.size % 512) % 512))
        }
        out.write(ByteArray(1024))
        return out.toByteArray()
    }

    private fun buildTarHeader(name: String, size: Long): ByteArray {
        val header = ByteArray(512)
        name.toByteArray(StandardCharsets.UTF_8).copyInto(header, endIndex = minOf(100, name.length))
        writeTarOctal(header, 100, 8, 420)
        writeTarOctal(header, 124, 12, size)
        writeTarOctal(header, 136, 12, 1_700_000_000L)
        header[156] = '0'.code.toByte()
        "ustar".toByteArray(StandardCharsets.US_ASCII).copyInto(header, 257)
        return header
    }

    private fun writeTarOctal(header: ByteArray, offset: Int, length: Int, value: Long) {
        val octal = value.toString(8).padStart(length - 1, '0')
        octal.toByteArray(StandardCharsets.US_ASCII).copyInto(header, offset)
        header[offset + length - 1] = 0
    }
}
