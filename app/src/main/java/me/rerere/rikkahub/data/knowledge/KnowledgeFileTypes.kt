package me.rerere.rikkahub.data.knowledge

import java.util.Locale

internal fun knowledgeImageMime(fileName: String): String? = when (extensionOf(fileName)) {
    "jpg", "jpeg" -> "image/jpeg"
    "png" -> "image/png"
    "webp" -> "image/webp"
    else -> null
}

/**
 * 知识库条目的源文件类型，对齐 `docs/knowledge-base-design.md` §5.1 的格式矩阵。
 *
 * 这份枚举是 UI 选择器白名单与解析器分派的**唯一真值**，避免两处各写一份扩展名列表而漂移。
 */
enum class KnowledgeFileKind {
    TXT,
    MARKDOWN,
    CSV,
    PDF,
    DOCX,
    XLSX,
    PPTX,
    EPUB,

    /** 旧版二进制 Office / 富文本：P1 明确不解析，提示用户用 Craft 另存为新格式。 */
    LEGACY_OFFICE,

    /** 白名单外（含 `html` / `htm`，P1 不做、P2 再加）。 */
    UNSUPPORTED,
}

/** 扩展名（小写，不含点） → 类型。未列出的扩展名一律 [KnowledgeFileKind.UNSUPPORTED]。 */
private val EXTENSION_TO_KIND: Map<String, KnowledgeFileKind> = buildMap {
    put("txt", KnowledgeFileKind.TXT)
    put("text", KnowledgeFileKind.TXT)
    put("md", KnowledgeFileKind.MARKDOWN)
    put("markdown", KnowledgeFileKind.MARKDOWN)
    put("csv", KnowledgeFileKind.CSV)
    put("tsv", KnowledgeFileKind.CSV)
    put("pdf", KnowledgeFileKind.PDF)
    put("docx", KnowledgeFileKind.DOCX)
    put("xlsx", KnowledgeFileKind.XLSX)
    put("pptx", KnowledgeFileKind.PPTX)
    put("epub", KnowledgeFileKind.EPUB)
    // 旧版 Office 家族（§5.1：doc/xls/ppt 与 rtf/odt/ods/odp 同一失败家族）
    put("doc", KnowledgeFileKind.LEGACY_OFFICE)
    put("xls", KnowledgeFileKind.LEGACY_OFFICE)
    put("ppt", KnowledgeFileKind.LEGACY_OFFICE)
    put("rtf", KnowledgeFileKind.LEGACY_OFFICE)
    put("odt", KnowledgeFileKind.LEGACY_OFFICE)
    put("ods", KnowledgeFileKind.LEGACY_OFFICE)
    put("odp", KnowledgeFileKind.LEGACY_OFFICE)
}

/** P1 可直接解析成正文的扩展名，供 UI 文件选择器过滤。 */
val INDEXABLE_EXTENSIONS: Set<String> = EXTENSION_TO_KIND
    .filterValues { isIndexable(it) }
    .keys
    .toSet()

/** 会被判为 `legacy_office_unsupported` 的扩展名，供 UI 提前提示 Craft 转换。 */
val LEGACY_OFFICE_EXTENSIONS: Set<String> = EXTENSION_TO_KIND
    .filterValues { it == KnowledgeFileKind.LEGACY_OFFICE }
    .keys
    .toSet()

/**
 * 取文件名的扩展名（小写、不含点）。无法判定时返回空串。
 *
 * 同时接受 `/` 与 `\` 分隔符（Android 上 SAF 返回的 display name 可能是 Windows 风格），
 * 并把 `.gitignore` 这类以点开头的隐藏文件名当作「无扩展名」。
 */
fun extensionOf(fileName: String): String {
    val baseName = fileName.substringAfterLast('/').substringAfterLast('\\')
    val dotIndex = baseName.lastIndexOf('.')
    if (dotIndex <= 0 || dotIndex == baseName.length - 1) return ""
    return baseName.substring(dotIndex + 1).lowercase(Locale.ROOT)
}

/** 按扩展名判定文件类型。 */
fun kindOf(fileName: String): KnowledgeFileKind =
    EXTENSION_TO_KIND[extensionOf(fileName)] ?: KnowledgeFileKind.UNSUPPORTED

/** 该类型是否属于 P1 能提取正文的范围（[KnowledgeFileKind.LEGACY_OFFICE] / [KnowledgeFileKind.UNSUPPORTED] 为 false）。 */
fun isIndexable(kind: KnowledgeFileKind): Boolean = when (kind) {
    KnowledgeFileKind.TXT,
    KnowledgeFileKind.MARKDOWN,
    KnowledgeFileKind.CSV,
    KnowledgeFileKind.PDF,
    KnowledgeFileKind.DOCX,
    KnowledgeFileKind.XLSX,
    KnowledgeFileKind.PPTX,
    KnowledgeFileKind.EPUB,
    -> true

    KnowledgeFileKind.LEGACY_OFFICE,
    KnowledgeFileKind.UNSUPPORTED,
    -> false
}
