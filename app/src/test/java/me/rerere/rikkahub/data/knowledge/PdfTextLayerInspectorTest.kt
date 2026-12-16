package me.rerere.rikkahub.data.knowledge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「图片型 PDF（扫描件）」判定（[PdfTextLayerInspector]）。
 *
 * 关键约束：不能只看「正文为空」就断言扫描件——空 PDF、纯空白页的正文也是空的，但它们该走
 * [KnowledgeErrorCode.EMPTY_INDEXABLE_TEXT]。扫描件必须同时具备「页面有图像」+「页面无字体」。
 */
class PdfTextLayerInspectorTest {

    private fun page(hasImage: Boolean, hasFont: Boolean) =
        PdfTextLayerInspector.PageResources(hasImage = hasImage, hasFont = hasFont)

    // ------------------------------------------------------------------ 扫描件

    @Test
    fun `image pages without fonts are a scanned pdf`() {
        assertTrue(
            PdfTextLayerInspector.isScannedPdf(
                hasIndexableText = false,
                pages = listOf(page(hasImage = true, hasFont = false), page(hasImage = true, hasFont = false)),
            ),
        )
    }

    @Test
    fun `mixed pages where at least one has an image and none has fonts still counts`() {
        assertTrue(
            PdfTextLayerInspector.isScannedPdf(
                hasIndexableText = false,
                pages = listOf(page(hasImage = false, hasFont = false), page(hasImage = true, hasFont = false)),
            ),
        )
    }

    // ------------------------------------------------------------------ 不是扫描件

    @Test
    fun `pages with a text layer are never a scanned pdf`() {
        // 有可索引正文 → 不是扫描件，哪怕页面同时插了图。
        assertFalse(
            PdfTextLayerInspector.isScannedPdf(
                hasIndexableText = true,
                pages = listOf(page(hasImage = true, hasFont = true)),
            ),
        )
    }

    @Test
    fun `pages with fonts but no images are not a scanned pdf`() {
        // 文字型 PDF 但提取失败：有字体、没图 → 该报 empty_indexable_text 而不是扫描件。
        assertFalse(
            PdfTextLayerInspector.isScannedPdf(
                hasIndexableText = false,
                pages = listOf(page(hasImage = false, hasFont = true)),
            ),
        )
    }

    @Test
    fun `blank pdf without any resources is not a scanned pdf`() {
        // 空文档 / 纯空白页：没有图像也没有字体。
        assertFalse(
            PdfTextLayerInspector.isScannedPdf(
                hasIndexableText = false,
                pages = listOf(page(hasImage = false, hasFont = false)),
            ),
        )
    }

    @Test
    fun `pages that both draw images and declare fonts are not a scanned pdf`() {
        // 图文混排且提取失败：不能只凭「有图」就判扫描件。
        assertFalse(
            PdfTextLayerInspector.isScannedPdf(
                hasIndexableText = false,
                pages = listOf(page(hasImage = true, hasFont = true)),
            ),
        )
    }

    @Test
    fun `no page information falls back to not scanned`() {
        // 探测不到页面结构时不下「扫描件」结论，交给 empty_indexable_text。
        assertFalse(PdfTextLayerInspector.isScannedPdf(hasIndexableText = false, pages = emptyList()))
    }

    // ------------------------------------------------------------------ 错误码与文案

    @Test
    fun `scanned pdf error code has its own stable string`() {
        assertEquals("scanned_pdf_no_text", KnowledgeErrorCode.SCANNED_PDF_NO_TEXT.code)
        assertEquals(
            KnowledgeErrorCode.SCANNED_PDF_NO_TEXT,
            KnowledgeErrorCode.fromCode("scanned_pdf_no_text"),
        )
    }

    @Test
    fun `scanned pdf message is actionable and mentions ocr`() {
        val message = KnowledgeErrorCode.SCANNED_PDF_NO_TEXT.userMessage()
        assertTrue("message must mention OCR: $message", message.contains("OCR"))
        assertTrue("message must say it is a scanned pdf: $message", message.contains("扫描件"))
    }

    @Test
    fun `context overflow code is stable and readable`() {
        assertEquals("embedding_context_overflow", KnowledgeErrorCode.EMBEDDING_CONTEXT_OVERFLOW.code)
        val message = KnowledgeErrorCode.EMBEDDING_CONTEXT_OVERFLOW.userMessage()
        assertTrue("message must mention context: $message", message.contains("上下文"))
    }
}
