package me.rerere.rikkahub.data.knowledge

import me.rerere.document.DocxParser
import me.rerere.document.EpubParser
import me.rerere.document.PdfParser
import me.rerere.document.PptxParser
import me.rerere.document.XlsxParser
import java.io.File
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * 单文件解析器：把库内文件转成可索引正文，对齐 `docs/knowledge-base-design.md` §5.1 / §5.3。
 *
 * 职责边界（§5.3）：只做「字节 → 规整正文」。**不算 hash、不碰数据库、不写文件**。
 *
 * 所有解析器都是同步阻塞调用，必须在后台线程（WorkManager worker）里用。
 */
class KnowledgeParser {

    /**
     * 解析 [file]。
     *
     * @param fileName 用于判定类型的文件名，默认取 [File.getName]；SAF 场景可显式传入原始 display name。
     */
    fun parse(file: File, fileName: String = file.name): KnowledgeParseResult {
        val kind = kindOf(fileName)
        val ext = extensionOf(fileName)

        // 格式门槛先判，避免为不支持的格式读字节。
        if (kind == KnowledgeFileKind.UNSUPPORTED) {
            return KnowledgeParseResult.Failure(KnowledgeErrorCode.UNSUPPORTED_FORMAT, ext)
        }
        if (kind == KnowledgeFileKind.LEGACY_OFFICE) {
            return KnowledgeParseResult.Failure(KnowledgeErrorCode.LEGACY_OFFICE_UNSUPPORTED, ext)
        }

        // §9：单文件 ≤ 50 MB。PdfParser 会一次性 file.readBytes()，所以必须在调用前用长度预检。
        if (!file.isFile) {
            return KnowledgeParseResult.Failure(KnowledgeErrorCode.PARSE_FAILED, "file not found")
        }
        val length = file.length()
        if (length > MAX_SOURCE_FILE_BYTES) {
            return KnowledgeParseResult.Failure(
                KnowledgeErrorCode.FILE_TOO_LARGE,
                (MAX_SOURCE_FILE_BYTES / (1024 * 1024)).toString(),
            )
        }

        val extracted = when (kind) {
            KnowledgeFileKind.TXT,
            KnowledgeFileKind.MARKDOWN,
            KnowledgeFileKind.CSV,
            -> readPlainText(file)

            KnowledgeFileKind.PDF -> parsePdf(file)
            KnowledgeFileKind.DOCX -> parseDocx(file)
            KnowledgeFileKind.XLSX -> parseXlsx(file)
            KnowledgeFileKind.PPTX -> parsePptx(file)
            KnowledgeFileKind.EPUB -> parseEpub(file)

            KnowledgeFileKind.LEGACY_OFFICE,
            KnowledgeFileKind.UNSUPPORTED,
            -> return KnowledgeParseResult.Failure(KnowledgeErrorCode.UNSUPPORTED_FORMAT, ext)
        }

        // 失败码透传（上面各分支已构造好 Failure）。
        if (extracted is KnowledgeParseResult.Failure) return extracted
        val success = extracted as KnowledgeParseResult.Success

        val normalized = normalizeText(success.text)
        if (normalized.length > MAX_EXTRACTED_TEXT_CHARS) {
            return KnowledgeParseResult.Failure(
                KnowledgeErrorCode.FILE_TOO_LARGE,
                (MAX_EXTRACTED_TEXT_CHARS / (1024 * 1024)).toString(),
            )
        }
        if (normalized.trim().length < MIN_INDEXABLE_TEXT_LENGTH) {
            // 空正文有两种完全不同的成因：真的没有内容（空文档/纯空白页），或者这是没有文本层的
            // 图片型 PDF（扫描件）。后者需要 OCR，给「空文档」的提示会让用户以为文件坏了。
            if (kind == KnowledgeFileKind.PDF && looksLikeScannedPdf(file)) {
                return KnowledgeParseResult.Failure(
                    KnowledgeErrorCode.SCANNED_PDF_NO_TEXT,
                    // UI 直接显示 knowledge_item.error_message（KnowledgeBaseDetailPage 副标题），
                    // 所以这里放用户可读文案而不是英文诊断串。
                    KnowledgeErrorCode.SCANNED_PDF_NO_TEXT.userMessage(),
                )
            }
            return KnowledgeParseResult.Failure(
                KnowledgeErrorCode.EMPTY_INDEXABLE_TEXT,
                "extracted ${normalized.trim().length} chars",
            )
        }
        return KnowledgeParseResult.Success(normalized, success.warnings)
    }

    // ---------------------------------------------------------------- 纯文本

    private fun readPlainText(file: File): KnowledgeParseResult = runCatching {
        KnowledgeParseResult.Success(decodeText(file.readBytes()))
    }.getOrElse { e ->
        KnowledgeParseResult.Failure(KnowledgeErrorCode.PARSE_FAILED, e.message ?: e::class.simpleName.orEmpty())
    }

    // ---------------------------------------------------------------- PDF

    private fun parsePdf(file: File): KnowledgeParseResult = runCatching {
        KnowledgeParseResult.Success(stripPdfMarkers(PdfParser.parserPdf(file)))
    }.getOrElse { e ->
        KnowledgeParseResult.Failure(KnowledgeErrorCode.PARSE_FAILED, e.message ?: e::class.simpleName.orEmpty())
    }

    /**
     * 正文为空时探测「这是不是没有文本层的图片型 PDF」。
     *
     * 判定交给 [PdfTextLayerInspector]（要求同时满足：有图像 XObject、无字体资源）。探测本身失败
     * （PDF 结构损坏）时返回 `false`，让调用方退回 `empty_indexable_text`——没有证据就不下
     * 「扫描件」的结论。
     */
    private fun looksLikeScannedPdf(file: File): Boolean = runCatching {
        val pages = PdfParser.inspectPageResources(file).map {
            PdfTextLayerInspector.PageResources(hasImage = it.hasImage, hasFont = it.hasFont)
        }
        PdfTextLayerInspector.isScannedPdf(hasIndexableText = false, pages = pages)
    }.getOrDefault(false)

    // ---------------------------------------------------------------- DOCX

    private fun parseDocx(file: File): KnowledgeParseResult = runCatching {
        val raw = DocxParser.parse(file)
        // DocxParser 不抛异常，失败以固定前缀字符串返回（§5.1 特别指出的坑），必须显式判定。
        when {
            raw.startsWith(DOCX_ERROR_PREFIX) -> KnowledgeParseResult.Failure(
                KnowledgeErrorCode.PARSE_FAILED,
                raw.removePrefix(DOCX_ERROR_PREFIX).trim(),
            )

            raw == DOCX_NO_CONTENT -> KnowledgeParseResult.Failure(
                KnowledgeErrorCode.EMPTY_INDEXABLE_TEXT,
                raw,
            )

            // 内层 parseDocumentXml() 还有一条 "Error parsing document XML: ..." 返回路径，
            // 顶层前缀判定盖不到它，这里统一按解析失败处理，避免把错误串当正文入库。
            raw.startsWith("Error parsing ") -> KnowledgeParseResult.Failure(
                KnowledgeErrorCode.PARSE_FAILED,
                raw.substringAfter(':').trim(),
            )

            else -> KnowledgeParseResult.Success(raw)
        }
    }.getOrElse { e ->
        KnowledgeParseResult.Failure(KnowledgeErrorCode.PARSE_FAILED, e.message ?: e::class.simpleName.orEmpty())
    }

    // ---------------------------------------------------------------- XLSX

    private fun parseXlsx(file: File): KnowledgeParseResult = runCatching {
        // 默认 300/3 是预览上限（§5.1），索引必须传更大的值。
        val sheets = XlsxParser.parse(file, maxRows = XLSX_MAX_ROWS, maxSheets = XLSX_MAX_SHEETS)
        val builder = StringBuilder()
        for (sheet in sheets) {
            if (sheet.rows.isEmpty()) continue
            if (builder.isNotEmpty()) builder.append("\n\n")
            builder.append("## ").append(sheet.name.ifBlank { "Sheet" }).append('\n')
            for (row in sheet.rows) {
                val line = row.joinToString(ROW_CELL_SEPARATOR).trim()
                if (line.isNotEmpty()) builder.append(line).append('\n')
            }
        }
        // 不计算公式与合并单元格 → 永远带 xlsx_partial 警告，但仍算成功（§5.1）。
        KnowledgeParseResult.Success(
            text = builder.toString(),
            warnings = listOf(KnowledgeErrorCode.XLSX_PARTIAL),
        )
    }.getOrElse { e ->
        KnowledgeParseResult.Failure(KnowledgeErrorCode.PARSE_FAILED, e.message ?: e::class.simpleName.orEmpty())
    }

    // ---------------------------------------------------------------- PPTX

    private fun parsePptx(file: File): KnowledgeParseResult = runCatching {
        val raw = PptxParser.parse(file)
        when {
            raw == PPTX_NO_SLIDES -> KnowledgeParseResult.Failure(KnowledgeErrorCode.EMPTY_INDEXABLE_TEXT, raw)
            raw.startsWith(PPTX_ERROR_PREFIX) -> KnowledgeParseResult.Failure(
                KnowledgeErrorCode.PARSE_FAILED,
                raw.removePrefix(PPTX_ERROR_PREFIX).trim(),
            )

            else -> KnowledgeParseResult.Success(raw)
        }
    }.getOrElse { e ->
        KnowledgeParseResult.Failure(KnowledgeErrorCode.PARSE_FAILED, e.message ?: e::class.simpleName.orEmpty())
    }

    // ---------------------------------------------------------------- EPUB

    private fun parseEpub(file: File): KnowledgeParseResult = runCatching {
        val raw = EpubParser.parse(file)
        when {
            raw == EPUB_NO_CONTENT -> KnowledgeParseResult.Failure(KnowledgeErrorCode.EMPTY_INDEXABLE_TEXT, raw)
            raw.startsWith(EPUB_ERROR_PREFIX) -> KnowledgeParseResult.Failure(
                KnowledgeErrorCode.PARSE_FAILED,
                raw.removePrefix(EPUB_ERROR_PREFIX).trim(),
            )

            raw == EPUB_NO_OPF || raw == EPUB_UNREADABLE_OPF -> KnowledgeParseResult.Failure(
                KnowledgeErrorCode.PARSE_FAILED,
                raw,
            )

            else -> KnowledgeParseResult.Success(raw)
        }
    }.getOrElse { e ->
        KnowledgeParseResult.Failure(KnowledgeErrorCode.PARSE_FAILED, e.message ?: e::class.simpleName.orEmpty())
    }

    companion object {
        const val DOCX_ERROR_PREFIX = "Error parsing DOCX file:"
        const val DOCX_NO_CONTENT = "Unable to find document content in DOCX file"
        const val PPTX_NO_SLIDES = "No slides found in PPTX file"
        const val PPTX_ERROR_PREFIX = "Error parsing PPTX file:"
        const val EPUB_ERROR_PREFIX = "Error parsing EPUB file:"
        const val EPUB_NO_CONTENT = "No readable content found in EPUB file"
        const val EPUB_NO_OPF = "Unable to find OPF file in EPUB"
        const val EPUB_UNREADABLE_OPF = "Unable to read OPF file in EPUB"

        /** §5.1 建议值：默认 300/3 只是预览上限。 */
        const val XLSX_MAX_ROWS = 5000
        const val XLSX_MAX_SHEETS = 20

        /** 单元格拼接符：用制表符，保留列结构又便于按行阅读。 */
        const val ROW_CELL_SEPARATOR = "\t"

        /** UTF-8 解码失败判定阈值（§5.1：替换字符比例 > 1% 时回退 GBK）。 */
        const val REPLACEMENT_CHAR_RATIO_THRESHOLD = 0.01

        private val GBK: Charset? = runCatching { Charset.forName("GBK") }.getOrNull()

        /**
         * 解码文本：先 UTF-8，替换字符（U+FFFD）占比超过 [REPLACEMENT_CHAR_RATIO_THRESHOLD] 时回退 GBK。
         *
         * 用 [CodingErrorAction.REPORT] 的严格解码器判定，避免「不合法字节被静默替换」时无法与
         * 「正文里本来就有的 U+FFFD」区分。
         */
        fun decodeText(bytes: ByteArray): String {
            val utf8 = strictDecode(bytes, Charsets.UTF_8)
            if (utf8 != null && replacementRatio(utf8) <= REPLACEMENT_CHAR_RATIO_THRESHOLD) return utf8
            val gbk = GBK?.let { strictDecode(bytes, it) }
            if (gbk != null) return gbk
            // 都失败（或平台无 GBK）：退回宽松 UTF-8，让规整与长度判定去决定是否可索引。
            return utf8 ?: String(bytes, Charsets.UTF_8)
        }

        private fun strictDecode(bytes: ByteArray, charset: Charset): String? = runCatching {
            charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(java.nio.ByteBuffer.wrap(bytes))
                .toString()
        }.getOrElse { e -> if (e is CharacterCodingException) null else null }

        private fun replacementRatio(text: String): Double {
            if (text.isEmpty()) return 0.0
            var count = 0
            var i = 0
            while (i < text.length) {
                if (text[i] == '\uFFFD') count++
                i++
            }
            return count.toDouble() / text.length
        }

        /**
         * 剔除 PDF 提取产物里的结构标记（§5.1）：
         * `---Page N:` 分隔行与 `[Failed to extract text from this page: ...]` 占位行。
         */
        fun stripPdfMarkers(raw: String): String {
            val builder = StringBuilder(raw.length)
            for (line in raw.lineSequence()) {
                val trimmed = line.trim()
                if (PDF_PAGE_MARKER.matches(trimmed)) continue
                if (PDF_PAGE_FAILURE.containsMatchIn(line)) continue
                builder.append(line).append('\n')
            }
            return builder.toString()
        }

        private val PDF_PAGE_MARKER = Regex("""^---Page\s+\d+:$""")
        private val PDF_PAGE_FAILURE = Regex("""\[Failed to extract text from this page:.*]""")

        /**
         * 正文规整（§5.3）：去 BOM、统一换行为 `\n`、去行尾空白、把 3+ 连续空行压成 2 个。
         *
         * 注意这里**不** trim 首尾 —— 保留原始结构，交给调用方按需处理。
         */
        fun normalizeText(raw: String): String {
            val withoutBom = raw.removePrefix("\uFEFF")
            val unified = withoutBom.replace("\r\n", "\n").replace('\r', '\n')
            val builder = StringBuilder(unified.length)
            var blankRun = 0
            val lines = unified.split('\n')
            lines.forEachIndexed { index, line ->
                val trimmedEnd = line.trimEnd()
                if (trimmedEnd.isEmpty()) {
                    blankRun++
                    // 原文以换行结尾时 split 会多出一个空元素，它是切分产物而非真实空行。
                    if (index == lines.lastIndex && lines.size > 1) return@forEachIndexed
                    // 3+ 连续空行 → 只留 2 个
                    if (blankRun > 2) return@forEachIndexed
                } else {
                    blankRun = 0
                }
                builder.append(trimmedEnd).append('\n')
            }
            return builder.toString()
        }
    }
}
