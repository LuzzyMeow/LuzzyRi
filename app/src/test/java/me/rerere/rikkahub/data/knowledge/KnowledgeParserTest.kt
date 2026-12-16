package me.rerere.rikkahub.data.knowledge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * [KnowledgeParser] 与扩展名判定（[kindOf]）的行为，对齐 `docs/knowledge-base-design.md` §5.1 / §5.3 / §5.4。
 *
 * 测试用真实文件（[TemporaryFolder] 自动清理）而不是 mock：`document` 模块的解析器都是 Kotlin
 * `object`，且项目没有 mockk/mockito（`app/build.gradle.kts` 只有 junit + coroutines-test），
 * 因此失败路径通过**构造损坏 / 结构缺失的真实文件**触发，与生产路径完全一致。
 */
class KnowledgeParserTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val parser = KnowledgeParser()

    // ================================================================== 扩展名判定
    //
    // kindOf() 是解析器分派的入口，覆盖 §5.1 格式矩阵全部行。

    @Test
    fun `plain text families map to TXT`() {
        assertEquals(KnowledgeFileKind.TXT, kindOf("a.txt"))
        assertEquals(KnowledgeFileKind.TXT, kindOf("a.text"))
        assertEquals(KnowledgeFileKind.TXT, kindOf("NOTES.TXT"))
    }

    @Test
    fun `markdown families map to MARKDOWN`() {
        assertEquals(KnowledgeFileKind.MARKDOWN, kindOf("readme.md"))
        assertEquals(KnowledgeFileKind.MARKDOWN, kindOf("guide.markdown"))
        assertEquals(KnowledgeFileKind.MARKDOWN, kindOf("Guide.Markdown"))
    }

    @Test
    fun `csv and tsv map to CSV`() {
        assertEquals(KnowledgeFileKind.CSV, kindOf("data.csv"))
        assertEquals(KnowledgeFileKind.CSV, kindOf("data.tsv"))
        assertEquals(KnowledgeFileKind.CSV, kindOf("DATA.CSV"))
    }

    @Test
    fun `document formats map to their own kinds`() {
        assertEquals(KnowledgeFileKind.PDF, kindOf("paper.pdf"))
        assertEquals(KnowledgeFileKind.DOCX, kindOf("spec.docx"))
        assertEquals(KnowledgeFileKind.XLSX, kindOf("budget.xlsx"))
        assertEquals(KnowledgeFileKind.PPTX, kindOf("deck.pptx"))
        assertEquals(KnowledgeFileKind.EPUB, kindOf("book.epub"))
        assertEquals(KnowledgeFileKind.PDF, kindOf("Paper.PDF"))
    }

    @Test
    fun `legacy office family maps to LEGACY_OFFICE`() {
        listOf("doc", "xls", "ppt", "rtf", "odt", "ods", "odp").forEach { ext ->
            assertEquals(".$ext", KnowledgeFileKind.LEGACY_OFFICE, kindOf("file.$ext"))
        }
        assertEquals(KnowledgeFileKind.LEGACY_OFFICE, kindOf("OLD.DOC"))
    }

    @Test
    fun `html is explicitly unsupported in P1`() {
        assertEquals(KnowledgeFileKind.UNSUPPORTED, kindOf("page.html"))
        assertEquals(KnowledgeFileKind.UNSUPPORTED, kindOf("page.htm"))
    }

    @Test
    fun `images audio and video are unsupported`() {
        listOf("png", "jpg", "jpeg", "webp", "mp3", "wav", "mp4", "mov").forEach { ext ->
            assertEquals(".$ext", KnowledgeFileKind.UNSUPPORTED, kindOf("media.$ext"))
        }
    }

    @Test
    fun `unknown and missing extensions are unsupported`() {
        assertEquals(KnowledgeFileKind.UNSUPPORTED, kindOf("archive.zip"))
        assertEquals(KnowledgeFileKind.UNSUPPORTED, kindOf("noextension"))
        assertEquals(KnowledgeFileKind.UNSUPPORTED, kindOf(""))
        // 以点开头的隐藏文件按「无扩展名」处理
        assertEquals(KnowledgeFileKind.UNSUPPORTED, kindOf(".gitignore"))
        // 结尾是点的空扩展名
        assertEquals(KnowledgeFileKind.UNSUPPORTED, kindOf("trailingdot."))
    }

    @Test
    fun `path separators and directories are ignored`() {
        assertEquals(KnowledgeFileKind.PDF, kindOf("/sdcard/Documents/paper.pdf"))
        assertEquals(KnowledgeFileKind.DOCX, kindOf("C:\\Users\\me\\spec.docx"))
        // 目录名里带点不能干扰判定
        assertEquals(KnowledgeFileKind.TXT, kindOf("v1.2/notes.txt"))
    }

    @Test
    fun `extensionOf lowercases and strips the dot`() {
        assertEquals("pdf", extensionOf("Paper.PDF"))
        assertEquals("md", extensionOf("a/b/c.md"))
        assertEquals("", extensionOf("noextension"))
        assertEquals("", extensionOf(""))
    }

    @Test
    fun `isIndexable is true only for P1 parsable kinds`() {
        val indexable = listOf(
            KnowledgeFileKind.TXT,
            KnowledgeFileKind.MARKDOWN,
            KnowledgeFileKind.CSV,
            KnowledgeFileKind.PDF,
            KnowledgeFileKind.DOCX,
            KnowledgeFileKind.XLSX,
            KnowledgeFileKind.PPTX,
            KnowledgeFileKind.EPUB,
        )
        indexable.forEach { assertTrue("$it should be indexable", isIndexable(it)) }
        assertFalse(isIndexable(KnowledgeFileKind.LEGACY_OFFICE))
        assertFalse(isIndexable(KnowledgeFileKind.UNSUPPORTED))
    }

    @Test
    fun `extension sets stay consistent with isIndexable`() {
        assertTrue("pdf" in INDEXABLE_EXTENSIONS)
        assertTrue("md" in INDEXABLE_EXTENSIONS)
        assertFalse("html" in INDEXABLE_EXTENSIONS)
        assertFalse("doc" in INDEXABLE_EXTENSIONS)

        assertTrue("doc" in LEGACY_OFFICE_EXTENSIONS)
        assertTrue("rtf" in LEGACY_OFFICE_EXTENSIONS)
        assertFalse("pdf" in LEGACY_OFFICE_EXTENSIONS)
    }

    // ================================================================== 格式门槛

    @Test
    fun `unsupported format fails before touching the file`() {
        val file = temp.newFile("page.html").apply { writeText("<html><body>hi</body></html>") }
        val result = parser.parse(file)
        assertTrue(result is KnowledgeParseResult.Failure)
        result as KnowledgeParseResult.Failure
        assertEquals(KnowledgeErrorCode.UNSUPPORTED_FORMAT, result.code)
        assertEquals("html", result.message)
    }

    @Test
    fun `legacy office fails with its own code`() {
        val file = temp.newFile("old.doc").apply { writeText("legacy") }
        val result = parser.parse(file)
        assertTrue(result is KnowledgeParseResult.Failure)
        result as KnowledgeParseResult.Failure
        assertEquals(KnowledgeErrorCode.LEGACY_OFFICE_UNSUPPORTED, result.code)
        assertEquals("doc", result.message)
    }

    @Test
    fun `kind decision uses the explicit fileName argument`() {
        // 实际文件叫 data.bin，但调用方告知原名是 report.xls
        val file = temp.newFile("data.bin").apply { writeText("x") }
        val result = parser.parse(file, fileName = "report.xls")
        assertTrue(result is KnowledgeParseResult.Failure)
        result as KnowledgeParseResult.Failure
        assertEquals(KnowledgeErrorCode.LEGACY_OFFICE_UNSUPPORTED, result.code)
        assertEquals("xls", result.message)
    }

    @Test
    fun `missing file fails as parse_failed`() {
        val file = File(temp.root, "nope.txt")
        val result = parser.parse(file)
        assertTrue(result is KnowledgeParseResult.Failure)
        assertEquals(KnowledgeErrorCode.PARSE_FAILED, (result as KnowledgeParseResult.Failure).code)
    }

    // ================================================================== 纯文本

    @Test
    fun `plain text is parsed and normalized`() {
        val file = temp.newFile("notes.txt").apply {
            writeText("第一段内容，足够长以通过最小长度检查。\r\n\r\n\r\n\r\n第二段内容，同样足够长。\r\n")
        }
        val result = parser.parse(file)
        assertTrue(result is KnowledgeParseResult.Success)
        val text = (result as KnowledgeParseResult.Success).text
        // 统一换行
        assertFalse(text.contains('\r'))
        // 3+ 连续空行压成 2 个
        assertFalse(text.contains("\n\n\n\n"))
        assertTrue(text.contains("第一段内容"))
        assertTrue(text.contains("第二段内容"))
    }

    @Test
    fun `markdown keeps its heading markers`() {
        val file = temp.newFile("guide.md").apply {
            writeText("# 标题\n\n正文内容足够长，用来通过最小可索引长度检查。\n")
        }
        val text = (parser.parse(file) as KnowledgeParseResult.Success).text
        assertTrue(text.startsWith("# 标题"))
    }

    @Test
    fun `csv is treated as plain lines`() {
        val file = temp.newFile("data.csv").apply {
            writeText("name,value\nalpha,1\nbeta,2\n这是一行中文以确保长度足够。\n")
        }
        val text = (parser.parse(file) as KnowledgeParseResult.Success).text
        assertTrue(text.contains("name,value"))
        assertTrue(text.contains("beta,2"))
    }

    @Test
    fun `bom is stripped`() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val body = "正文内容，足够长以通过最小长度检查，再加一句让总字数超过二十。".toByteArray()
        val file = temp.newFile("bom.txt").apply { writeBytes(bom + body) }
        val text = (parser.parse(file) as KnowledgeParseResult.Success).text
        assertFalse(text.startsWith("\uFEFF"))
        assertTrue(text.startsWith("正文内容"))
    }

    @Test
    fun `gbk bytes fall back when utf8 decoding fails`() {
        val chinese = "这是用GBK编码保存的中文内容，长度足够通过最小可索引正文检查。"
        val gbkBytes = chinese.toByteArray(charset("GBK"))
        val file = temp.newFile("gbk.txt").apply { writeBytes(gbkBytes) }
        val text = (parser.parse(file) as KnowledgeParseResult.Success).text
        assertEquals(chinese, text.trim())
    }

    @Test
    fun `whitespace only text fails as empty_indexable_text`() {
        val file = temp.newFile("blank.txt").apply { writeText("   \n\n\t\n   ") }
        val result = parser.parse(file)
        assertTrue(result is KnowledgeParseResult.Failure)
        assertEquals(KnowledgeErrorCode.EMPTY_INDEXABLE_TEXT, (result as KnowledgeParseResult.Failure).code)
    }

    @Test
    fun `text shorter than the minimum fails as empty_indexable_text`() {
        val file = temp.newFile("short.txt").apply { writeText("太短了") }
        val result = parser.parse(file)
        assertTrue(result is KnowledgeParseResult.Failure)
        assertEquals(KnowledgeErrorCode.EMPTY_INDEXABLE_TEXT, (result as KnowledgeParseResult.Failure).code)
    }

    // ================================================================== PDF

    @Test
    fun `corrupt pdf fails as parse_failed`() {
        val file = temp.newFile("broken.pdf").apply { writeText("not a real pdf at all") }
        val result = parser.parse(file)
        assertTrue(result is KnowledgeParseResult.Failure)
        assertEquals(KnowledgeErrorCode.PARSE_FAILED, (result as KnowledgeParseResult.Failure).code)
    }

    // ================================================================== DOCX

    @Test
    fun `corrupt docx is detected through the error prefix not treated as body`() {
        // DocxParser 内部 catch 异常并返回 "Error parsing DOCX file: ..."，不抛异常。
        val file = temp.newFile("broken.docx").apply { writeText("this is not a zip archive") }
        val result = parser.parse(file)
        assertTrue(result is KnowledgeParseResult.Failure)
        assertEquals(KnowledgeErrorCode.PARSE_FAILED, (result as KnowledgeParseResult.Failure).code)
    }

    @Test
    fun `docx without document xml fails as empty_indexable_text`() {
        // 合法 zip，但没有 word/document.xml → DocxParser 返回 "Unable to find document content in DOCX file"
        val file = temp.newFile("nodoc.docx")
        writeZip(file, mapOf("docProps/app.xml" to "<Properties/>"))
        val result = parser.parse(file)
        assertTrue(result is KnowledgeParseResult.Failure)
        assertEquals(KnowledgeErrorCode.EMPTY_INDEXABLE_TEXT, (result as KnowledgeParseResult.Failure).code)
    }

    // ================================================================== PPTX

    @Test
    fun `pptx without slides fails as empty_indexable_text`() {
        val file = temp.newFile("empty.pptx")
        writeZip(file, mapOf("docProps/app.xml" to "<Properties/>"))
        val result = parser.parse(file)
        assertTrue(result is KnowledgeParseResult.Failure)
        assertEquals(KnowledgeErrorCode.EMPTY_INDEXABLE_TEXT, (result as KnowledgeParseResult.Failure).code)
    }

    @Test
    fun `corrupt pptx fails as parse_failed`() {
        val file = temp.newFile("broken.pptx").apply { writeText("not a zip") }
        val result = parser.parse(file)
        assertTrue(result is KnowledgeParseResult.Failure)
        assertEquals(KnowledgeErrorCode.PARSE_FAILED, (result as KnowledgeParseResult.Failure).code)
    }

    // ================================================================== XLSX

    @Test
    fun `xlsx success carries the partial warning`() {
        val file = temp.newFile("sheet.xlsx")
        writeZip(
            file,
            mapOf(
                "xl/workbook.xml" to
                    "<workbook><sheets><sheet name=\"数据\"/></sheets></workbook>",
                "xl/worksheets/sheet1.xml" to
                    "<worksheet><sheetData>" +
                    "<row r=\"1\"><c r=\"A1\"><v>name</v></c><c r=\"B1\"><v>value</v></c></row>" +
                    "<row r=\"2\"><c r=\"A2\"><v>alpha</v></c><c r=\"B2\"><v>1</v></c></row>" +
                    "</sheetData></worksheet>",
            ),
        )
        val result = parser.parse(file)
        assertTrue(result is KnowledgeParseResult.Success)
        result as KnowledgeParseResult.Success
        // 不计算公式与合并单元格 → 永远带 xlsx_partial，但算成功
        assertEquals(listOf(KnowledgeErrorCode.XLSX_PARTIAL), result.warnings)
        assertTrue(result.text.contains("数据"))
        assertTrue(result.text.contains("alpha"))
        assertTrue(result.text.contains("value"))
    }

    @Test
    fun `corrupt xlsx fails as parse_failed`() {
        val file = temp.newFile("broken.xlsx").apply { writeText("not a zip") }
        val result = parser.parse(file)
        assertTrue(result is KnowledgeParseResult.Failure)
        assertEquals(KnowledgeErrorCode.PARSE_FAILED, (result as KnowledgeParseResult.Failure).code)
    }

    // ================================================================== EPUB

    @Test
    fun `corrupt epub fails as parse_failed`() {
        val file = temp.newFile("broken.epub").apply { writeText("not a zip") }
        val result = parser.parse(file)
        assertTrue(result is KnowledgeParseResult.Failure)
        assertEquals(KnowledgeErrorCode.PARSE_FAILED, (result as KnowledgeParseResult.Failure).code)
    }

    @Test
    fun `epub without opf fails as parse_failed`() {
        val file = temp.newFile("noopf.epub")
        writeZip(file, mapOf("mimetype" to "application/epub+zip"))
        val result = parser.parse(file)
        assertTrue(result is KnowledgeParseResult.Failure)
        assertEquals(KnowledgeErrorCode.PARSE_FAILED, (result as KnowledgeParseResult.Failure).code)
    }

    // ================================================================== 规整函数

    @Test
    fun `normalizeText unifies newlines and collapses blank runs`() {
        val raw = "a\r\nb\rc\n\n\n\nd\n\n\n\ne"
        val normalized = KnowledgeParser.normalizeText(raw)
        assertEquals("a\nb\nc\n\n\nd\n\n\ne\n", normalized)
    }

    @Test
    fun `normalizeText trims trailing whitespace per line`() {
        assertEquals("a\nb\n", KnowledgeParser.normalizeText("a   \nb\t\t\n"))
    }

    @Test
    fun `normalizeText strips a leading BOM`() {
        assertEquals("abc\n", KnowledgeParser.normalizeText("\uFEFFabc"))
    }

    @Test
    fun `stripPdfMarkers removes page separators and failure placeholders`() {
        val raw = buildString {
            append("---Page 1:\n")
            append("first page text\n")
            append("---Page 2:\n")
            append("[Failed to extract text from this page: boom]\n")
            append("---Page 3:\n")
            append("third page text\n")
        }
        val stripped = KnowledgeParser.stripPdfMarkers(raw)
        assertFalse(stripped.contains("---Page"))
        assertFalse(stripped.contains("Failed to extract"))
        assertTrue(stripped.contains("first page text"))
        assertTrue(stripped.contains("third page text"))
    }

    // ================================================================== 错误码与文案

    @Test
    fun `error codes match the design document strings`() {
        assertEquals("empty_indexable_text", KnowledgeErrorCode.EMPTY_INDEXABLE_TEXT.code)
        assertEquals("unsupported_format", KnowledgeErrorCode.UNSUPPORTED_FORMAT.code)
        assertEquals("legacy_office_unsupported", KnowledgeErrorCode.LEGACY_OFFICE_UNSUPPORTED.code)
        assertEquals("parse_failed", KnowledgeErrorCode.PARSE_FAILED.code)
        assertEquals("file_too_large", KnowledgeErrorCode.FILE_TOO_LARGE.code)
        assertEquals("embedding_failed", KnowledgeErrorCode.EMBEDDING_FAILED.code)
        assertEquals("embedding_dimension_mismatch", KnowledgeErrorCode.EMBEDDING_DIMENSION_MISMATCH.code)
        assertEquals("indexing_interrupted", KnowledgeErrorCode.INDEXING_INTERRUPTED.code)
        assertEquals("url_fetch_failed", KnowledgeErrorCode.URL_FETCH_FAILED.code)
        assertEquals("directory_not_migrated", KnowledgeErrorCode.DIRECTORY_NOT_MIGRATED.code)
        assertEquals("xlsx_partial", KnowledgeErrorCode.XLSX_PARTIAL.code)

        assertEquals(KnowledgeErrorCode.PARSE_FAILED, KnowledgeErrorCode.fromCode("parse_failed"))
        assertEquals(null, KnowledgeErrorCode.fromCode("no_such_code"))
        assertEquals(null, KnowledgeErrorCode.fromCode(null))
    }

    @Test
    fun `user messages follow the design document wording`() {
        assertEquals(
            "未提取到可索引正文（可能是扫描件或空文档）",
            KnowledgeErrorCode.EMPTY_INDEXABLE_TEXT.userMessage(),
        )
        assertEquals("不支持的格式：zip", KnowledgeErrorCode.UNSUPPORTED_FORMAT.userMessage("zip"))
        assertEquals(
            "旧版 Office 格式请用 Craft 另存为 docx/xlsx/pptx 后重新上传",
            KnowledgeErrorCode.LEGACY_OFFICE_UNSUPPORTED.userMessage(),
        )
        assertEquals("解析失败：boom", KnowledgeErrorCode.PARSE_FAILED.userMessage("boom"))
        assertEquals("文件超过 50 MB 上限", KnowledgeErrorCode.FILE_TOO_LARGE.userMessage())
        assertEquals("向量化失败：timeout", KnowledgeErrorCode.EMBEDDING_FAILED.userMessage("timeout"))
        assertEquals(
            "嵌入维度不一致，请重建索引",
            KnowledgeErrorCode.EMBEDDING_DIMENSION_MISMATCH.userMessage(),
        )
        assertEquals("索引中断，可重试", KnowledgeErrorCode.INDEXING_INTERRUPTED.userMessage())
        assertEquals("链接抓取失败：dns", KnowledgeErrorCode.URL_FETCH_FAILED.userMessage("dns"))
        assertEquals("目录尚未完成展开", KnowledgeErrorCode.DIRECTORY_NOT_MIGRATED.userMessage())
        // 带参版本在 arg 为空时回退到无参文案
        assertEquals("解析失败", KnowledgeErrorCode.PARSE_FAILED.userMessage("   "))
    }

    // ================================================================== helpers

    private fun writeZip(target: File, entries: Map<String, String>) {
        ZipOutputStream(target.outputStream()).use { zip ->
            for ((name, content) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
    }
}
