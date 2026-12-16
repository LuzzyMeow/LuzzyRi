package me.rerere.document

import me.rerere.document.pdf.PdfDict
import me.rerere.document.pdf.PdfFile
import me.rerere.document.pdf.PdfName
import me.rerere.document.pdf.PdfStream
import me.rerere.document.pdf.PdfTextExtractor
import java.io.File

/**
 * 一页 PDF 的资源特征，供「是否有文本层」的判定使用。
 *
 * 只读页面资源字典的结构，不解码像素、不解析内容流，代价可忽略。
 *
 * @property hasImage 页面（含其引用的 Form XObject）出现至少一个 `/Subtype /Image` 的 XObject。
 * @property hasFont 页面声明了至少一个字体资源（`/Resources /Font` 非空）。
 */
data class PdfPageResources(
    val hasImage: Boolean,
    val hasFont: Boolean,
)

object PdfParser {
    fun parserPdf(file: File): String {
        val pdf = PdfFile(file.readBytes())
        val extractor = PdfTextExtractor(pdf)
        val pages = pdf.pages()
        if (pages.isEmpty()) throw IllegalStateException("No pages found in PDF")
        val result = StringBuilder()
        pages.forEachIndexed { i, page ->
            result.append("---")
            result.append("Page ${i + 1}:\n")
            val text = try {
                extractor.extract(page)
            } catch (e: Exception) {
                "[Failed to extract text from this page: ${e.message}]"
            }
            result.append(text)
            result.appendLine()
        }
        return result.toString()
    }

    /**
     * 探测每页的资源特征（是否有图像 / 是否有字体）。
     *
     * 用于区分「图片型 PDF（扫描件）」与「真的没有内容的 PDF」：扫描件必然有图像、不需要字体。
     * 解析失败时抛异常，由调用方决定降级（知识库侧会退回 `empty_indexable_text`）。
     */
    fun inspectPageResources(file: File): List<PdfPageResources> {
        val pdf = PdfFile(file.readBytes())
        return pdf.pages().map { page ->
            val resources = pdf.resolve(page["Resources"]) as? PdfDict
            PdfPageResources(
                hasImage = hasImageXObject(pdf, resources, depth = 0),
                hasFont = hasFontResource(pdf, resources),
            )
        }
    }

    /** `/Resources /XObject` 里是否有图像；Form XObject 会继续看它自己的 `/Resources`。 */
    private fun hasImageXObject(pdf: PdfFile, resources: PdfDict?, depth: Int): Boolean {
        if (resources == null || depth > MAX_XOBJECT_DEPTH) return false
        val xobjects = pdf.resolve(resources["XObject"]) as? PdfDict ?: return false
        for (entry in xobjects.map.values) {
            val stream = pdf.resolve(entry) as? PdfStream ?: continue
            val subtype = (pdf.resolve(stream.dict["Subtype"]) as? PdfName)?.name
            if (subtype == "Image") return true
            if (subtype == "Form") {
                val nested = pdf.resolve(stream.dict["Resources"]) as? PdfDict
                if (hasImageXObject(pdf, nested, depth + 1)) return true
            }
        }
        return false
    }

    private fun hasFontResource(pdf: PdfFile, resources: PdfDict?): Boolean {
        if (resources == null) return false
        val fonts = pdf.resolve(resources["Font"]) as? PdfDict ?: return false
        return fonts.map.isNotEmpty()
    }

    /** Form XObject 嵌套深度上限，避免异常 PDF 递归爆炸。 */
    private const val MAX_XOBJECT_DEPTH = 8
}
