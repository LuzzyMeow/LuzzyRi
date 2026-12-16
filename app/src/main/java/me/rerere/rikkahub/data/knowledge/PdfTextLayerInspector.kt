package me.rerere.rikkahub.data.knowledge

/**
 * 判定「PDF 没有文本层」——也就是图片型 PDF（扫描件）。
 *
 * ## 为什么不能只看「正文为空」
 *
 * 空 PDF、只有空白页的 PDF、页面树损坏的 PDF，正文也都是空的，但它们和扫描件是**完全不同**的
 * 情况：前者没有任何可索引内容（用户该删掉），后者有内容但需要 OCR。把它们混成一个
 * [KnowledgeErrorCode.EMPTY_INDEXABLE_TEXT] 会让用户以为「文档是空的」，而实际是他上传了一本
 * 扫描书。因此这里要额外看 PDF 自身的结构证据。
 *
 * ## 判定依据（两条件同时成立才算扫描件）
 *
 * 1. **没有可用文本**：调用方传进来的 `text` 已去掉 PDF 结构标记，长度低于
 *    [MIN_INDEXABLE_TEXT_LENGTH]（与 §5.3 判空的阈值一致）。
 * 2. **页面引用图像资源、且不含字体资源**：扫描件是「页面画着一张图」，必然有 `/XObject` 里的
 *    `/Subtype /Image`；反过来它不需要字体，所以 `/Resources /Font` 缺失或为空。
 *
 * 用 `PdfFile` 的页字典探测（`/Resources` 会从页面树父节点继承，`PdfFile.pages()` 已做合并），
 * 只读结构不解码像素，代价可以忽略。
 *
 * 反例（不会被判成扫描件）：
 * - 纯文字但提取失败的 PDF：有 `/Font`，判 `EMPTY_INDEXABLE_TEXT`（提示用户换解析器/反馈 bug）。
 * - 只有空白页的 PDF：无图像、无字体 → `EMPTY_INDEXABLE_TEXT`。
 * - 空 PDF（0 页）：`PdfParser` 会直接抛异常 → `PARSE_FAILED`。
 *
 * ## 已知限制
 *
 * 扫描件会由 KnowledgeIndexWorker 转入设备端 ML Kit OCR 流程，不能误报成「空文档」。
 */
object PdfTextLayerInspector {

    /** 页面结构的探测结果。 */
    data class PageResources(
        /** 页面引用了至少一个 `/Subtype /Image` 的 XObject。 */
        val hasImage: Boolean,
        /** 页面声明了至少一个字体资源。 */
        val hasFont: Boolean,
    )

    /**
     * 判定这批页面是否「看起来是扫描件」。
     *
     * @param hasIndexableText 解析出的正文是否达到可索引长度。`true` 时永远返回 `false`
     *   （有文本就不是扫描件，哪怕同时夹着图片）。
     * @param pages 每页的资源探测结果；为空（没探测到页）时返回 `false`，交给
     *   [KnowledgeErrorCode.EMPTY_INDEXABLE_TEXT] 兜底——没有页面结构的证据就不下「扫描件」的结论。
     */
    fun isScannedPdf(hasIndexableText: Boolean, pages: List<PageResources>): Boolean {
        if (hasIndexableText) return false
        if (pages.isEmpty()) return false
        val anyImage = pages.any { it.hasImage }
        val anyFont = pages.any { it.hasFont }
        return anyImage && !anyFont
    }
}
