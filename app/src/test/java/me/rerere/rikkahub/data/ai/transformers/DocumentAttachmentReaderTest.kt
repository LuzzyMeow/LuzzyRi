package me.rerere.rikkahub.data.ai.transformers

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.util.zip.CRC32
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DocumentAttachmentReaderTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Before
    fun setUp() {
        DocumentAttachmentReader.resetCacheForTests()
    }

    @Test
    fun `zip attachment lists entries and a bounded text preview without raw archive bytes`() {
        val nested = zipBytes("inner.txt" to "nested-content".toByteArray())
        val file = File(folder.root, "sample.zip")
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putText("docs/", "")
            zip.putText("docs/readme.txt", "Hello 压缩包\nworld")
            zip.putBytes("images/pic.bin", ByteArray(1024) { 0xAB.toByte() })
            zip.putBytes("inner.zip", nested)
        }

        val content = DocumentAttachmentReader.read(
            file = file,
            fileName = "sample.zip",
            mime = "application/zip",
            workspacePath = "/upload/sample.zip",
            maxChars = 12_000,
        )

        assertTrue(content.text.contains("[Archive attachment]"))
        assertTrue(content.text.contains("format: zip"))
        assertTrue(content.text.contains("docs/readme.txt"))
        assertTrue(content.text.contains("Hello 压缩包"))
        assertTrue(content.text.contains("nested archive, not expanded"))
        assertTrue(content.text.contains("warning: 1 nested archives were not expanded"))
        assertTrue(content.text.contains("workspace_path: /upload/sample.zip"))
        assertTrue(content.text.length <= 12_000)
        assertFalse(content.text.contains("PK\u0003\u0004"))
        assertFalse(content.text.contains("\uFFFD"))
    }

    @Test
    fun `zip traversal entries and compression bombs are flagged and never previewed`() {
        val file = File(folder.root, "evil.zip")
        val bomb = ByteArray(17 * 1024 * 1024)
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putText("../secret.txt", "TOPSECRET")
            zip.putText("/absolute.txt", "ABSSECRET")
            zip.putText("C:\\evil.txt", "DRIVESECRET")
            zip.putText("safe.txt", "SAFE_CONTENT")
            zip.putBytes("bomb.bin", bomb)
        }

        val content = DocumentAttachmentReader.read(
            file = file,
            fileName = "evil.zip",
            mime = "application/zip",
            workspacePath = "/upload/evil.zip",
            maxChars = 8_000,
        )

        assertTrue(content.text.contains("unsafe path"))
        assertTrue(content.text.contains("unsafe paths (absolute/traversal)"))
        assertTrue(content.text.contains("suspicious compression ratio"))
        assertTrue(content.text.contains("listed but never read"))
        assertTrue(content.text.contains("SAFE_CONTENT"))
        assertFalse(content.text.contains("TOPSECRET"))
        assertFalse(content.text.contains("ABSSECRET"))
        assertFalse(content.text.contains("DRIVESECRET"))
        assertTrue(content.text.length <= 8_000)
    }

    @Test
    fun `zip entry count and listing limits are reported`() {
        val file = File(folder.root, "many.zip")
        ZipOutputStream(file.outputStream()).use { zip ->
            repeat(4_105) { index ->
                zip.putText("entry-$index.txt", "x")
            }
        }

        val content = DocumentAttachmentReader.read(
            file = file,
            fileName = "many.zip",
            mime = "application/zip",
            workspacePath = "/upload/many.zip",
            maxChars = 12_000,
        )

        assertTrue(content.text.contains("scan stopped at 4096 entries"))
        assertTrue(content.text.contains("entries omitted from the listing"))
        assertTrue(content.text.length <= 12_000)
    }

    @Test
    fun `corrupt zip returns an explicit error instead of decoding raw bytes`() {
        val file = File(folder.root, "bad.zip")
        file.writeText("this is not a zip archive")

        val content = DocumentAttachmentReader.read(
            file = file,
            fileName = "bad.zip",
            mime = "application/zip",
            workspacePath = "/upload/bad.zip",
            maxChars = 4_000,
        )

        assertTrue(content.text.startsWith("[ERROR, archive"))
        assertTrue(content.text.contains("Raw bytes were not sent"))
        assertTrue(content.text.contains("/upload/bad.zip"))
        assertFalse(content.text.contains("this is not a zip archive"))
    }

    @Test
    fun `binary files and binary disguised as text are never placed in the prompt`() {
        val bytes = "SECRET_BINARY_PAYLOAD".toByteArray() + ByteArray(64) { 0 } + ByteArray(256) { (it * 37).toByte() }
        val binary = File(folder.root, "blob.bin").apply { writeBytes(bytes) }
        val disguised = File(folder.root, "fake.txt").apply { writeBytes(bytes) }

        val binaryContent = DocumentAttachmentReader.read(
            file = binary,
            fileName = "blob.bin",
            mime = "application/octet-stream",
            workspacePath = "/upload/blob.bin",
        )
        val disguisedContent = DocumentAttachmentReader.read(
            file = disguised,
            fileName = "fake.txt",
            mime = "text/plain",
            workspacePath = "/upload/fake.txt",
        )

        listOf(binaryContent, disguisedContent).forEach { content ->
            assertTrue(content.text.contains("[Binary attachment"))
            assertTrue(content.text.contains("never inserted into the model prompt"))
            assertTrue(content.text.contains("workspace_path: /upload/"))
            assertFalse(content.text.contains("SECRET_BINARY_PAYLOAD"))
        }
    }

    @Test
    fun `text attachments keep unicode and report truncation explicitly`() {
        val short = File(folder.root, "short.txt").apply { writeText("你好，世界\nsecond line") }
        val shortContent = DocumentAttachmentReader.read(
            file = short,
            fileName = "short.txt",
            mime = "text/plain",
            workspacePath = "/upload/short.txt",
        )
        assertEquals("你好，世界\nsecond line", shortContent.text)
        assertFalse(shortContent.truncated)

        val long = File(folder.root, "long.txt").apply { writeText("你好世界".repeat(500)) }
        val longContent = DocumentAttachmentReader.read(
            file = long,
            fileName = "long.txt",
            mime = "text/plain",
            workspacePath = "/upload/long.txt",
            maxChars = 500,
        )
        assertTrue(longContent.truncated)
        assertTrue(longContent.text.startsWith("你好世界"))
        assertTrue(longContent.text.contains("Attachment text truncated"))
        assertTrue(longContent.text.length <= 500)
    }

    @Test
    fun `utf16 and gb18030 text attachments decode without binary garbage`() {
        val utf16Text = "UTF16 文本"
        val utf16Bytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) +
            utf16Text.toByteArray(StandardCharsets.UTF_16LE)
        val utf16 = File(folder.root, "utf16.txt").apply { writeBytes(utf16Bytes) }
        val gbText = "中文内容测试"
        val gbk = File(folder.root, "gbk.txt").apply {
            writeBytes(gbText.toByteArray(Charset.forName("GB18030")))
        }

        val utf16Content = DocumentAttachmentReader.read(utf16, "utf16.txt", "text/plain", "/upload/utf16.txt")
        val gbkContent = DocumentAttachmentReader.read(gbk, "gbk.txt", "text/plain", "/upload/gbk.txt")

        assertTrue(utf16Content.text.contains(utf16Text))
        assertTrue(gbkContent.text.contains(gbText))
        assertFalse(utf16Content.text.contains("\uFFFD"))
        assertFalse(gbkContent.text.contains("\uFFFD"))
    }

    @Test
    fun `text prefix followed by binary payload is never inserted into the prompt`() {
        val bytes = "A".repeat(600).toByteArray() + ByteArray(512) { it.toByte() } +
            "PK\u0003\u0004".toByteArray()
        val file = File(folder.root, "fake.txt").apply { writeBytes(bytes) }

        val content = DocumentAttachmentReader.read(
            file = file,
            fileName = "fake.txt",
            mime = "text/plain",
            workspacePath = "/upload/fake.txt",
        )

        assertTrue(content.text.contains("[Binary attachment"))
        assertTrue(content.text.contains("raw bytes are never inserted"))
        assertFalse(content.text.contains("AAAA"))
    }

    @Test
    fun `bom prefixed binary payload is not treated as text`() {
        val bytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) +
            "B".repeat(300).toByteArray(StandardCharsets.UTF_16LE) +
            ByteArray(512) + "PK\u0003\u0004".toByteArray()
        val file = File(folder.root, "bom-binary.txt").apply { writeBytes(bytes) }

        val content = DocumentAttachmentReader.read(
            file = file,
            fileName = "bom-binary.txt",
            mime = "text/plain",
            workspacePath = "/upload/bom-binary.txt",
        )

        assertTrue(content.text.contains("[Binary attachment"))
        assertFalse(content.text.contains("BBBB"))
    }

    @Test
    fun `duplicate document parts are expanded only once`() {
        val file = File(folder.root, "duplicate.txt").apply { writeText("unique-content") }
        val document = UIMessagePart.Document(
            url = file.toURI().toString(),
            fileName = "duplicate.txt",
            mime = "text/plain",
        )
        val messages = listOf(
            UIMessage(role = MessageRole.USER, parts = listOf(document, document)),
        )

        val result = DocumentAsPromptTransformer.transformDocumentMessages(
            messages = messages,
            resolveFile = { File(URI(it.url).path) },
        )
        val texts = result.single().parts.filterIsInstance<UIMessagePart.Text>().map { it.text }

        assertEquals(1, texts.count { it.contains("unique-content") })
        assertTrue(texts.any { it.contains("Duplicate attachment omitted") })
    }

    @Test
    fun `existing pdf and docx parsing still yields readable text`() {
        val pdfCandidates = listOf(
            File("../document/src/test/resources/pdf/filters_encodings.pdf"),
            File("document/src/test/resources/pdf/filters_encodings.pdf"),
        )
        val pdf = pdfCandidates.firstOrNull { it.isFile }
        assertTrue("PDF fixture not found", pdf != null)

        val pdfContent = DocumentAttachmentReader.read(
            file = pdf!!,
            fileName = "filters_encodings.pdf",
            mime = "application/pdf",
            workspacePath = "/upload/filters_encodings.pdf",
        )
        assertTrue(pdfContent.text.contains("ASCII85 filter"))
        assertFalse(pdfContent.text.contains("%PDF-"))

        val docx = File(folder.root, "hello.docx")
        ZipOutputStream(docx.outputStream()).use { zip ->
            zip.putText(
                "word/document.xml",
                """<w:document xmlns:w="urn:w"><w:body><w:p><w:r><w:t>Hello docx</w:t></w:r></w:p></w:body></w:document>""",
            )
        }
        val docxContent = DocumentAttachmentReader.read(
            file = docx,
            fileName = "hello.docx",
            mime = "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            workspacePath = "/upload/hello.docx",
        )
        assertTrue(docxContent.text.contains("Hello docx"))
    }

    @Test
    fun `tar and tar gz list entries and bounded text previews`() {
        val tarBytes = buildTar(
            TarSpec("docs/", "", '5'),
            TarSpec("docs/note.txt", "tar preview text", '0'),
            TarSpec("big.bin", "BINARY", '0'),
        )
        val tar = File(folder.root, "bundle.tar").apply { writeBytes(tarBytes) }
        val tarGz = File(folder.root, "bundle.tar.gz")
        GZIPOutputStream(FileOutputStream(tarGz)).use { it.write(tarBytes) }

        val tarContent = DocumentAttachmentReader.read(tar, "bundle.tar", "application/x-tar", "/upload/bundle.tar")
        val gzContent = DocumentAttachmentReader.read(tarGz, "bundle.tar.gz", "application/gzip", "/upload/bundle.tar.gz")

        assertTrue(tarContent.text.contains("format: tar"))
        assertTrue(tarContent.text.contains("docs/note.txt"))
        assertTrue(tarContent.text.contains("tar preview text"))
        assertTrue(gzContent.text.contains("format: tar.gz"))
        assertTrue(gzContent.text.contains("docs/note.txt"))
        assertTrue(gzContent.text.contains("tar preview text"))
        assertFalse(gzContent.text.contains("PK\u0003\u0004"))
    }

    @Test
    fun `unsupported archive formats are metadata only and raw bytes are not sent`() {
        val sevenZip = File(folder.root, "pack.7z").apply {
            writeBytes(byteArrayOf(0x37, 0x7A, 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C) + "SECRET_7Z".toByteArray())
        }

        val content = DocumentAttachmentReader.read(
            file = sevenZip,
            fileName = "pack.7z",
            mime = "application/x-7z-compressed",
            workspacePath = "/upload/pack.7z",
        )

        assertTrue(content.text.contains("metadata only"))
        assertTrue(content.text.contains("format: 7z"))
        assertTrue(content.text.contains("Raw bytes were NOT sent"))
        assertFalse(content.text.contains("SECRET_7Z"))
    }

    @Test
    fun `multi-megabyte zip becomes a small prompt instead of the whole archive text`() {
        val file = File(folder.root, "large.zip")
        val payload = ByteArray(2 * 1024 * 1024) { (it * 31).toByte() }
        val crc = CRC32().apply { update(payload) }
        ZipOutputStream(file.outputStream()).use { zip ->
            val entry = ZipEntry("big.bin").apply {
                method = ZipEntry.STORED
                size = payload.size.toLong()
                compressedSize = payload.size.toLong()
                this.crc = crc.value
            }
            zip.putNextEntry(entry)
            zip.write(payload)
            zip.closeEntry()
        }
        val uploadDir = File(folder.root, "upload").apply { mkdirs() }
        val copied = File(uploadDir, "fa0e4f9c.zip").apply { file.copyTo(this, overwrite = true) }
        val message = UIMessage(
            role = MessageRole.USER,
            parts = listOf(
                UIMessagePart.Text("Please inspect this archive"),
                UIMessagePart.Document(copied.toURI().toString(), "large.zip", "application/zip"),
            ),
        )

        val transformed = DocumentAsPromptTransformer.transformDocumentMessages(
            messages = listOf(message),
            resolveFile = { document -> File(URI(document.url)) },
        )

        val parts = transformed.single().parts
        assertEquals(2, parts.size)
        assertTrue(parts.all { it is UIMessagePart.Text })
        val prompt = (parts[1] as UIMessagePart.Text).text
        assertTrue(prompt.contains("<UploadFile name=\"large.zip\" path=\"/upload/fa0e4f9c.zip\""))
        assertTrue(prompt.contains("format: zip"))
        assertTrue(prompt.length < 15_000)
        assertFalse(prompt.contains("\uFFFD"))
    }

    @Test
    fun `document transformer preserves semantic order removes Document parts and is deterministic`() {
        val uploadDir = File(folder.root, "upload").apply { mkdirs() }
        val zip = File(uploadDir, "aaa.zip").apply {
            ZipOutputStream(outputStream()).use { z -> z.putText("note.txt", "zipped note") }
        }
        val txt = File(uploadDir, "bbb.txt").apply { writeText("plain attachment") }
        val message = UIMessage(
            role = MessageRole.USER,
            parts = listOf(
                UIMessagePart.Text("before"),
                UIMessagePart.Document(zip.toURI().toString(), "demo.zip", "application/zip"),
                UIMessagePart.Text("between"),
                UIMessagePart.Document(txt.toURI().toString(), "notes.txt", "text/plain"),
                UIMessagePart.Text("after"),
            ),
        )

        val first = DocumentAsPromptTransformer.transformDocumentMessages(
            messages = listOf(message),
            resolveFile = { document -> File(URI(document.url)) },
        )
        val second = DocumentAsPromptTransformer.transformDocumentMessages(
            messages = listOf(message),
            resolveFile = { document -> File(URI(document.url)) },
        )

        assertEquals(first, second)
        val parts = first.single().parts
        assertEquals(5, parts.size)
        assertTrue(parts.none { it is UIMessagePart.Document })
        assertEquals("before", (parts[0] as UIMessagePart.Text).text)
        assertTrue((parts[1] as UIMessagePart.Text).text.contains("<UploadFile name=\"demo.zip\" path=\"/upload/aaa.zip\""))
        assertTrue((parts[1] as UIMessagePart.Text).text.contains("zipped note"))
        assertEquals("between", (parts[2] as UIMessagePart.Text).text)
        assertTrue((parts[3] as UIMessagePart.Text).text.contains("plain attachment"))
        assertEquals("after", (parts[4] as UIMessagePart.Text).text)
    }

    @Test
    fun `document transformer reports invalid uris and respects the total prompt budget`() {
        val uploadDir = File(folder.root, "upload").apply { mkdirs() }
        val txt = File(uploadDir, "large.txt").apply { writeText("A".repeat(5_000)) }
        val messages = listOf(
            UIMessage(
                role = MessageRole.USER,
                parts = listOf(
                    UIMessagePart.Document(txt.toURI().toString(), "large.txt", "text/plain"),
                    UIMessagePart.Document("not-a-file-uri", "missing.bin", "application/octet-stream"),
                ),
            )
        )

        val transformed = DocumentAsPromptTransformer.transformDocumentMessages(
            messages = messages,
            resolveFile = { document ->
                if (document.url.startsWith("file:")) File(URI(document.url)) else null
            },
            maxTotalChars = 300,
        )

        val parts = transformed.single().parts
        assertTrue(parts.all { it is UIMessagePart.Text })
        val first = (parts[0] as UIMessagePart.Text).text
        assertTrue(first.contains("<UploadFile name=\"large.txt\""))
        assertTrue(first.contains("truncated=\"true\""))
        assertTrue((parts[1] as UIMessagePart.Text).text.contains("invalid file uri"))
        assertFalse(transformed.toString().contains("A".repeat(1_000)))
    }

    @Test
    fun `mixed uploads keep native media and expand only documents with readable upload path`() {
        val uploadDir = File(folder.root, "upload").apply { mkdirs() }
        val archive = File(uploadDir, "压缩测试.zip").apply {
            ZipOutputStream(outputStream()).use { zip -> zip.putText("note.txt", "inside readable archive") }
        }
        val message = UIMessage(
            role = MessageRole.USER,
            parts = listOf(
                UIMessagePart.Image("file:///photo.jpg"),
                UIMessagePart.Audio("file:///voice.mp3"),
                UIMessagePart.Video("file:///clip.mp4"),
                UIMessagePart.Document(archive.toURI().toString(), "压缩测试.zip", "application/zip"),
            ),
        )

        val parts = DocumentAsPromptTransformer.transformDocumentMessages(
            messages = listOf(message),
            resolveFile = { document -> File(URI(document.url)) },
        ).single().parts

        assertEquals(4, parts.size)
        assertEquals(UIMessagePart.Image("file:///photo.jpg"), parts[0])
        assertEquals(UIMessagePart.Audio("file:///voice.mp3"), parts[1])
        assertEquals(UIMessagePart.Video("file:///clip.mp4"), parts[2])
        val prompt = (parts[3] as UIMessagePart.Text).text
        assertTrue(prompt.contains("<UploadFile name=\"压缩测试.zip\" path=\"/upload/压缩测试.zip\""))
        assertTrue(prompt.contains("inside readable archive"))
    }

    private fun ZipOutputStream.putText(name: String, text: String) =
        putBytes(name, text.toByteArray(StandardCharsets.UTF_8))

    private fun ZipOutputStream.putBytes(name: String, bytes: ByteArray) {
        putNextEntry(ZipEntry(name))
        if (bytes.isNotEmpty()) write(bytes)
        closeEntry()
    }

    private fun zipBytes(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private data class TarSpec(val name: String, val content: String, val type: Char)

    private fun buildTar(vararg entries: TarSpec): ByteArray {
        val out = ByteArrayOutputStream()
        entries.forEach { spec ->
            val data = spec.content.toByteArray(StandardCharsets.UTF_8)
            val header = ByteArray(512)
            spec.name.toByteArray(StandardCharsets.UTF_8).copyInto(
                header,
                destinationOffset = 0,
                endIndex = minOf(100, spec.name.toByteArray(StandardCharsets.UTF_8).size),
            )
            writeTarOctal(header, 100, 8, 420)
            writeTarOctal(header, 108, 8, 0)
            writeTarOctal(header, 116, 8, 0)
            writeTarOctal(header, 124, 12, data.size.toLong())
            writeTarOctal(header, 136, 12, 1_700_000_000L)
            header[156] = spec.type.code.toByte()
            "ustar".toByteArray(StandardCharsets.US_ASCII).copyInto(header, 257)
            out.write(header)
            if (data.isNotEmpty()) out.write(data)
            val pad = (512 - data.size % 512) % 512
            out.write(ByteArray(pad))
        }
        out.write(ByteArray(1024))
        return out.toByteArray()
    }

    private fun writeTarOctal(header: ByteArray, offset: Int, length: Int, value: Long) {
        val octal = value.toString(8).padStart(length - 1, '0')
        octal.toByteArray(StandardCharsets.US_ASCII).copyInto(header, offset)
        header[offset + length - 1] = 0
    }
}
