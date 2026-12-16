package me.rerere.rikkahub.data.knowledge

/**
 * 知识库条目的失败 / 警告码，字符串值对齐 `docs/knowledge-base-design.md` §5.4。
 *
 * 这些字符串直接落 `knowledge_item.error_code`，改动会破坏已落库数据的兼容性。
 */
enum class KnowledgeErrorCode(val code: String) {
    EMPTY_INDEXABLE_TEXT("empty_indexable_text"),
    UNSUPPORTED_FORMAT("unsupported_format"),
    LEGACY_OFFICE_UNSUPPORTED("legacy_office_unsupported"),
    PARSE_FAILED("parse_failed"),
    FILE_TOO_LARGE("file_too_large"),
    EMBEDDING_FAILED("embedding_failed"),
    EMBEDDING_DIMENSION_MISMATCH("embedding_dimension_mismatch"),

    /**
     * 单条输入的真实 token 数仍超过本地 llama.cpp 的上下文窗口。
     *
     * 正常情况下 [LocalEmbeddingTokenLimit] 的二次收敛已经把它挡在 `n_ctx` 之外；这里保留
     * 独立错误码，是为了让残余的极端输入（例如每字符 1 token 的符号串，估算低估 4 倍）失败得
     * 可读，而不是把原生层的 `CONTEXT_OVERFLOW: Embedding text exceeds context window` 直接
     * 摊给用户。
     */
    EMBEDDING_CONTEXT_OVERFLOW("embedding_context_overflow"),

    /**
     * PDF 没有文本层（图片型 PDF / 扫描件），需要转入设备端 OCR 流程后才能索引。
     *
     * 判定见 [PdfTextLayerInspector]：正文为空 **且** 页面确实引用图像资源、没有字体资源。
     */
    SCANNED_PDF_NO_TEXT("scanned_pdf_no_text"),
    OCR_FAILED("ocr_failed"),
    OCR_PAGE_LIMIT("ocr_page_limit"),

    INDEXING_INTERRUPTED("indexing_interrupted"),
    URL_FETCH_FAILED("url_fetch_failed"),
    DIRECTORY_NOT_MIGRATED("directory_not_migrated"),

    /**
     * 不是失败码，是**警告**：xlsx 解析成功但内容可能不完整（不计算公式与合并单元格）。
     * 见 §5.1「仍不计算公式与合并单元格 → 结果标 `xlsx_partial` 警告但算成功」。
     */
    XLSX_PARTIAL("xlsx_partial"),
    ;

    companion object {
        private val BY_CODE: Map<String, KnowledgeErrorCode> = entries.associateBy { it.code }

        /** 反查（读库时用）。未知字符串返回 null，不抛异常。 */
        fun fromCode(code: String?): KnowledgeErrorCode? = code?.let { BY_CODE[it] }
    }
}

/** 单文件字节上限（§9：单文件 ≤ 50 MB，选择器阶段就拒绝）。 */
const val MAX_SOURCE_FILE_BYTES: Long = 50L * 1024 * 1024

/** 单文件解析后正文字符上限（§9：约 20 MB / 2000 万字符）。 */
const val MAX_EXTRACTED_TEXT_CHARS: Int = 20_000_000

/** 规整后正文的最小长度，低于此判 `empty_indexable_text`（§5.3：正文为空或 < 20 字符）。 */
const val MIN_INDEXABLE_TEXT_LENGTH: Int = 20

/** 单条目解析结果。 */
sealed interface KnowledgeParseResult {
    /**
     * 解析成功。
     *
     * [text] 是已规整的正文；[warnings] 是「成功但有保留」的码（目前只有 [KnowledgeErrorCode.XLSX_PARTIAL]）。
     */
    data class Success(
        val text: String,
        val warnings: List<KnowledgeErrorCode> = emptyList(),
    ) : KnowledgeParseResult

    /**
     * 解析失败。
     *
     * [message] 是技术细节（异常信息、扩展名等），用于落库诊断；给用户看的文案走 [userMessage]。
     */
    data class Failure(
        val code: KnowledgeErrorCode,
        val message: String,
    ) : KnowledgeParseResult
}

/**
 * 无参数的用户可见文案（§5.4 第三列）。
 *
 * 需要插入值的码（`<ext>` / `<message>` / `<N>` / `<reason>`）在此给出不带插入值的兜底句，
 * 需要插入值时用 [userMessage] 的带参重载。
 */
fun KnowledgeErrorCode.userMessage(): String = when (this) {
    KnowledgeErrorCode.EMPTY_INDEXABLE_TEXT -> "未提取到可索引正文（可能是扫描件或空文档）"
    KnowledgeErrorCode.UNSUPPORTED_FORMAT -> "不支持的格式"
    KnowledgeErrorCode.LEGACY_OFFICE_UNSUPPORTED -> "旧版 Office 格式请用 Craft 另存为 docx/xlsx/pptx 后重新上传"
    KnowledgeErrorCode.PARSE_FAILED -> "解析失败"
    KnowledgeErrorCode.FILE_TOO_LARGE -> "文件超过 ${MAX_SOURCE_FILE_BYTES / (1024 * 1024)} MB 上限"
    KnowledgeErrorCode.EMBEDDING_FAILED -> "向量化失败"
    KnowledgeErrorCode.EMBEDDING_DIMENSION_MISMATCH -> "嵌入维度不一致，请重建索引"
    KnowledgeErrorCode.EMBEDDING_CONTEXT_OVERFLOW -> "分块超出本地嵌入模型上下文，请减小分段长度后重建索引"
    KnowledgeErrorCode.SCANNED_PDF_NO_TEXT -> "这是图片型 PDF（扫描件），没有文本层，需要 OCR 才能索引"
    KnowledgeErrorCode.OCR_FAILED -> "扫描件本地 OCR 失败，请检查 PDF 页面是否可读后重试"
    KnowledgeErrorCode.OCR_PAGE_LIMIT -> "扫描件页数超过本地 OCR 上限，请拆分 PDF 后重试"
    KnowledgeErrorCode.INDEXING_INTERRUPTED -> "索引中断，可重试"
    KnowledgeErrorCode.URL_FETCH_FAILED -> "链接抓取失败"
    KnowledgeErrorCode.DIRECTORY_NOT_MIGRATED -> "目录尚未完成展开"
    KnowledgeErrorCode.XLSX_PARTIAL -> "表格内容可能不完整（不计算公式与合并单元格）"
}

/**
 * 带插入值的用户可见文案（§5.4 第三列）。
 *
 * [arg] 的含义随码而定：`unsupported_format` 是扩展名，`parse_failed` / `embedding_failed` 是错误信息，
 * `file_too_large` 是上限的 MB 数，`url_fetch_failed` 是失败原因。传入空白时回退到 [userMessage]。
 */
fun KnowledgeErrorCode.userMessage(arg: String): String {
    if (arg.isBlank()) return userMessage()
    return when (this) {
        KnowledgeErrorCode.UNSUPPORTED_FORMAT -> "不支持的格式：$arg"
        KnowledgeErrorCode.PARSE_FAILED -> "解析失败：$arg"
        KnowledgeErrorCode.EMBEDDING_FAILED -> "向量化失败：$arg"
        KnowledgeErrorCode.FILE_TOO_LARGE -> "文件超过 $arg MB 上限"
        KnowledgeErrorCode.URL_FETCH_FAILED -> "链接抓取失败：$arg"
        KnowledgeErrorCode.OCR_FAILED -> "扫描件本地 OCR 失败：$arg"
        // 其余码的文案不含插入值，忽略 arg。
        else -> userMessage()
    }
}
