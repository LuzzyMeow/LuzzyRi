package me.rerere.rikkahub.data.knowledge

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「扫描件判定」的结构探测端到端测试：用最小但合法的 PDF 字节走
 * `KnowledgeParser.parse` → `PdfParser.inspectPageResources` → `PdfTextLayerInspector`。
 *
 * 目的：证明判定不是只靠「正文为空」，而是真的读到了页面资源里的 `/Subtype /Image` 与 `/Font`。
 */
class KnowledgeParserScannedPdfTest {

    private fun tempPdf(name: String, bytes: ByteArray): File {
        val file = File.createTempFile("kb-scan-", "-$name.pdf")
        file.deleteOnExit()
        file.writeBytes(bytes)
        return file
    }

    private fun bytes(s: String) = s.toByteArray(Charsets.US_ASCII)

    /** 图片型 PDF（扫描件特征）：页面资源只有 `/XObject /Im1`（`/Subtype /Image`），没有 `/Font`。 */
    private fun imageOnlyPdf(): ByteArray = bytes(
        """
        %PDF-1.4
        1 0 obj
        << /Type /Catalog /Pages 2 0 R >>
        endobj
        2 0 obj
        << /Type /Pages /Kids [3 0 R] /Count 1 >>
        endobj
        3 0 obj
        << /Type /Page /Parent 2 0 R /MediaBox [0 0 100 100] /Resources << /XObject << /Im1 4 0 R >> >> /Contents 5 0 R >>
        endobj
        4 0 obj
        << /Type /XObject /Subtype /Image /Width 1 /Height 1 /ColorSpace /DeviceGray /BitsPerComponent 8 /Length 1 >>
        stream
        0
        endstream
        endobj
        5 0 obj
        << /Length 30 >>
        stream
        q 100 0 0 100 0 0 cm /Im1 Do Q
        endstream
        endobj
        trailer
        << /Root 1 0 R >>
        %%EOF
        """.trimIndent(),
    )

    /** 空白页 PDF：页面没有任何 `/XObject` 也没有 `/Font`。 */
    private fun blankPdf(): ByteArray = bytes(
        """
        %PDF-1.4
        1 0 obj
        << /Type /Catalog /Pages 2 0 R >>
        endobj
        2 0 obj
        << /Type /Pages /Kids [3 0 R] /Count 1 >>
        endobj
        3 0 obj
        << /Type /Page /Parent 2 0 R /MediaBox [0 0 100 100] /Resources << >> >>
        endobj
        trailer
        << /Root 1 0 R >>
        %%EOF
        """.trimIndent(),
    )

    @Test
    fun `image only pdf is probed as image without fonts`() {
        val file = tempPdf("image-only", imageOnlyPdf())
        val pages = me.rerere.document.PdfParser.inspectPageResources(file)

        assertEquals(1, pages.size)
        assertTrue("page must expose an image XObject", pages[0].hasImage)
        assertFalse("image only page must not declare fonts", pages[0].hasFont)
    }

    @Test
    fun `blank pdf is probed as neither image nor font`() {
        val file = tempPdf("blank", blankPdf())
        val pages = me.rerere.document.PdfParser.inspectPageResources(file)

        assertEquals(1, pages.size)
        assertFalse(pages[0].hasImage)
        assertFalse(pages[0].hasFont)
    }

    @Test
    fun `parser reports scanned_pdf_no_text for an image only pdf`() {
        val file = tempPdf("scan", imageOnlyPdf())
        val result = KnowledgeParser().parse(file, "scanned.pdf")

        assertTrue("expected failure, was $result", result is KnowledgeParseResult.Failure)
        val failure = result as KnowledgeParseResult.Failure
        assertEquals(KnowledgeErrorCode.SCANNED_PDF_NO_TEXT, failure.code)
        // UI 直接显示 errorMessage，必须是用户能看懂的中文文案。
        assertTrue("message must mention OCR: ${failure.message}", failure.message.contains("OCR"))
    }

    @Test
    fun `parser reports empty_indexable_text for a blank pdf without images`() {
        val file = tempPdf("blank", blankPdf())
        val result = KnowledgeParser().parse(file, "blank.pdf")

        assertTrue(result is KnowledgeParseResult.Failure)
        val failure = result as KnowledgeParseResult.Failure
        assertEquals(KnowledgeErrorCode.EMPTY_INDEXABLE_TEXT, failure.code)
    }

    @Test
    fun `corrupt pdf bytes still fail as parse_failed`() {
        val file = tempPdf("broken", bytes("this is not a pdf"))
        val result = KnowledgeParser().parse(file, "broken.pdf")

        assertTrue(result is KnowledgeParseResult.Failure)
        assertEquals(KnowledgeErrorCode.PARSE_FAILED, (result as KnowledgeParseResult.Failure).code)
    }
}
