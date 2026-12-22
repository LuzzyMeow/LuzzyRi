package me.rerere.rikkahub.data.ai.transformers

import kotlinx.coroutines.CancellationException
import me.rerere.document.DocxParser
import me.rerere.document.EpubParser
import me.rerere.document.PdfParser
import me.rerere.document.PptxParser
import me.rerere.document.XlsxParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.SequenceInputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

internal const val MAX_DOCUMENT_PROMPT_CHARS = 60_000
internal const val MAX_TOTAL_DOCUMENT_PROMPT_CHARS = 120_000

private const val MAX_TEXT_READ_BYTES = 512 * 1024
private const val MAX_PARSED_DOCUMENT_BYTES = 64L * 1024 * 1024
private const val MAX_OFFICE_UNCOMPRESSED_BYTES = 64L * 1024 * 1024
private const val MAX_OFFICE_ENTRY_BYTES = 32L * 1024 * 1024
private const val MAX_ARCHIVE_ENTRIES_SCANNED = 4096
private const val MAX_ARCHIVE_ENTRIES_LISTED = 100
private const val MAX_ARCHIVE_FILE_BYTES = 256L * 1024 * 1024
private const val MAX_ARCHIVE_UNCOMPRESSED_BYTES = 256L * 1024 * 1024
private const val MAX_ARCHIVE_ENTRY_BYTES = 128L * 1024 * 1024
private const val MAX_ARCHIVE_PREVIEW_ENTRIES = 8
private const val MAX_ARCHIVE_PREVIEW_BYTES_PER_ENTRY = 8 * 1024
private const val MAX_ARCHIVE_PREVIEW_TOTAL_BYTES = 32 * 1024
private const val MAX_ARCHIVE_PREVIEW_CHARS = 4_000
private const val MAX_ARCHIVE_IMAGE_PREVIEW_ENTRIES = 3
private const val MAX_ARCHIVE_IMAGE_PREVIEW_BYTES_PER_ENTRY = 1024L * 1024L
private const val MAX_ARCHIVE_IMAGE_PREVIEW_TOTAL_BYTES = 3L * 1024L * 1024L
private const val MAX_ARCHIVE_NAME_CHARS = 180
private const val MAX_TAR_SCAN_BYTES = 8L * 1024 * 1024
private const val MAX_TAR_ENTRIES = 4096
private const val MAX_SNIFF_BYTES = 512
private const val MAX_GZIP_TEXT_PREVIEW_BYTES = 8 * 1024

internal data class AttachmentPromptContent(
    val text: String,
    val truncated: Boolean = false,
)

internal data class ArchiveEntryInfo(
    val name: String,
    val kind: String,
    val sizeBytes: Long?,
    val modifiedMillis: Long? = null,
    val unsafePath: Boolean = false,
    val nestedArchive: Boolean = false,
    val oversized: Boolean = false,
    val suspiciousRatio: Boolean = false,
)

internal data class ArchiveEntryPreview(
    val name: String,
    val kind: String,
    val text: String? = null,
    val imageBytes: ByteArray? = null,
    val truncated: Boolean = false,
)

internal enum class ArchiveGzipVariant {
    TEXT, BINARY, EMPTY
}

internal data class ArchiveInspection(
    val format: String,
    val fileName: String,
    val sizeBytes: Long,
    val entries: List<ArchiveEntryInfo>,
    val totalEntries: Int,
    val listingOmitted: Int,
    val uncompressedTotal: Long,
    val warnings: List<String>,
    val previews: List<ArchiveEntryPreview>,
    val scanLimitReached: Boolean = false,
    val metadataOnly: Boolean = false,
    val gzipVariant: ArchiveGzipVariant? = null,
    val error: String? = null,
)

internal object DocumentAttachmentReader {
    private val cache = object : LinkedHashMap<CacheKey, AttachmentPromptContent>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CacheKey, AttachmentPromptContent>?): Boolean =
            size > 64
    }

    private data class CacheKey(
        val path: String,
        val length: Long,
        val lastModified: Long,
        val fileName: String,
        val mime: String,
        val workspacePath: String?,
        val maxChars: Int,
    )

    fun resetCacheForTests() {
        synchronized(cache) { cache.clear() }
    }

    fun read(
        file: File,
        fileName: String,
        mime: String,
        workspacePath: String?,
        maxChars: Int = MAX_DOCUMENT_PROMPT_CHARS,
        checkActive: () -> Unit = {},
    ): AttachmentPromptContent {
        val displayPath = workspacePath ?: "(app-private storage; not mounted)"
        if (!file.exists() || !file.isFile) {
            return AttachmentPromptContent(
                text = "[ERROR, file not found: ${sanitizeDisplayText(fileName, 240)}. It may have been deleted or is no longer accessible.]",
                truncated = true,
            )
        }
        if (!file.canRead()) {
            return AttachmentPromptContent(
                text = "[ERROR, attachment is not readable: ${sanitizeDisplayText(fileName, 240)}]",
                truncated = true,
            )
        }
        if (maxChars <= 0) {
            return AttachmentPromptContent(
                text = buildString {
                    appendLine("[Attachment content omitted: total attachment prompt budget reached]")
                    appendLine("file_name: ${sanitizeDisplayText(fileName, 240)}")
                    appendLine("file_size: ${file.length()} bytes")
                    appendLine("workspace_path: $displayPath")
                    append("The attachment still exists; use the workspace/file tools to inspect it on demand.")
                },
                truncated = true,
            )
        }
        val canonicalPath = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
        val key = CacheKey(
            path = canonicalPath,
            length = file.length(),
            lastModified = file.lastModified(),
            fileName = fileName,
            mime = mime,
            workspacePath = workspacePath,
            maxChars = maxChars,
        )
        synchronized(cache) { cache[key] }?.let { return it }
        checkActive()
        val content = try {
            readUncached(file, fileName, mime, workspacePath, maxChars, checkActive)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            AttachmentPromptContent(
                text = "[ERROR, failed to read attachment ${sanitizeDisplayText(fileName, 240)}: ${sanitizeDisplayText(e.message ?: e.javaClass.simpleName, 240)}]",
                truncated = true,
            )
        }
        synchronized(cache) { cache[key] = content }
        return content
    }

    private fun readUncached(
        file: File,
        fileName: String,
        mime: String,
        workspacePath: String?,
        maxChars: Int,
        checkActive: () -> Unit,
    ): AttachmentPromptContent {
        val prefix = readPrefix(file, MAX_SNIFF_BYTES)
        if (file.length() > 0L && prefix.isEmpty()) {
            return errorContent("[ERROR, unable to read attachment ${sanitizeDisplayText(fileName, 240)}. Check its permissions or whether it still exists.]")
        }
        val kind = classify(file, fileName, mime, prefix)
        val displayPath = workspacePath ?: "(app-private storage; not mounted)"
        return when (kind) {
            DocumentKind.TEXT -> readTextDocument(
                file = file,
                fileName = fileName,
                mime = mime,
                displayPath = displayPath,
                maxChars = maxChars,
                checkActive = checkActive,
            )
            DocumentKind.PDF -> readPdfDocument(file, fileName, displayPath, maxChars, checkActive)
            DocumentKind.DOCX, DocumentKind.PPTX, DocumentKind.XLSX, DocumentKind.EPUB ->
                readOfficeDocument(kind, file, fileName, displayPath, maxChars, checkActive)
            DocumentKind.ARCHIVE_ZIP, DocumentKind.ARCHIVE_GZIP, DocumentKind.ARCHIVE_TAR,
            DocumentKind.ARCHIVE_7Z, DocumentKind.ARCHIVE_RAR, DocumentKind.ARCHIVE_BZIP2,
            DocumentKind.ARCHIVE_XZ, DocumentKind.ARCHIVE_ZSTD, DocumentKind.ARCHIVE_LZ4,
            DocumentKind.ARCHIVE_OTHER -> describeArchive(
                file = file,
                fileName = fileName,
                mime = mime,
                displayPath = displayPath,
                maxChars = maxChars,
                checkActive = checkActive,
            )
            DocumentKind.LEGACY_OFFICE -> describeBinary(
                file = file,
                fileName = fileName,
                mime = mime,
                displayPath = displayPath,
                label = "legacy Microsoft Office binary",
                reason = "Legacy .doc/.xls/.ppt binary files are not parsed locally. Convert the file to .docx/.xlsx/.pptx or inspect it with workspace tools.",
                maxChars = maxChars,
            )
            DocumentKind.BINARY -> describeBinary(
                file = file,
                fileName = fileName,
                mime = mime,
                displayPath = displayPath,
                label = "binary attachment",
                reason = "Binary data is never inserted into the model prompt or sent as raw bytes. Inspect it with workspace tools if needed.",
                maxChars = maxChars,
            )
        }
    }

    private fun readTextDocument(
        file: File,
        fileName: String,
        mime: String,
        displayPath: String,
        maxChars: Int,
        checkActive: () -> Unit,
    ): AttachmentPromptContent {
        val length = file.length()
        val byteLimit = minOf(
            MAX_TEXT_READ_BYTES.toLong(),
            maxChars.toLong().coerceAtLeast(1L) * 4L + 8L,
            length.coerceAtLeast(0L),
        ).toInt()
        val bytes = readPrefix(file, byteLimit, checkActive)
        if (!isProbablyText(bytes)) {
            return describeBinary(
                file = file,
                fileName = fileName,
                mime = mime,
                displayPath = displayPath,
                label = "binary attachment",
                reason = "The file begins with text but contains binary data later; raw bytes are never inserted into the model prompt. Inspect it with workspace tools if needed.",
                maxChars = maxChars,
            )
        }
        val decoded = decodeTextBestEffort(bytes)
        val capMarker = "\n\n[Attachment text truncated (file size $length bytes). " +
            "Full file: $displayPath. Use workspace tools to read specific ranges instead of re-attaching the whole file.]"
        val capped = capWithMarker(decoded, maxChars, capMarker)
        if (capped.truncated) return capped
        if (bytes.size.toLong() < length) {
            val withNotice = decoded + capMarker
            if (withNotice.length <= maxChars) {
                return AttachmentPromptContent(withNotice, true)
            }
            return capWithMarker(decoded, maxChars, capMarker).let { it.copy(truncated = true) }
        }
        return capped
    }

    private fun readPdfDocument(
        file: File,
        fileName: String,
        displayPath: String,
        maxChars: Int,
        checkActive: () -> Unit,
    ): AttachmentPromptContent {
        if (file.length() > MAX_PARSED_DOCUMENT_BYTES) {
            return errorContent(
                "PDF is too large to parse locally (${file.length()} bytes, limit $MAX_PARSED_DOCUMENT_BYTES). " +
                    "It was not sent as raw bytes; inspect it with workspace tools at $displayPath."
            )
        }
        checkActive()
        val parsed = runCatching { PdfParser.parserPdf(file) }
        if (parsed.isFailure) {
            val error = parsed.exceptionOrNull()
            return errorContent("[ERROR, failed to parse PDF ${sanitizeDisplayText(fileName, 240)}: ${sanitizeDisplayText(error?.message ?: error?.javaClass?.simpleName.orEmpty(), 240)}]")
        }
        val raw = parsed.getOrThrow()
        if (raw.isBlank()) {
            return AttachmentPromptContent(
                "[PDF attachment]\nfileName: ${sanitizeDisplayText(fileName, 240)}\nworkspace_path: $displayPath\nNo extractable text was found (it may be a scanned/image-only PDF).",
                truncated = false,
            )
        }
        return capContent(raw, maxChars, displayPath)
    }

    private fun readOfficeDocument(
        kind: DocumentKind,
        file: File,
        fileName: String,
        displayPath: String,
        maxChars: Int,
        checkActive: () -> Unit,
    ): AttachmentPromptContent {
        if (file.length() > MAX_PARSED_DOCUMENT_BYTES) {
            return errorContent(
                "${kind.displayName()} is too large to parse locally (${file.length()} bytes, limit $MAX_PARSED_DOCUMENT_BYTES). " +
                    "It was not sent as raw bytes; inspect it with workspace tools at $displayPath."
            )
        }
        checkActive()
        validateZipContainer(
            file = file,
            maxEntryBytes = MAX_OFFICE_ENTRY_BYTES,
            maxTotalBytes = MAX_OFFICE_UNCOMPRESSED_BYTES,
        )?.let { reason ->
            return errorContent("[ERROR, ${kind.displayName()} ${sanitizeDisplayText(fileName, 240)} is not a safe/readable ZIP container: $reason]")
        }
        val raw = when (kind) {
            DocumentKind.DOCX -> DocxParser.parse(file)
            DocumentKind.PPTX -> PptxParser.parse(file)
            DocumentKind.XLSX -> renderXlsx(file)
            DocumentKind.EPUB -> EpubParser.parse(file)
            else -> error("unexpected document kind")
        }
        if (raw.startsWith("Error parsing ") || raw.startsWith("Unable to ")) {
            return errorContent(
                "[ERROR, failed to parse ${kind.displayName()} ${sanitizeDisplayText(fileName, 240)}: " +
                    "${sanitizeDisplayText(raw, 300)}]"
            )
        }
        if (raw.isBlank()) {
            return AttachmentPromptContent(
                "[Document attachment]\nfileName: ${sanitizeDisplayText(fileName, 240)}\nworkspace_path: $displayPath\nNo readable text was extracted.",
                truncated = false,
            )
        }
        return capContent(raw, maxChars, displayPath)
    }

    private fun renderXlsx(file: File): String {
        val sheets = XlsxParser.parse(file, maxRows = 120, maxSheets = 3)
        if (sheets.isEmpty()) return ""
        return buildString {
            sheets.forEach { sheet ->
                appendLine("## ${sanitizeDisplayText(sheet.name, 200)}")
                sheet.rows.forEach { row ->
                    appendLine(row.joinToString(" | ") { cell ->
                        sanitizeDisplayText(cell.replace('\n', ' ').replace('\r', ' '), 500)
                    })
                }
                if (sheet.truncated) appendLine("... (sheet truncated)")
                appendLine()
            }
        }.trim()
    }

    /**
     * Reusable bounded archive inspection shared by document prompt expansion and the in-app
     * ArchivePreview UI. It never extracts an archive to disk and stops reading at fixed limits.
     */
    fun inspectArchive(
        file: File,
        fileName: String,
        mime: String,
        displayPath: String? = null,
        checkActive: () -> Unit = {},
        includeImagePreviews: Boolean = false,
    ): ArchiveInspection {
        val pathLabel = displayPath ?: "(app-private storage)"
        if (!file.exists() || !file.isFile) {
            return archiveError(
                "archive", fileName, 0L,
                "[ERROR, archive ${sanitizeDisplayText(fileName, 240)} was not found. Path: $pathLabel]",
            )
        }
        if (!file.canRead()) {
            return archiveError(
                "archive", fileName, file.length(),
                "[ERROR, archive ${sanitizeDisplayText(fileName, 240)} is not readable. Path: $pathLabel]",
            )
        }
        if (file.length() > MAX_ARCHIVE_FILE_BYTES) {
            return archiveError(
                "archive", fileName, file.length(),
                "[ERROR, archive ${sanitizeDisplayText(fileName, 240)} is too large to inspect locally " +
                    "(${file.length()} bytes, limit $MAX_ARCHIVE_FILE_BYTES). Raw bytes were not sent to the model. Path: $pathLabel]",
            )
        }
        val prefix = readPrefix(file, MAX_SNIFF_BYTES, checkActive)
        return when (val kind = classify(file, fileName, mime, prefix)) {
            DocumentKind.ARCHIVE_ZIP -> inspectZipArchive(
                file, fileName, pathLabel, checkActive, includeImagePreviews,
            )
            DocumentKind.ARCHIVE_GZIP -> inspectGzipArchive(
                file, fileName, pathLabel, checkActive, includeImagePreviews,
            )
            DocumentKind.ARCHIVE_TAR -> inspectTarArchive(
                FileInputStream(file).buffered(),
                fileName = fileName,
                archiveSize = file.length(),
                format = "tar",
                pathLabel = pathLabel,
                checkActive = checkActive,
                includeImagePreviews = includeImagePreviews,
            )
            DocumentKind.ARCHIVE_7Z, DocumentKind.ARCHIVE_RAR, DocumentKind.ARCHIVE_BZIP2,
            DocumentKind.ARCHIVE_XZ, DocumentKind.ARCHIVE_ZSTD, DocumentKind.ARCHIVE_LZ4,
            DocumentKind.ARCHIVE_OTHER -> inspectUnsupportedArchive(kind, file, fileName, prefix)
            else -> archiveError(
                kind.displayName(), fileName, file.length(),
                "[ERROR, archive ${sanitizeDisplayText(fileName, 240)} is not a supported archive format. Path: $pathLabel]",
            )
        }
    }

    private fun archiveError(
        format: String,
        fileName: String,
        sizeBytes: Long,
        message: String,
    ) = ArchiveInspection(
        format = format,
        fileName = fileName,
        sizeBytes = sizeBytes,
        entries = emptyList(),
        totalEntries = 0,
        listingOmitted = 0,
        uncompressedTotal = 0L,
        warnings = emptyList(),
        previews = emptyList(),
        error = message,
    )

    private fun inspectZipArchive(
        file: File,
        fileName: String,
        pathLabel: String,
        checkActive: () -> Unit,
        includeImagePreviews: Boolean,
    ): ArchiveInspection {
        if (file.length() > MAX_ARCHIVE_FILE_BYTES) {
            return archiveError(
                "zip", fileName, file.length(),
                "[ERROR, archive ${sanitizeDisplayText(fileName, 240)} is too large to inspect locally " +
                    "(${file.length()} bytes, limit $MAX_ARCHIVE_FILE_BYTES). Raw bytes were not sent to the model. Path: $pathLabel]",
            )
        }
        val zip = openZipFile(file)
            ?: return archiveError(
                "zip", fileName, file.length(),
                "[ERROR, archive ${sanitizeDisplayText(fileName, 240)} is not a readable ZIP file. Raw bytes were not sent to the model. Path: $pathLabel]",
            )
        zip.use { archive ->
            val entries = ArrayList<ArchiveEntryInfo>()
            val textCandidates = ArrayList<ZipEntry>()
            val imageCandidates = ArrayList<ZipEntry>()
            val warnings = ArrayList<String>()
            var scanned = 0
            var listed = 0
            var listedOmitted = 0
            var totalUncompressed = 0L
            var unsafePaths = 0
            var nestedArchives = 0
            var oversizedEntries = 0
            var suspiciousRatios = 0
            var entryLimitReached = false
            var totalLimitExceeded = false

            for (entry in archive.entries().asSequence()) {
                checkActive()
                if (scanned >= MAX_ARCHIVE_ENTRIES_SCANNED) {
                    entryLimitReached = true
                    break
                }
                scanned++
                val name = entry.name.orEmpty()
                val unsafePath = isUnsafeArchivePath(name)
                if (unsafePath) unsafePaths++
                val sizeKnown = entry.size.takeIf { it >= 0L }
                val size = sizeKnown ?: 0L
                val compressed = entry.compressedSize.takeIf { it >= 0L } ?: 0L
                totalUncompressed = saturatingAdd(totalUncompressed, size)
                val oversized = size > MAX_ARCHIVE_ENTRY_BYTES
                if (oversized) oversizedEntries++
                val suspicious = isSuspiciousZipEntry(size, compressed)
                if (suspicious) suspiciousRatios++
                val nested = !entry.isDirectory && isNestedArchiveName(name)
                if (nested) nestedArchives++
                val type = classifyArchiveEntry(name, entry.isDirectory)
                val modified = entry.time.takeIf { it > 0L }

                if (listed < MAX_ARCHIVE_ENTRIES_LISTED) {
                    listed++
                    entries += ArchiveEntryInfo(
                        name = name,
                        kind = type,
                        sizeBytes = sizeKnown,
                        modifiedMillis = modified,
                        unsafePath = unsafePath,
                        nestedArchive = nested,
                        oversized = oversized,
                        suspiciousRatio = suspicious,
                    )
                } else {
                    listedOmitted++
                }

                if (!entry.isDirectory && !unsafePath && !nested && !suspicious && !oversized &&
                    type == "text" && textCandidates.size < MAX_ARCHIVE_PREVIEW_ENTRIES &&
                    size <= MAX_ARCHIVE_PREVIEW_BYTES_PER_ENTRY * 4L
                ) {
                    textCandidates += entry
                }
                if (includeImagePreviews && !entry.isDirectory && !unsafePath && !nested && !suspicious &&
                    !oversized && type == "image" &&
                    size in 1L..MAX_ARCHIVE_IMAGE_PREVIEW_BYTES_PER_ENTRY &&
                    imageCandidates.size < MAX_ARCHIVE_IMAGE_PREVIEW_ENTRIES
                ) {
                    imageCandidates += entry
                }
            }
            if (totalUncompressed > MAX_ARCHIVE_UNCOMPRESSED_BYTES) {
                totalLimitExceeded = true
                textCandidates.clear()
                imageCandidates.clear()
            }

            val previews = ArrayList<ArchiveEntryPreview>()
            var previewCharsLeft = MAX_ARCHIVE_PREVIEW_CHARS
            var previewBytesLeft = MAX_ARCHIVE_PREVIEW_TOTAL_BYTES
            var previewFailed = 0
            var previewTruncated = false
            var textPreviewsShown = 0
            for (entry in textCandidates) {
                checkActive()
                if (previewCharsLeft <= 0 || previewBytesLeft <= 0 ||
                    textPreviewsShown >= MAX_ARCHIVE_PREVIEW_ENTRIES
                ) break
                val previewLimit = minOf(MAX_ARCHIVE_PREVIEW_BYTES_PER_ENTRY, previewBytesLeft)
                val bytes = runCatching {
                    archive.getInputStream(entry).use { input -> readUpTo(input, previewLimit, checkActive) }
                }.getOrNull()
                if (bytes == null) {
                    previewFailed++
                    continue
                }
                if (bytes.isEmpty()) continue
                if (!isProbablyText(bytes)) continue
                val decoded = decodeTextBestEffort(bytes)
                val shown = decoded.take(previewCharsLeft)
                if (shown.isEmpty()) continue
                val truncated = entry.size > bytes.size || shown.length < decoded.length
                if (truncated) previewTruncated = true
                previews += ArchiveEntryPreview(
                    name = entry.name.orEmpty(),
                    kind = "text",
                    text = shown,
                    truncated = truncated,
                )
                textPreviewsShown++
                previewCharsLeft -= shown.length
                previewBytesLeft -= bytes.size
            }

            var imagePreviewsShown = 0
            var imagePreviewFailed = 0
            var imageBytesLeft = MAX_ARCHIVE_IMAGE_PREVIEW_TOTAL_BYTES
            for (entry in imageCandidates) {
                checkActive()
                if (imagePreviewsShown >= MAX_ARCHIVE_IMAGE_PREVIEW_ENTRIES || imageBytesLeft <= 0) break
                val declaredSize = entry.size.takeIf { it in 1L..MAX_ARCHIVE_IMAGE_PREVIEW_BYTES_PER_ENTRY }
                if (declaredSize == null) continue
                val previewLimit = minOf(MAX_ARCHIVE_IMAGE_PREVIEW_BYTES_PER_ENTRY.toLong(), imageBytesLeft)
                    .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                val bytes = runCatching {
                    archive.getInputStream(entry).use { input -> readUpTo(input, previewLimit, checkActive) }
                }.getOrNull()
                if (bytes == null) {
                    imagePreviewFailed++
                    continue
                }
                if (bytes.isEmpty() || !looksLikeRasterImage(bytes)) continue
                previews += ArchiveEntryPreview(
                    name = entry.name.orEmpty(),
                    kind = "image",
                    imageBytes = bytes,
                    truncated = entry.size > bytes.size,
                )
                imagePreviewsShown++
                imageBytesLeft -= bytes.size
            }

            if (entryLimitReached) warnings += "entry scan stopped at $MAX_ARCHIVE_ENTRIES_SCANNED entries; more entries may exist"
            if (listedOmitted > 0) warnings += "$listedOmitted entries omitted from the listing (limit $MAX_ARCHIVE_ENTRIES_LISTED)"
            if (unsafePaths > 0) warnings += "$unsafePaths unsafe paths (absolute/traversal) were listed but never read"
            if (nestedArchives > 0) warnings += "$nestedArchives nested archives were not expanded"
            if (oversizedEntries > 0) warnings += "$oversizedEntries entries exceed the $MAX_ARCHIVE_ENTRY_BYTES byte entry limit"
            if (totalLimitExceeded) warnings += "declared uncompressed size exceeds $MAX_ARCHIVE_UNCOMPRESSED_BYTES bytes; the archive was not extracted"
            if (suspiciousRatios > 0) warnings += "$suspiciousRatios entries have a suspicious compression ratio and were not previewed"
            if (previewFailed > 0) warnings += "$previewFailed preview entries could not be read (encrypted or corrupt)"
            if (imagePreviewFailed > 0) warnings += "$imagePreviewFailed image preview entries could not be read (encrypted or corrupt)"
            if (previewTruncated) warnings += "text previews are truncated; the full entries remain in the archive"

            return ArchiveInspection(
                format = "zip",
                fileName = fileName,
                sizeBytes = file.length(),
                entries = entries,
                totalEntries = scanned,
                listingOmitted = listedOmitted,
                uncompressedTotal = totalUncompressed,
                warnings = warnings,
                previews = previews,
                scanLimitReached = entryLimitReached,
                metadataOnly = false,
            )
        }
    }

    private fun inspectGzipArchive(
        file: File,
        fileName: String,
        pathLabel: String,
        checkActive: () -> Unit,
        includeImagePreviews: Boolean,
    ): ArchiveInspection {
        val raw = runCatching { GZIPInputStream(FileInputStream(file).buffered()) }
            .getOrElse {
                return archiveError(
                    "gzip", fileName, file.length(),
                    "[ERROR, archive ${sanitizeDisplayText(fileName, 240)} is not a readable gzip stream: " +
                        "${sanitizeDisplayText(it.message ?: it.javaClass.simpleName, 160)}. Path: $pathLabel]",
                )
            }
        raw.use { gzip ->
            val prefix = readUpTo(gzip, MAX_SNIFF_BYTES, checkActive)
            val payloadName = gzipPayloadName(fileName)
            if (prefix.isEmpty()) {
                return ArchiveInspection(
                    format = "gzip",
                    fileName = fileName,
                    sizeBytes = file.length(),
                    entries = emptyList(),
                    totalEntries = 0,
                    listingOmitted = 0,
                    uncompressedTotal = 0L,
                    warnings = emptyList(),
                    previews = emptyList(),
                    metadataOnly = true,
                    gzipVariant = ArchiveGzipVariant.EMPTY,
                )
            }
            if (looksLikeTar(prefix)) {
                val rest = SequenceInputStream(ByteArrayInputStream(prefix), gzip)
                return inspectTarArchive(
                    input = rest,
                    fileName = fileName,
                    archiveSize = file.length(),
                    format = "tar.gz",
                    pathLabel = pathLabel,
                    checkActive = checkActive,
                    includeImagePreviews = includeImagePreviews,
                )
            }
            val extraBudget = (MAX_GZIP_TEXT_PREVIEW_BYTES - prefix.size).coerceAtLeast(0)
            val rest = if (extraBudget > 0) readUpTo(gzip, extraBudget, checkActive) else ByteArray(0)
            val bytes = prefix + rest
            if (!isProbablyText(bytes)) {
                return ArchiveInspection(
                    format = "gzip",
                    fileName = fileName,
                    sizeBytes = file.length(),
                    entries = listOf(ArchiveEntryInfo(payloadName, "binary", null)),
                    totalEntries = 1,
                    listingOmitted = 0,
                    uncompressedTotal = 0L,
                    warnings = emptyList(),
                    previews = emptyList(),
                    metadataOnly = true,
                    gzipVariant = ArchiveGzipVariant.BINARY,
                )
            }
            val decoded = decodeTextBestEffort(bytes)
            val shown = decoded.take(MAX_ARCHIVE_PREVIEW_CHARS)
            val truncated = bytes.size >= MAX_GZIP_TEXT_PREVIEW_BYTES || shown.length < decoded.length
            return ArchiveInspection(
                format = "gzip",
                fileName = fileName,
                sizeBytes = file.length(),
                entries = listOf(ArchiveEntryInfo(payloadName, "text", null)),
                totalEntries = 1,
                listingOmitted = 0,
                uncompressedTotal = bytes.size.toLong(),
                warnings = emptyList(),
                previews = listOf(
                    ArchiveEntryPreview(
                        name = payloadName,
                        kind = "text",
                        text = shown,
                        truncated = truncated,
                    )
                ),
                metadataOnly = false,
                gzipVariant = ArchiveGzipVariant.TEXT,
            )
        }
    }

    private fun inspectTarArchive(
        input: InputStream,
        fileName: String,
        archiveSize: Long,
        format: String,
        pathLabel: String,
        checkActive: () -> Unit,
        includeImagePreviews: Boolean,
    ): ArchiveInspection {
        input.use { stream ->
            val entries = ArrayList<ArchiveEntryInfo>()
            val previews = ArrayList<ArchiveEntryPreview>()
            val warnings = ArrayList<String>()
            val budget = ScanBudget(MAX_TAR_SCAN_BYTES)
            var scanned = 0
            var listed = 0
            var listedOmitted = 0
            var totalUncompressed = 0L
            var unsafePaths = 0
            var nestedArchives = 0
            var oversizedEntries = 0
            var textPreviewsShown = 0
            var previewCharsLeft = MAX_ARCHIVE_PREVIEW_CHARS
            var previewBytesLeft = MAX_ARCHIVE_PREVIEW_TOTAL_BYTES
            var imagePreviewsShown = 0
            var imageBytesLeft = MAX_ARCHIVE_IMAGE_PREVIEW_TOTAL_BYTES
            var stoppedForScanLimit = false
            var invalid = false
            var pendingLongName: String? = null
            val block = ByteArray(512)

            while (true) {
                checkActive()
                val headerRead = readFullyUpTo(stream, block, 0, block.size, budget)
                if (headerRead <= 0) break
                if (headerRead < block.size) {
                    if (budget.remaining <= 0) stoppedForScanLimit = true
                    else invalid = true
                    break
                }
                if (block.all { it == 0.toByte() }) break
                val rawName = parseTarString(block, 0, 100)
                val prefix = parseTarString(block, 345, 155)
                val name = pendingLongName ?: if (prefix.isNotEmpty()) "$prefix/$rawName" else rawName
                pendingLongName = null
                val size = parseTarNumber(block, 124, 12)
                if (size == null || size < 0 || rawName.isBlank()) {
                    invalid = true
                    break
                }
                val type = (block[156].toInt() and 0xFF).toChar()
                val paddedSize = ((size + 511L) / 512L) * 512L
                if (type == 'x' || type == 'g' || type == 'L' || type == 'K') {
                    if (type == 'L' && size in 1L..4096L) {
                        val data = readBytesUpTo(stream, size.toInt(), budget)
                        pendingLongName = data.toString(StandardCharsets.UTF_8).trimEnd('\u0000', '\n')
                        val remaining = (paddedSize - data.size).coerceAtLeast(0L)
                        skipUpTo(stream, remaining, budget)
                    } else {
                        skipUpTo(stream, paddedSize, budget)
                    }
                    if (budget.remaining <= 0) {
                        stoppedForScanLimit = true
                        break
                    }
                    continue
                }
                if (scanned >= MAX_TAR_ENTRIES) {
                    stoppedForScanLimit = true
                    break
                }
                scanned++
                val isDir = type == '5' || name.endsWith("/")
                val unsafePath = isUnsafeArchivePath(name)
                if (unsafePath) unsafePaths++
                val nested = !isDir && isNestedArchiveName(name)
                if (nested) nestedArchives++
                val oversized = !isDir && size > MAX_ARCHIVE_ENTRY_BYTES
                if (oversized) oversizedEntries++
                totalUncompressed = saturatingAdd(totalUncompressed, size)
                val entryType = classifyArchiveEntry(name, isDir)
                val mtime = parseTarNumber(block, 136, 12)?.takeIf { it > 0L }?.let { it * 1000L }
                if (listed < MAX_ARCHIVE_ENTRIES_LISTED) {
                    listed++
                    entries += ArchiveEntryInfo(
                        name = name,
                        kind = entryType,
                        sizeBytes = size,
                        modifiedMillis = mtime,
                        unsafePath = unsafePath,
                        nestedArchive = nested,
                        oversized = oversized,
                    )
                } else {
                    listedOmitted++
                }

                val wantText = !isDir && !unsafePath && !nested && !oversized && entryType == "text" &&
                    textPreviewsShown < MAX_ARCHIVE_PREVIEW_ENTRIES && previewCharsLeft > 0 &&
                    previewBytesLeft > 0 && size in 1L..(MAX_ARCHIVE_PREVIEW_BYTES_PER_ENTRY * 4L)
                val wantImage = includeImagePreviews && !isDir && !unsafePath && !nested && !oversized &&
                    entryType == "image" && size in 1L..MAX_ARCHIVE_IMAGE_PREVIEW_BYTES_PER_ENTRY &&
                    imagePreviewsShown < MAX_ARCHIVE_IMAGE_PREVIEW_ENTRIES && imageBytesLeft > 0
                if (wantText || wantImage) {
                    val perEntryLimit = if (wantImage) {
                        MAX_ARCHIVE_IMAGE_PREVIEW_BYTES_PER_ENTRY
                    } else {
                        MAX_ARCHIVE_PREVIEW_BYTES_PER_ENTRY
                    }
                    val bytesLeft = if (wantImage) imageBytesLeft else previewBytesLeft.toLong()
                    val readLimit = minOf(
                        size,
                        perEntryLimit.toLong(),
                        bytesLeft,
                        budget.remaining.coerceAtMost(Int.MAX_VALUE.toLong()),
                    ).coerceAtLeast(0L).toInt()
                    val data = readBytesUpTo(stream, readLimit, budget)
                    val remaining = (paddedSize - data.size).coerceAtLeast(0L)
                    skipUpTo(stream, remaining, budget)
                    if (wantImage) {
                        if (data.isNotEmpty() && looksLikeRasterImage(data)) {
                            previews += ArchiveEntryPreview(
                                name = name,
                                kind = "image",
                                imageBytes = data,
                                truncated = size > data.size,
                            )
                            imagePreviewsShown++
                            imageBytesLeft -= data.size
                        }
                    } else if (data.isNotEmpty() && isProbablyText(data)) {
                        val decoded = decodeTextBestEffort(data)
                        val shown = decoded.take(previewCharsLeft)
                        if (shown.isNotEmpty()) {
                            previews += ArchiveEntryPreview(
                                name = name,
                                kind = "text",
                                text = shown,
                                truncated = size > data.size || shown.length < decoded.length,
                            )
                            textPreviewsShown++
                            previewCharsLeft -= shown.length
                            previewBytesLeft -= data.size
                        }
                    }
                    if (budget.remaining <= 0) {
                        stoppedForScanLimit = true
                        break
                    }
                } else {
                    skipUpTo(stream, paddedSize, budget)
                    if (budget.remaining <= 0) {
                        stoppedForScanLimit = true
                        break
                    }
                }
            }

            val totalLimitExceeded = totalUncompressed > MAX_ARCHIVE_UNCOMPRESSED_BYTES
            if (totalLimitExceeded) previews.clear()
            if (invalid) warnings += "tar structure could not be fully parsed; the remaining entries were not inspected"
            if (stoppedForScanLimit) warnings += "scan stopped at the bounded limit (${MAX_TAR_SCAN_BYTES} bytes / $MAX_TAR_ENTRIES entries); remaining entries were not inspected"
            if (listedOmitted > 0) warnings += "$listedOmitted entries omitted from the listing (limit $MAX_ARCHIVE_ENTRIES_LISTED)"
            if (unsafePaths > 0) warnings += "$unsafePaths unsafe paths were listed but never read"
            if (nestedArchives > 0) warnings += "$nestedArchives nested archives were not expanded"
            if (oversizedEntries > 0) warnings += "$oversizedEntries entries exceed the $MAX_ARCHIVE_ENTRY_BYTES byte entry limit"
            if (totalLimitExceeded) warnings += "declared uncompressed size exceeds $MAX_ARCHIVE_UNCOMPRESSED_BYTES bytes; the archive was not extracted"

            return ArchiveInspection(
                format = format,
                fileName = fileName,
                sizeBytes = archiveSize,
                entries = entries,
                totalEntries = scanned,
                listingOmitted = listedOmitted,
                uncompressedTotal = totalUncompressed,
                warnings = warnings,
                previews = previews,
                scanLimitReached = stoppedForScanLimit,
                metadataOnly = false,
            )
        }
    }

    private fun inspectUnsupportedArchive(
        kind: DocumentKind,
        file: File,
        fileName: String,
        prefix: ByteArray,
    ): ArchiveInspection {
        val expected = kind.displayName()
        val magicMatches = when (kind) {
            DocumentKind.ARCHIVE_7Z -> startsWith(prefix, 0x37, 0x7A, 0xBC, 0xAF, 0x27, 0x1C)
            DocumentKind.ARCHIVE_RAR -> startsWith(prefix, 0x52, 0x61, 0x72, 0x21, 0x1A, 0x07)
            DocumentKind.ARCHIVE_BZIP2 -> startsWith(prefix, 0x42, 0x5A, 0x68)
            DocumentKind.ARCHIVE_XZ -> startsWith(prefix, 0xFD, 0x37, 0x7A, 0x58, 0x5A, 0x00)
            DocumentKind.ARCHIVE_ZSTD -> startsWith(prefix, 0x28, 0xB5, 0x2F, 0xFD)
            DocumentKind.ARCHIVE_LZ4 -> startsWith(prefix, 0x04, 0x22, 0x4D, 0x18)
            else -> true
        }
        val warnings = if (!magicMatches) {
            listOf("the file signature does not match the expected $expected format; the file may be corrupt, renamed, or encrypted")
        } else {
            emptyList()
        }
        return ArchiveInspection(
            format = expected,
            fileName = fileName,
            sizeBytes = file.length(),
            entries = emptyList(),
            totalEntries = 0,
            listingOmitted = 0,
            uncompressedTotal = 0L,
            warnings = warnings,
            previews = emptyList(),
            metadataOnly = true,
        )
    }

    private fun renderArchivePrompt(
        inspection: ArchiveInspection,
        displayPath: String,
        maxChars: Int,
    ): AttachmentPromptContent {
        inspection.error?.let { return errorContent(it) }
        val gzipVariant = inspection.gzipVariant
        if (gzipVariant != null) {
            val summary = when (gzipVariant) {
                ArchiveGzipVariant.EMPTY -> buildString {
                    appendLine("[Archive attachment]")
                    appendLine("format: gzip")
                    appendLine("file_size: ${inspection.sizeBytes} bytes")
                    appendLine("workspace_path: $displayPath")
                    append("Empty gzip stream.")
                }
                ArchiveGzipVariant.BINARY -> buildString {
                    appendLine("[Archive attachment (metadata only)]")
                    appendLine("format: gzip")
                    appendLine("file_name: ${sanitizeDisplayText(inspection.fileName, 240)}")
                    appendLine("file_size: ${inspection.sizeBytes} bytes")
                    appendLine("workspace_path: $displayPath")
                    appendLine("note: The gzip payload is binary and was NOT sent to the model or fully decompressed. Use workspace tools (for example gzip -dc | head, or tar if it contains a tarball) on the path above if needed.")
                }
                ArchiveGzipVariant.TEXT -> buildString {
                    appendLine("[Gzip-compressed text attachment]")
                    appendLine("format: gzip")
                    appendLine("file_name: ${sanitizeDisplayText(inspection.fileName, 240)}")
                    appendLine("file_size: ${inspection.sizeBytes} bytes")
                    appendLine("workspace_path: $displayPath")
                    appendLine("note: Raw compressed bytes were NOT sent to the model. Only a bounded decompressed text preview is shown; use workspace tools for the full file.")
                    appendLine("preview:")
                    append(inspection.previews.firstOrNull { it.text != null }?.text.orEmpty())
                }
            }
            return capContent(summary, maxChars, displayPath)
        }
        if (inspection.metadataOnly) {
            val summary = buildString {
                appendLine("[Archive attachment (metadata only)]")
                appendLine("format: ${inspection.format}")
                appendLine("file_name: ${sanitizeDisplayText(inspection.fileName, 240)}")
                appendLine("file_size: ${inspection.sizeBytes} bytes")
                appendLine("workspace_path: $displayPath")
                inspection.warnings.forEach { appendLine("warning: $it") }
                appendLine("note: This archive format cannot be safely listed with the built-in ZIP reader. Raw bytes were NOT sent to the model and nothing was extracted. Use workspace shell tools on the path above if available (for example 7z l / unrar l / tar -tjf) or report the limitation.")
            }
            return capContent(summary, maxChars, displayPath)
        }
        val isZip = inspection.format == "zip"
        val summary = buildString {
            appendLine("[Archive attachment]")
            appendLine("format: ${inspection.format}")
            appendLine("file_name: ${sanitizeDisplayText(inspection.fileName, 240)}")
            appendLine("file_size: ${inspection.sizeBytes} bytes")
            append("entries: ")
            if (inspection.scanLimitReached) {
                if (isZip) {
                    append("at least ${inspection.totalEntries} (scan limit reached)")
                } else {
                    append(inspection.totalEntries).append(" (scan limit reached)")
                }
            } else {
                append(inspection.totalEntries)
            }
            appendLine()
            append("uncompressed_total: ")
            if (isZip && inspection.scanLimitReached) append("≥")
            append(inspection.uncompressedTotal).appendLine(" bytes")
            appendLine("workspace_path: $displayPath")
            inspection.warnings.forEach { appendLine("warning: $it") }
            if (isZip) {
                appendLine("note: Raw archive bytes and decompressed contents were NOT sent to the model. Only bounded metadata/previews are shown. Use workspace shell/file tools on the path above (for example unzip -l / unzip -p) to read or extract specific entries on demand.")
            } else {
                appendLine("note: Raw archive bytes and decompressed contents were NOT sent to the model. Only bounded metadata/previews are shown. Use workspace tools (for example tar -tf / tar -xOf) on the path above to inspect entries on demand.")
            }
            if (inspection.entries.isNotEmpty()) {
                appendLine("entries:")
                inspection.entries.forEach { entry ->
                    append("- \"").append(quoteArchiveName(entry.name)).append("\" — ").append(entry.kind)
                    append(", ")
                    if (entry.sizeBytes != null) {
                        append(entry.sizeBytes).append(" bytes")
                    } else {
                        append("size unknown")
                    }
                    entry.modifiedMillis?.let { millis ->
                        formatTimestamp(millis)?.let { append(", modified=").append(it) }
                    }
                    if (entry.unsafePath) append(" [unsafe path]")
                    if (entry.nestedArchive) append(" [nested archive, not expanded]")
                    if (entry.oversized) append(" [exceeds entry size limit]")
                    if (entry.suspiciousRatio) append(" [suspicious compression ratio]")
                    append('\n')
                }
            }
            val textPreviews = inspection.previews.filter { it.kind == "text" && it.text != null }
            if (textPreviews.isNotEmpty()) {
                appendLine("previews:")
                textPreviews.forEach { preview ->
                    append("--- \"").append(quoteArchiveName(preview.name)).append("\" ---\n")
                    append(preview.text.orEmpty())
                    if (!preview.text.orEmpty().endsWith("\n")) append('\n')
                }
            }
        }
        return capContent(summary, maxChars, displayPath)
    }

    private fun looksLikeRasterImage(bytes: ByteArray): Boolean =
        startsWith(bytes, 0x89, 0x50, 0x4E, 0x47) ||
            startsWith(bytes, 0xFF, 0xD8, 0xFF) ||
            ascii(bytes, 0, 4) == "GIF8" ||
            (ascii(bytes, 0, 4) == "RIFF" && ascii(bytes, 8, 4) == "WEBP") ||
            startsWith(bytes, 0x42, 0x4D)

    private fun gzipPayloadName(fileName: String): String {
        val lower = fileName.lowercase(Locale.ROOT)
        val stripped = when {
            lower.endsWith(".tar.gz") || lower.endsWith(".tar.bz2") || lower.endsWith(".tar.xz") -> {
                val suffix = when {
                    lower.endsWith(".tar.gz") -> ".gz"
                    lower.endsWith(".tar.bz2") -> ".bz2"
                    else -> ".xz"
                }
                fileName.dropLast(suffix.length)
            }
            lower.endsWith(".gz") || lower.endsWith(".gzip") -> fileName.substring(0, fileName.lastIndexOf('.'))
            lower.endsWith(".tgz") || lower.endsWith(".txz") || lower.endsWith(".tbz2") ->
                fileName.substring(0, fileName.lastIndexOf('.')) + ".tar"
            else -> fileName
        }
        return stripped.ifBlank { "payload" }
    }

    private fun describeArchive(
        file: File,
        fileName: String,
        mime: String,
        displayPath: String,
        maxChars: Int,
        checkActive: () -> Unit,
    ): AttachmentPromptContent {
        val inspection = inspectArchive(
            file = file,
            fileName = fileName,
            mime = mime,
            displayPath = displayPath,
            checkActive = checkActive,
            includeImagePreviews = false,
        )
        return renderArchivePrompt(inspection, displayPath, maxChars)
    }

    private fun describeZip(
        file: File,
        fileName: String,
        displayPath: String,
        maxChars: Int,
        checkActive: () -> Unit,
    ): AttachmentPromptContent {
        if (file.length() > MAX_ARCHIVE_FILE_BYTES) {
            return errorContent(
                "[ERROR, archive ${sanitizeDisplayText(fileName, 240)} is too large to inspect locally " +
                    "(${file.length()} bytes, limit $MAX_ARCHIVE_FILE_BYTES). Raw bytes were not sent to the model. Path: $displayPath]"
            )
        }
        val zip = openZipFile(file)
            ?: return errorContent("[ERROR, archive ${sanitizeDisplayText(fileName, 240)} is not a readable ZIP file. Raw bytes were not sent to the model. Path: $displayPath]")
        zip.use { archive ->
            val listing = StringBuilder()
            val previewCandidates = ArrayList<ZipEntry>()
            val warnings = ArrayList<String>()
            var scanned = 0
            var listed = 0
            var listedOmitted = 0
            var totalUncompressed = 0L
            var unsafePaths = 0
            var nestedArchives = 0
            var oversizedEntries = 0
            var suspiciousRatios = 0
            var entryLimitReached = false
            var totalLimitExceeded = false

            for (entry in archive.entries().asSequence()) {
                checkActive()
                if (scanned >= MAX_ARCHIVE_ENTRIES_SCANNED) {
                    entryLimitReached = true
                    break
                }
                scanned++
                val name = entry.name.orEmpty()
                val unsafePath = isUnsafeArchivePath(name)
                if (unsafePath) unsafePaths++
                val size = entry.size.takeIf { it >= 0L } ?: 0L
                val compressed = entry.compressedSize.takeIf { it >= 0L } ?: 0L
                totalUncompressed = saturatingAdd(totalUncompressed, size)
                if (size > MAX_ARCHIVE_ENTRY_BYTES) oversizedEntries++
                val suspicious = isSuspiciousZipEntry(size, compressed)
                if (suspicious) suspiciousRatios++
                val nested = !entry.isDirectory && isNestedArchiveName(name)
                if (nested) nestedArchives++
                val type = classifyArchiveEntry(name, entry.isDirectory)

                if (listed < MAX_ARCHIVE_ENTRIES_LISTED) {
                    listed++
                    listing.append("- \"").append(quoteArchiveName(name)).append("\" — ").append(type)
                    listing.append(", ")
                    listing.append(if (entry.size >= 0) "${entry.size} bytes" else "size unknown")
                    entry.time.takeIf { it > 0L }?.let { millis ->
                        formatTimestamp(millis)?.let { listing.append(", modified=").append(it) }
                    }
                    if (unsafePath) listing.append(" [unsafe path]")
                    if (nested) listing.append(" [nested archive, not expanded]")
                    if (size > MAX_ARCHIVE_ENTRY_BYTES) listing.append(" [exceeds entry size limit]")
                    if (suspicious) listing.append(" [suspicious compression ratio]")
                    listing.append('\n')
                } else {
                    listedOmitted++
                }

                if (!entry.isDirectory && !unsafePath && !nested && !suspicious &&
                    type == "text" && previewCandidates.size < MAX_ARCHIVE_PREVIEW_ENTRIES &&
                    entry.size <= MAX_ARCHIVE_PREVIEW_BYTES_PER_ENTRY * 4L
                ) {
                    previewCandidates += entry
                }
            }
            if (totalUncompressed > MAX_ARCHIVE_UNCOMPRESSED_BYTES) totalLimitExceeded = true
            if (totalLimitExceeded) previewCandidates.clear()

            val previews = StringBuilder()
            var previewCharsLeft = MAX_ARCHIVE_PREVIEW_CHARS
            var previewBytesLeft = MAX_ARCHIVE_PREVIEW_TOTAL_BYTES
            var previewFailed = 0
            var previewTruncated = false
            for (entry in previewCandidates) {
                checkActive()
                if (previewCharsLeft <= 0 || previewBytesLeft <= 0) break
                val previewLimit = minOf(MAX_ARCHIVE_PREVIEW_BYTES_PER_ENTRY, previewBytesLeft)
                val bytes = runCatching {
                    archive.getInputStream(entry).use { input -> readUpTo(input, previewLimit, checkActive) }
                }.getOrNull()
                if (bytes == null) {
                    previewFailed++
                    continue
                }
                if (bytes.isEmpty()) continue
                if (!isProbablyText(bytes)) continue
                val decoded = decodeTextBestEffort(bytes)
                val shown = decoded.take(previewCharsLeft)
                if (shown.isEmpty()) continue
                if (entry.size > bytes.size || shown.length < decoded.length) previewTruncated = true
                previews.append("--- \"").append(quoteArchiveName(entry.name.orEmpty())).append("\" ---\n")
                previews.append(shown)
                if (!shown.endsWith("\n")) previews.append('\n')
                previewCharsLeft -= shown.length
                previewBytesLeft -= bytes.size
            }

            if (entryLimitReached) warnings += "entry scan stopped at $MAX_ARCHIVE_ENTRIES_SCANNED entries; more entries may exist"
            if (listedOmitted > 0) warnings += "$listedOmitted entries omitted from the listing (limit $MAX_ARCHIVE_ENTRIES_LISTED)"
            if (unsafePaths > 0) warnings += "$unsafePaths unsafe paths (absolute/traversal) were listed but never read"
            if (nestedArchives > 0) warnings += "$nestedArchives nested archives were not expanded"
            if (oversizedEntries > 0) warnings += "$oversizedEntries entries exceed the ${MAX_ARCHIVE_ENTRY_BYTES} byte entry limit"
            if (totalLimitExceeded) warnings += "declared uncompressed size exceeds ${MAX_ARCHIVE_UNCOMPRESSED_BYTES} bytes; the archive was not extracted"
            if (suspiciousRatios > 0) warnings += "$suspiciousRatios entries have a suspicious compression ratio and were not previewed"
            if (previewFailed > 0) warnings += "$previewFailed preview entries could not be read (encrypted or corrupt)"
            if (previewTruncated) warnings += "text previews are truncated; the full entries remain in the archive"

            val summary = buildString {
                appendLine("[Archive attachment]")
                appendLine("format: zip")
                appendLine("file_name: ${sanitizeDisplayText(fileName, 240)}")
                appendLine("file_size: ${file.length()} bytes")
                append("entries: ")
                if (entryLimitReached) {
                    append("at least $scanned (scan limit reached)")
                } else {
                    append(scanned)
                }
                appendLine()
                appendLine("uncompressed_total: ${if (entryLimitReached) "≥" else ""}$totalUncompressed bytes")
                appendLine("workspace_path: $displayPath")
                if (warnings.isNotEmpty()) {
                    warnings.forEach { appendLine("warning: $it") }
                }
                appendLine("note: Raw archive bytes and decompressed contents were NOT sent to the model. Only bounded metadata/previews are shown. Use workspace shell/file tools on the path above (for example unzip -l / unzip -p) to read or extract specific entries on demand.")
                if (listing.isNotEmpty()) {
                    appendLine("entries:")
                    append(listing)
                }
                if (previews.isNotEmpty()) {
                    appendLine("previews:")
                    append(previews)
                }
            }
            return capContent(summary, maxChars, displayPath)
        }
    }

    private fun describeGzip(
        file: File,
        fileName: String,
        displayPath: String,
        maxChars: Int,
        checkActive: () -> Unit,
    ): AttachmentPromptContent {
        val raw = runCatching { GZIPInputStream(FileInputStream(file).buffered()) }
            .getOrElse { return errorContent("[ERROR, archive ${sanitizeDisplayText(fileName, 240)} is not a readable gzip stream: ${sanitizeDisplayText(it.message ?: it.javaClass.simpleName, 160)}. Path: $displayPath]") }
        raw.use { gzip ->
            val prefix = readUpTo(gzip, MAX_SNIFF_BYTES, checkActive)
            if (prefix.isEmpty()) {
                return AttachmentPromptContent(
                    "[Archive attachment]\nformat: gzip\nfile_size: ${file.length()} bytes\nworkspace_path: $displayPath\nEmpty gzip stream.",
                    truncated = false,
                )
            }
            if (looksLikeTar(prefix)) {
                val rest = SequenceInputStream(ByteArrayInputStream(prefix), gzip)
                return describeTarStream(
                    input = rest,
                    fileName = fileName,
                    archiveSize = file.length(),
                    displayPath = displayPath,
                    format = "tar.gz",
                    maxChars = maxChars,
                    checkActive = checkActive,
                )
            }
            val extraBudget = (MAX_GZIP_TEXT_PREVIEW_BYTES - prefix.size).coerceAtLeast(0)
            val rest = if (extraBudget > 0) readUpTo(gzip, extraBudget, checkActive) else ByteArray(0)
            val bytes = prefix + rest
            if (!isProbablyText(bytes)) {
                val summary = buildString {
                    appendLine("[Archive attachment (metadata only)]")
                    appendLine("format: gzip")
                    appendLine("file_name: ${sanitizeDisplayText(fileName, 240)}")
                    appendLine("file_size: ${file.length()} bytes")
                    appendLine("workspace_path: $displayPath")
                    appendLine("note: The gzip payload is binary and was NOT sent to the model or fully decompressed. Use workspace tools (for example gzip -dc | head, or tar if it contains a tarball) on the path above if needed.")
                }
                return capContent(summary, maxChars, displayPath)
            }
            val preview = decodeTextBestEffort(bytes)
            val summary = buildString {
                appendLine("[Gzip-compressed text attachment]")
                appendLine("format: gzip")
                appendLine("file_name: ${sanitizeDisplayText(fileName, 240)}")
                appendLine("file_size: ${file.length()} bytes")
                appendLine("workspace_path: $displayPath")
                appendLine("note: Raw compressed bytes were NOT sent to the model. Only a bounded decompressed text preview is shown; use workspace tools for the full file.")
                appendLine("preview:")
                append(preview.take(MAX_ARCHIVE_PREVIEW_CHARS))
            }
            return capContent(summary, maxChars, displayPath)
        }
    }

    private fun describeTarFile(
        file: File,
        fileName: String,
        displayPath: String,
        maxChars: Int,
        checkActive: () -> Unit,
    ): AttachmentPromptContent {
        return FileInputStream(file).buffered().use { input ->
            describeTarStream(
                input = input,
                fileName = fileName,
                archiveSize = file.length(),
                displayPath = displayPath,
                format = "tar",
                maxChars = maxChars,
                checkActive = checkActive,
            )
        }
    }

    private fun describeTarStream(
        input: InputStream,
        fileName: String,
        archiveSize: Long,
        displayPath: String,
        format: String,
        maxChars: Int,
        checkActive: () -> Unit,
    ): AttachmentPromptContent {
        val listing = StringBuilder()
        val previews = StringBuilder()
        val warnings = ArrayList<String>()
        val budget = ScanBudget(MAX_TAR_SCAN_BYTES)
        var scanned = 0
        var listed = 0
        var listedOmitted = 0
        var totalUncompressed = 0L
        var unsafePaths = 0
        var nestedArchives = 0
        var previewsShown = 0
        var previewCharsLeft = MAX_ARCHIVE_PREVIEW_CHARS
        var previewBytesLeft = MAX_ARCHIVE_PREVIEW_TOTAL_BYTES
        var stoppedForScanLimit = false
        var invalid = false
        var pendingLongName: String? = null
        val block = ByteArray(512)

        while (true) {
            checkActive()
            val headerRead = readFullyUpTo(input, block, 0, block.size, budget)
            if (headerRead <= 0) break
            if (headerRead < block.size) {
                if (budget.remaining <= 0) stoppedForScanLimit = true
                else invalid = true
                break
            }
            if (block.all { it == 0.toByte() }) break
            val rawName = parseTarString(block, 0, 100)
            val prefix = parseTarString(block, 345, 155)
            val name = pendingLongName ?: if (prefix.isNotEmpty()) "$prefix/$rawName" else rawName
            pendingLongName = null
            val size = parseTarNumber(block, 124, 12)
            if (size == null || size < 0 || rawName.isBlank()) {
                invalid = true
                break
            }
            val type = (block[156].toInt() and 0xFF).toChar()
            val paddedSize = ((size + 511L) / 512L) * 512L
            if (type == 'x' || type == 'g' || type == 'L' || type == 'K') {
                if (type == 'L' && size in 1L..4096L) {
                    val data = readBytesUpTo(input, size.toInt(), budget)
                    pendingLongName = data.toString(StandardCharsets.UTF_8).trimEnd('\u0000', '\n')
                    val remaining = (paddedSize - data.size).coerceAtLeast(0L)
                    skipUpTo(input, remaining, budget)
                } else {
                    skipUpTo(input, paddedSize, budget)
                }
                if (budget.remaining <= 0) {
                    stoppedForScanLimit = true
                    break
                }
                continue
            }
            if (scanned >= MAX_TAR_ENTRIES) {
                stoppedForScanLimit = true
                break
            }
            scanned++
            val isDir = type == '5' || name.endsWith("/")
            val unsafePath = isUnsafeArchivePath(name)
            if (unsafePath) unsafePaths++
            val nested = !isDir && isNestedArchiveName(name)
            if (nested) nestedArchives++
            totalUncompressed = saturatingAdd(totalUncompressed, size)
            val entryType = classifyArchiveEntry(name, isDir)
            if (listed < MAX_ARCHIVE_ENTRIES_LISTED) {
                listed++
                val mtime = parseTarNumber(block, 136, 12)
                listing.append("- \"").append(quoteArchiveName(name)).append("\" — ").append(entryType)
                listing.append(", ").append(size).append(" bytes")
                if (mtime != null && mtime > 0L) {
                    formatTimestamp(mtime * 1000L)?.let { listing.append(", modified=").append(it) }
                }
                if (unsafePath) listing.append(" [unsafe path]")
                if (nested) listing.append(" [nested archive, not expanded]")
                listing.append('\n')
            } else {
                listedOmitted++
            }

            val wantPreview = !isDir && !unsafePath && !nested && entryType == "text" &&
                previewsShown < MAX_ARCHIVE_PREVIEW_ENTRIES && previewCharsLeft > 0 &&
                previewBytesLeft > 0 && size in 1L..(MAX_ARCHIVE_PREVIEW_BYTES_PER_ENTRY * 4L)
            if (wantPreview) {
                val readLimit = minOf(
                    size.toInt(),
                    MAX_ARCHIVE_PREVIEW_BYTES_PER_ENTRY,
                    previewBytesLeft,
                    budget.remaining.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                )
                val data = readBytesUpTo(input, readLimit, budget)
                val remaining = (paddedSize - data.size).coerceAtLeast(0L)
                skipUpTo(input, remaining, budget)
                if (data.isNotEmpty() && isProbablyText(data)) {
                    val decoded = decodeTextBestEffort(data)
                    val shown = decoded.take(previewCharsLeft)
                    if (shown.isNotEmpty()) {
                        previews.append("--- \"").append(quoteArchiveName(name)).append("\" ---\n")
                        previews.append(shown)
                        if (!shown.endsWith("\n")) previews.append('\n')
                        previewCharsLeft -= shown.length
                        previewBytesLeft -= data.size
                        previewsShown++
                    }
                }
                if (budget.remaining <= 0) {
                    stoppedForScanLimit = true
                    break
                }
            } else {
                skipUpTo(input, paddedSize, budget)
                if (budget.remaining <= 0) {
                    stoppedForScanLimit = true
                    break
                }
            }
        }

        if (invalid) warnings += "tar structure could not be fully parsed; the remaining entries were not inspected"
        if (stoppedForScanLimit) warnings += "scan stopped at the bounded limit (${MAX_TAR_SCAN_BYTES} bytes / $MAX_TAR_ENTRIES entries); remaining entries were not inspected"
        if (listedOmitted > 0) warnings += "$listedOmitted entries omitted from the listing (limit $MAX_ARCHIVE_ENTRIES_LISTED)"
        if (unsafePaths > 0) warnings += "$unsafePaths unsafe paths were listed but never read"
        if (nestedArchives > 0) warnings += "$nestedArchives nested archives were not expanded"

        val summary = buildString {
            appendLine("[Archive attachment]")
            appendLine("format: $format")
            appendLine("file_name: ${sanitizeDisplayText(fileName, 240)}")
            appendLine("file_size: $archiveSize bytes")
            append("entries: ").append(scanned)
            if (stoppedForScanLimit) append(" (scan limit reached)")
            appendLine()
            appendLine("uncompressed_total: $totalUncompressed bytes")
            appendLine("workspace_path: $displayPath")
            warnings.forEach { appendLine("warning: $it") }
            appendLine("note: Raw archive bytes and decompressed contents were NOT sent to the model. Only bounded metadata/previews are shown. Use workspace tools (for example tar -tf / tar -xOf) on the path above to inspect entries on demand.")
            if (listing.isNotEmpty()) {
                appendLine("entries:")
                append(listing)
            }
            if (previews.isNotEmpty()) {
                appendLine("previews:")
                append(previews)
            }
        }
        return capContent(summary, maxChars, displayPath)
    }

    private fun describeUnsupportedArchive(
        kind: DocumentKind,
        file: File,
        fileName: String,
        displayPath: String,
        prefix: ByteArray,
        maxChars: Int,
    ): AttachmentPromptContent {
        val expected = kind.displayName()
        val magicMatches = when (kind) {
            DocumentKind.ARCHIVE_7Z -> startsWith(prefix, 0x37, 0x7A, 0xBC, 0xAF, 0x27, 0x1C)
            DocumentKind.ARCHIVE_RAR -> startsWith(prefix, 0x52, 0x61, 0x72, 0x21, 0x1A, 0x07)
            DocumentKind.ARCHIVE_BZIP2 -> startsWith(prefix, 0x42, 0x5A, 0x68)
            DocumentKind.ARCHIVE_XZ -> startsWith(prefix, 0xFD, 0x37, 0x7A, 0x58, 0x5A, 0x00)
            DocumentKind.ARCHIVE_ZSTD -> startsWith(prefix, 0x28, 0xB5, 0x2F, 0xFD)
            DocumentKind.ARCHIVE_LZ4 -> startsWith(prefix, 0x04, 0x22, 0x4D, 0x18)
            else -> true
        }
        val summary = buildString {
            appendLine("[Archive attachment (metadata only)]")
            appendLine("format: ${kind.displayName()}")
            appendLine("file_name: ${sanitizeDisplayText(fileName, 240)}")
            appendLine("file_size: ${file.length()} bytes")
            appendLine("workspace_path: $displayPath")
            if (!magicMatches) {
                appendLine("warning: the file signature does not match the expected $expected format; the file may be corrupt, renamed, or encrypted")
            }
            appendLine("note: This archive format cannot be safely listed with the built-in ZIP reader. Raw bytes were NOT sent to the model and nothing was extracted. Use workspace shell tools on the path above if available (for example 7z l / unrar l / tar -tjf) or report the limitation.")
        }
        return capContent(summary, maxChars, displayPath)
    }

    private fun describeBinary(
        file: File,
        fileName: String,
        mime: String,
        displayPath: String,
        label: String,
        reason: String,
        maxChars: Int,
    ): AttachmentPromptContent {
        val summary = buildString {
            appendLine("[Binary attachment: $label]")
            appendLine("file_name: ${sanitizeDisplayText(fileName, 240)}")
            appendLine("mime: ${sanitizeDisplayText(mime.ifBlank { "application/octet-stream" }, 120)}")
            appendLine("file_size: ${file.length()} bytes")
            appendLine("workspace_path: $displayPath")
            appendLine("note: $reason")
        }
        return capContent(summary, maxChars, displayPath)
    }

    private fun errorContent(message: String): AttachmentPromptContent =
        AttachmentPromptContent(message, truncated = true)

    private fun validateZipContainer(
        file: File,
        maxEntryBytes: Long = MAX_ARCHIVE_ENTRY_BYTES,
        maxTotalBytes: Long = MAX_ARCHIVE_UNCOMPRESSED_BYTES,
    ): String? {
        val zip = openZipFile(file) ?: return "not a valid ZIP container"
        return zip.use { archive ->
            var count = 0
            var total = 0L
            for (entry in archive.entries().asSequence()) {
                if (++count > MAX_ARCHIVE_ENTRIES_SCANNED) {
                    return "too many entries (limit $MAX_ARCHIVE_ENTRIES_SCANNED)"
                }
                val size = entry.size
                if (size > maxEntryBytes) {
                    return "entry exceeds $maxEntryBytes bytes"
                }
                if (size > 0) total = saturatingAdd(total, size)
                if (total > maxTotalBytes) {
                    return "declared uncompressed size exceeds $maxTotalBytes bytes"
                }
            }
            null
        }
    }

    private fun openZipFile(file: File): ZipFile? {
        var utf8: ZipFile? = null
        try {
            utf8 = ZipFile(file, StandardCharsets.UTF_8)
            if (utf8.entries().asSequence().none { '\uFFFD' in it.name.orEmpty() }) return utf8
        } catch (_: Throwable) {
            utf8?.close()
            utf8 = null
        }
        val gbk = runCatching { ZipFile(file, Charset.forName("GB18030")) }.getOrNull()
        if (gbk != null) {
            val gbkClean = gbk.entries().asSequence().none { '\uFFFD' in it.name.orEmpty() }
            if (utf8 == null || gbkClean) {
                utf8?.close()
                return gbk
            }
            gbk.close()
        }
        return utf8
    }

    private fun classify(file: File, fileName: String, mime: String, prefix: ByteArray): DocumentKind {
        val declared = declaredKind(fileName, mime)
        val magic = sniffMagic(prefix)
        return when (magic) {
            MagicKind.PDF -> DocumentKind.PDF
            MagicKind.ZIP -> when (declared) {
                DocumentKind.DOCX, DocumentKind.PPTX, DocumentKind.XLSX, DocumentKind.EPUB -> declared
                else -> DocumentKind.ARCHIVE_ZIP
            }
            MagicKind.SEVEN_Z -> DocumentKind.ARCHIVE_7Z
            MagicKind.RAR -> DocumentKind.ARCHIVE_RAR
            MagicKind.GZIP -> DocumentKind.ARCHIVE_GZIP
            MagicKind.BZIP2 -> DocumentKind.ARCHIVE_BZIP2
            MagicKind.XZ -> DocumentKind.ARCHIVE_XZ
            MagicKind.ZSTD -> DocumentKind.ARCHIVE_ZSTD
            MagicKind.LZ4 -> DocumentKind.ARCHIVE_LZ4
            MagicKind.TAR -> DocumentKind.ARCHIVE_TAR
            MagicKind.NONE -> when {
                declared == DocumentKind.TEXT -> if (isProbablyText(prefix)) DocumentKind.TEXT else DocumentKind.BINARY
                declared == DocumentKind.ARCHIVE_ZIP && prefix.isEmpty() -> DocumentKind.ARCHIVE_ZIP
                declared != null -> declared
                else -> if (isProbablyText(prefix)) DocumentKind.TEXT else DocumentKind.BINARY
            }
        }
    }

    private fun declaredKind(fileName: String, mime: String): DocumentKind? {
        val lowerName = fileName.lowercase(Locale.ROOT)
        val ext = lowerName.substringAfterLast('.', "")
        val normalizedMime = mime.substringBefore(';').trim().lowercase(Locale.ROOT)
        if (normalizedMime == "application/pdf" || ext == "pdf") return DocumentKind.PDF
        if (normalizedMime == "application/vnd.openxmlformats-officedocument.wordprocessingml.document" || ext == "docx") return DocumentKind.DOCX
        if (normalizedMime == "application/vnd.openxmlformats-officedocument.presentationml.presentation" || ext == "pptx") return DocumentKind.PPTX
        if (normalizedMime == "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" || ext == "xlsx") return DocumentKind.XLSX
        if (normalizedMime == "application/epub+zip" || ext == "epub") return DocumentKind.EPUB
        if (normalizedMime in LEGACY_OFFICE_MIMES || ext in LEGACY_OFFICE_EXTENSIONS) return DocumentKind.LEGACY_OFFICE
        if (lowerName.endsWith(".tar.gz") || lowerName.endsWith(".tgz") || ext == "tgz" ||
            normalizedMime == "application/gzip" || normalizedMime == "application/x-gzip" || ext == "gz" || ext == "gzip"
        ) return DocumentKind.ARCHIVE_GZIP
        if (normalizedMime == "application/x-7z-compressed" || ext == "7z") return DocumentKind.ARCHIVE_7Z
        if (normalizedMime == "application/vnd.rar" || normalizedMime == "application/x-rar-compressed" ||
            normalizedMime == "application/x-rar" || ext == "rar"
        ) return DocumentKind.ARCHIVE_RAR
        if (lowerName.endsWith(".tar.bz2") || ext == "bz2" || ext == "bzip2" ||
            normalizedMime == "application/x-bzip2" || normalizedMime == "application/x-bzip"
        ) return DocumentKind.ARCHIVE_BZIP2
        if (lowerName.endsWith(".tar.xz") || ext == "xz" || ext == "txz" || normalizedMime == "application/x-xz") {
            return DocumentKind.ARCHIVE_XZ
        }
        if (ext == "zst" || ext == "zstd") return DocumentKind.ARCHIVE_ZSTD
        if (ext == "lz4") return DocumentKind.ARCHIVE_LZ4
        if (normalizedMime == "application/x-tar" || ext == "tar" || ext == "tbz2") return DocumentKind.ARCHIVE_TAR
        if (normalizedMime in ZIP_MIMES || ext in ZIP_EXTENSIONS) return DocumentKind.ARCHIVE_ZIP
        if (normalizedMime == "application/vnd.android.package-archive" || ext == "apk") return DocumentKind.ARCHIVE_ZIP
        if (normalizedMime == "application/x-compress" || ext in setOf("z", "cab", "arj", "lzh", "lha")) {
            return DocumentKind.ARCHIVE_OTHER
        }
        if (normalizedMime.startsWith("image/") || normalizedMime.startsWith("audio/") ||
            normalizedMime.startsWith("video/") || ext in BINARY_EXTENSIONS
        ) return DocumentKind.BINARY
        if (normalizedMime.startsWith("text/") || normalizedMime in TEXT_MIMES || ext in TEXT_EXTENSIONS) {
            return DocumentKind.TEXT
        }
        return null
    }

    private fun sniffMagic(bytes: ByteArray): MagicKind {
        if (bytes.size >= 5 && ascii(bytes, 0, 5) == "%PDF-") return MagicKind.PDF
        if (bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte() &&
            ((bytes[2] == 0x03.toByte() && bytes[3] == 0x04.toByte()) ||
                (bytes[2] == 0x05.toByte() && bytes[3] == 0x06.toByte()) ||
                (bytes[2] == 0x07.toByte() && bytes[3] == 0x08.toByte()))
        ) return MagicKind.ZIP
        if (startsWith(bytes, 0x37, 0x7A, 0xBC, 0xAF, 0x27, 0x1C)) return MagicKind.SEVEN_Z
        if (startsWith(bytes, 0x52, 0x61, 0x72, 0x21, 0x1A, 0x07)) return MagicKind.RAR
        if (startsWith(bytes, 0x1F, 0x8B)) return MagicKind.GZIP
        if (startsWith(bytes, 0x42, 0x5A, 0x68)) return MagicKind.BZIP2
        if (startsWith(bytes, 0xFD, 0x37, 0x7A, 0x58, 0x5A, 0x00)) return MagicKind.XZ
        if (startsWith(bytes, 0x28, 0xB5, 0x2F, 0xFD)) return MagicKind.ZSTD
        if (startsWith(bytes, 0x04, 0x22, 0x4D, 0x18)) return MagicKind.LZ4
        if (looksLikeTar(bytes)) return MagicKind.TAR
        return MagicKind.NONE
    }

    private fun looksLikeTar(bytes: ByteArray): Boolean {
        return bytes.size >= 262 && ascii(bytes, 257, 5) == "ustar"
    }

    private fun isSuspiciousZipEntry(size: Long, compressed: Long): Boolean {
        if (size <= 16L * 1024 * 1024) return false
        if (compressed <= 0L) return true
        return size / compressed > 200L
    }

    private fun capContent(raw: String, maxChars: Int, displayPath: String): AttachmentPromptContent {
        val marker = "\n\n[Attachment content truncated: showing ${minOf(raw.length, maxChars)} of ${raw.length} characters. " +
            "Full attachment remains at $displayPath; use workspace tools to read specific ranges on demand.]"
        return capWithMarker(raw, maxChars, marker)
    }

    private fun capWithMarker(raw: String, maxChars: Int, marker: String): AttachmentPromptContent {
        if (raw.length <= maxChars) return AttachmentPromptContent(raw, false)
        if (maxChars <= 0) return AttachmentPromptContent("", true)
        if (maxChars < 64) return AttachmentPromptContent(raw.take(maxChars), true)
        val keep = (maxChars - marker.length).coerceAtLeast(0)
        val prefix = raw.take(keep)
        val remaining = (maxChars - prefix.length).coerceAtLeast(0)
        return AttachmentPromptContent(prefix + marker.take(remaining), true)
    }

    private fun readPrefix(file: File, maxBytes: Int, checkActive: () -> Unit = {}): ByteArray {
        if (maxBytes <= 0) return ByteArray(0)
        return runCatching {
            FileInputStream(file).use { input -> readUpTo(input, maxBytes, checkActive) }
        }.getOrDefault(ByteArray(0))
    }

    private fun readUpTo(input: InputStream, maxBytes: Int, checkActive: () -> Unit): ByteArray {
        if (maxBytes <= 0) return ByteArray(0)
        val out = ByteArrayOutputStream(minOf(maxBytes, 16 * 1024))
        val buffer = ByteArray(8192)
        var remaining = maxBytes
        while (remaining > 0) {
            checkActive()
            val read = input.read(buffer, 0, minOf(buffer.size, remaining))
            if (read < 0) break
            if (read == 0) continue
            out.write(buffer, 0, read)
            remaining -= read
        }
        return out.toByteArray()
    }

    private fun readBytesUpTo(input: InputStream, maxBytes: Int, budget: ScanBudget): ByteArray {
        val limit = minOf(maxBytes.toLong(), budget.remaining).coerceAtLeast(0L).toInt()
        if (limit <= 0) return ByteArray(0)
        val out = ByteArrayOutputStream(minOf(limit, 16 * 1024))
        val buffer = ByteArray(8192)
        var remaining = limit
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size, remaining))
            if (read < 0) break
            if (read == 0) continue
            out.write(buffer, 0, read)
            remaining -= read
            budget.remaining -= read
        }
        return out.toByteArray()
    }

    private fun readFullyUpTo(
        input: InputStream,
        dest: ByteArray,
        offset: Int,
        length: Int,
        budget: ScanBudget,
    ): Int {
        var total = 0
        while (total < length && budget.remaining > 0) {
            val want = minOf(length - total, budget.remaining.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            val read = input.read(dest, offset + total, want)
            if (read < 0) break
            if (read == 0) continue
            total += read
            budget.remaining -= read
        }
        return total
    }

    private fun skipUpTo(input: InputStream, count: Long, budget: ScanBudget): Long {
        if (count <= 0L) return 0L
        var remaining = count
        var skipped = 0L
        val buffer = ByteArray(8192)
        while (remaining > 0L && budget.remaining > 0L) {
            val want = minOf(buffer.size.toLong(), remaining, budget.remaining).toInt()
            val read = input.read(buffer, 0, want)
            if (read < 0) break
            if (read == 0) continue
            remaining -= read
            skipped += read
            budget.remaining -= read
        }
        return skipped
    }

    private fun parseTarString(block: ByteArray, offset: Int, length: Int): String {
        var end = offset
        val limit = minOf(block.size, offset + length)
        while (end < limit && block[end] != 0.toByte()) end++
        return String(block, offset, end - offset, StandardCharsets.UTF_8).trim()
    }

    private fun parseTarNumber(block: ByteArray, offset: Int, length: Int): Long? {
        if (offset >= block.size) return null
        val first = block[offset].toInt() and 0xFF
        if (first and 0x80 != 0) {
            var value = 0L
            for (index in offset + 1 until minOf(block.size, offset + length)) {
                val next = (value shl 8) or (block[index].toLong() and 0xFF)
                if (next < value) return Long.MAX_VALUE
                value = next
            }
            return value
        }
        var start = offset
        val limit = minOf(block.size, offset + length)
        while (start < limit && (block[start] == 0.toByte() || block[start] == 0x20.toByte())) start++
        if (start >= limit) return 0L
        var value = 0L
        var digits = 0
        for (index in start until limit) {
            val c = block[index].toInt() and 0xFF
            if (c == 0 || c == 0x20) break
            if (c !in '0'.code..'7'.code) return null
            if (value > (Long.MAX_VALUE - (c - '0'.code)) / 8L) return Long.MAX_VALUE
            value = value * 8L + (c - '0'.code)
            digits++
        }
        return if (digits == 0) 0L else value
    }

    private fun decodeTextBestEffort(bytes: ByteArray): String {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, StandardCharsets.UTF_8)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, StandardCharsets.UTF_16LE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, StandardCharsets.UTF_16BE)
        }
        if (decodesAsUtf8(bytes)) return String(bytes, StandardCharsets.UTF_8)
        return runCatching { String(bytes, Charset.forName("GB18030")) }
            .getOrElse { String(bytes, StandardCharsets.ISO_8859_1) }
    }

    private fun decodesAsUtf8(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return true
        var end = bytes.size
        repeat(4) {
            val decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            try {
                decoder.decode(ByteBuffer.wrap(bytes, 0, end))
                return true
            } catch (_: CharacterCodingException) {
                end--
                if (end <= 0) return false
            }
        }
        return false
    }

    private fun isProbablyText(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return true
        if (startsWith(bytes, 0xEF, 0xBB, 0xBF)) {
            return isTextPayload(bytes, 3)
        }
        if (startsWith(bytes, 0xFF, 0xFE) || startsWith(bytes, 0xFE, 0xFF)) {
            val charset = if (bytes[0] == 0xFF.toByte()) Charsets.UTF_16LE else Charsets.UTF_16BE
            val decoded = runCatching {
                String(bytes, 2, bytes.size - 2, charset)
            }.getOrNull() ?: return false
            if (decoded.isEmpty()) return true
            var controls = 0
            var replacements = 0
            decoded.forEach { ch ->
                if (ch == '\uFFFD') replacements++
                if (ch.code < 0x20 && ch != '\t' && ch != '\n' && ch != '\r') controls++
            }
            if (replacements * 20 > decoded.length) return false
            return controls * 50 <= decoded.length
        }
        return isTextPayload(bytes, 0)
    }

    private fun isTextPayload(bytes: ByteArray, offset: Int): Boolean {
        if (offset >= bytes.size) return true
        var controls = 0
        for (index in offset until bytes.size) {
            val byte = bytes[index]
            if (byte == 0.toByte()) return false
            val value = byte.toInt() and 0xFF
            if (value < 0x20 && value != 0x09 && value != 0x0A && value != 0x0D) controls++
        }
        val length = bytes.size - offset
        if (controls * 50 > length) return false
        val payload = if (offset == 0) bytes else bytes.copyOfRange(offset, bytes.size)
        if (decodesAsUtf8(payload)) return true
        return isLikelyGb18030(payload)
    }

    private fun isLikelyGb18030(bytes: ByteArray): Boolean {
        var index = 0
        var bad = 0
        while (index < bytes.size) {
            val first = bytes[index].toInt() and 0xFF
            if (first < 0x80) {
                index++
                continue
            }
            if (first in 0x81..0xFE && index + 1 < bytes.size) {
                val second = bytes[index + 1].toInt() and 0xFF
                if (second in 0x40..0xFE && second != 0x7F) {
                    index += 2
                    continue
                }
            }
            if (index == bytes.size - 1) {
                index++
                continue
            }
            bad++
            index++
        }
        return bad * 25 <= bytes.size.coerceAtLeast(1)
    }

    private fun isUnsafeArchivePath(name: String): Boolean {
        if (name.isBlank() || name.indexOf('\u0000') >= 0) return true
        val normalized = name.replace('\\', '/')
        if (normalized.startsWith("/")) return true
        if (normalized.length >= 2 && normalized[0].isLetter() && normalized[1] == ':') return true
        return normalized.split('/').any { it == ".." }
    }

    private fun isNestedArchiveName(name: String): Boolean {
        val lower = name.lowercase(Locale.ROOT)
        return NESTED_ARCHIVE_SUFFIXES.any { lower.endsWith(it) }
    }

    private fun classifyArchiveEntry(name: String, isDirectory: Boolean): String {
        if (isDirectory || name.endsWith("/") || name.endsWith("\\")) return "directory"
        val lower = name.lowercase(Locale.ROOT)
        val ext = lower.substringAfterLast('.', "")
        return when {
            isNestedArchiveName(name) -> "archive"
            ext in IMAGE_EXTENSIONS -> "image"
            ext in AUDIO_EXTENSIONS -> "audio"
            ext in VIDEO_EXTENSIONS -> "video"
            ext == "pdf" -> "pdf"
            ext in setOf("docx", "pptx", "xlsx", "doc", "ppt", "xls", "epub") -> "document"
            ext in TEXT_EXTENSIONS || lower.endsWith(".md") || lower.endsWith(".txt") -> "text"
            ext in BINARY_EXTENSIONS -> "binary"
            else -> "file"
        }
    }

    private fun quoteArchiveName(name: String): String =
        sanitizeDisplayText(name, MAX_ARCHIVE_NAME_CHARS)
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")

    private fun sanitizeDisplayText(value: String, maxChars: Int): String {
        val cleaned = buildString(minOf(value.length, maxChars)) {
            for (ch in value) {
                if (ch == '\n' || ch == '\r' || ch == '\t') append(' ')
                else if (ch.isISOControl()) append(' ')
                else append(ch)
            }
        }.trim()
        return if (cleaned.length <= maxChars) cleaned else cleaned.take(maxChars - 1) + "…"
    }

    private fun formatTimestamp(epochMillis: Long): String? =
        runCatching { Instant.ofEpochMilli(epochMillis).toString() }.getOrNull()

    private fun saturatingAdd(a: Long, b: Long): Long {
        if (b <= 0L) return a
        return if (a > Long.MAX_VALUE - b) Long.MAX_VALUE else a + b
    }

    private fun startsWith(bytes: ByteArray, vararg prefix: Int): Boolean {
        if (bytes.size < prefix.size) return false
        for (index in prefix.indices) {
            if ((bytes[index].toInt() and 0xFF) != prefix[index]) return false
        }
        return true
    }

    private fun ascii(bytes: ByteArray, offset: Int, length: Int): String {
        if (offset < 0 || length <= 0 || offset + length > bytes.size) return ""
        return String(bytes, offset, length, StandardCharsets.US_ASCII)
    }

    private class ScanBudget(var remaining: Long)

    private enum class MagicKind {
        PDF, ZIP, SEVEN_Z, RAR, GZIP, BZIP2, XZ, ZSTD, LZ4, TAR, NONE
    }

    private enum class DocumentKind {
        TEXT, PDF, DOCX, PPTX, XLSX, EPUB,
        ARCHIVE_ZIP, ARCHIVE_GZIP, ARCHIVE_TAR, ARCHIVE_7Z, ARCHIVE_RAR,
        ARCHIVE_BZIP2, ARCHIVE_XZ, ARCHIVE_ZSTD, ARCHIVE_LZ4, ARCHIVE_OTHER,
        LEGACY_OFFICE, BINARY;

        fun displayName(): String = when (this) {
            TEXT -> "text"
            PDF -> "PDF"
            DOCX -> "DOCX"
            PPTX -> "PPTX"
            XLSX -> "XLSX"
            EPUB -> "EPUB"
            ARCHIVE_ZIP -> "zip"
            ARCHIVE_GZIP -> "gzip"
            ARCHIVE_TAR -> "tar"
            ARCHIVE_7Z -> "7z"
            ARCHIVE_RAR -> "rar"
            ARCHIVE_BZIP2 -> "bzip2"
            ARCHIVE_XZ -> "xz"
            ARCHIVE_ZSTD -> "zstd"
            ARCHIVE_LZ4 -> "lz4"
            ARCHIVE_OTHER -> "archive"
            LEGACY_OFFICE -> "legacy Office binary"
            BINARY -> "binary"
        }
    }

    private val LEGACY_OFFICE_MIMES = setOf(
        "application/msword",
        "application/vnd.ms-excel",
        "application/vnd.ms-powerpoint",
    )
    private val LEGACY_OFFICE_EXTENSIONS = setOf("doc", "xls", "ppt")
    private val ZIP_MIMES = setOf(
        "application/zip",
        "application/x-zip-compressed",
        "application/x-zip",
    )
    private val ZIP_EXTENSIONS = setOf(
        "zip", "jar", "war", "ear", "apk", "xpi", "ipa", "aar", "whl", "egg",
    )
    private val NESTED_ARCHIVE_SUFFIXES = listOf(
        ".zip", ".jar", ".war", ".apk", ".7z", ".rar", ".tar", ".tar.gz", ".tgz",
        ".gz", ".bz2", ".xz", ".zst", ".lz4", ".cab",
    )
    private val TEXT_MIMES = setOf(
        "application/json",
        "application/ld+json",
        "application/xml",
        "application/xhtml+xml",
        "application/javascript",
        "application/x-javascript",
        "application/yaml",
        "application/x-yaml",
        "application/toml",
        "application/x-sh",
        "application/x-shellscript",
        "application/sql",
        "application/graphql",
    )
    private val TEXT_EXTENSIONS = setOf(
        "txt", "text", "md", "markdown", "mdx", "rst", "csv", "tsv", "json", "jsonl", "ndjson",
        "xml", "html", "htm", "xhtml", "css", "scss", "sass", "less", "svg",
        "js", "jsx", "mjs", "cjs", "ts", "tsx", "vue", "svelte", "py", "rb", "php",
        "java", "kt", "kts", "scala", "groovy", "gradle", "go", "rs", "c", "h", "cc",
        "cpp", "cxx", "hpp", "hh", "hxx", "cs", "swift", "dart", "lua", "pl", "r",
        "sql", "sh", "bash", "zsh", "fish", "bat", "cmd", "ps1", "psm1", "toml",
        "ini", "cfg", "conf", "properties", "env", "log", "diff", "patch", "yaml",
        "yml", "graphql", "gql", "proto", "tex", "bib", "srt", "vtt", "ass", "asc",
    )
    private val BINARY_EXTENSIONS = setOf(
        "exe", "dll", "so", "dylib", "bin", "dat", "class", "o", "a", "lib", "obj",
        "pyc", "pyo", "wasm", "deb", "rpm", "msi", "dmg", "iso", "img", "raw",
        "db", "sqlite", "sqlite3", "realm", "keystore", "jks", "p12", "pfx", "der",
        "mp3", "mp4", "m4a", "m4v", "mov", "avi", "mkv", "webm", "wav", "flac",
        "ogg", "opus", "aac", "amr", "3gp", "png", "jpg", "jpeg", "gif", "webp",
        "bmp", "tif", "tiff", "ico", "icns", "psd", "raw", "cr2", "nef", "heic",
        "heif", "avif", "woff", "woff2", "ttf", "otf", "eot", "swf", "flv", "wmv",
        "mts", "m2ts", "au", "mid", "midi",
    )
    private val IMAGE_EXTENSIONS = setOf(
        "png", "jpg", "jpeg", "gif", "webp", "bmp", "tif", "tiff", "ico", "heic",
        "heif", "avif", "svg", "psd",
    )
    private val AUDIO_EXTENSIONS = setOf(
        "mp3", "wav", "flac", "ogg", "opus", "aac", "m4a", "amr", "au", "mid", "midi",
    )
    private val VIDEO_EXTENSIONS = setOf(
        "mp4", "m4v", "mov", "avi", "mkv", "webm", "3gp", "flv", "wmv", "mts", "m2ts",
    )
}

internal fun buildUploadFilePrompt(
    fileName: String,
    workspacePath: String?,
    content: AttachmentPromptContent,
): String {
    val attrs = buildString {
        append(" name=\"").append(escapeXmlAttribute(fileName, 240)).append('"')
        if (workspacePath != null) {
            append(" path=\"").append(escapeXmlAttribute(workspacePath, 240)).append('"')
        }
        if (content.truncated) append(" truncated=\"true\"")
    }
    val body = content.text
    val fence = chooseFence(body)
    return if (fence != null) {
        "<UploadFile$attrs>\n$fence\n$body\n$fence\n</UploadFile>"
    } else {
        "<UploadFile$attrs>\n<content>\n$body\n</content>\n</UploadFile>"
    }
}

private fun chooseFence(content: String): String? {
    val backticks = longestRun(content, '`')
    val tildes = longestRun(content, '~')
    val char = if (backticks <= tildes) '`' else '~'
    val count = minOf(backticks, tildes)
    if (count >= 16) return null
    return char.toString().repeat(maxOf(3, count + 1))
}

private fun longestRun(content: String, target: Char): Int {
    var best = 0
    var current = 0
    for (ch in content) {
        if (ch == target) {
            current++
            if (current > best) best = current
        } else {
            current = 0
        }
    }
    return best
}

private fun escapeXmlAttribute(value: String, maxChars: Int): String {
    val cleaned = buildString(minOf(value.length, maxChars)) {
        for (ch in value) {
            when {
                ch == '&' -> append("&amp;")
                ch == '<' -> append("&lt;")
                ch == '>' -> append("&gt;")
                ch == '"' -> append("&quot;")
                ch == '\'' -> append("&apos;")
                ch.isISOControl() -> append(' ')
                else -> append(ch)
            }
        }
    }.trim()
    return if (cleaned.length <= maxChars) cleaned else cleaned.take(maxChars - 1) + "…"
}
