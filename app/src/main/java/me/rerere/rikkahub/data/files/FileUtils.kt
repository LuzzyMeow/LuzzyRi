package me.rerere.rikkahub.data.files

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import android.webkit.MimeTypeMap
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.util.Locale
import kotlin.uuid.Uuid

object FileUtils {
    private const val TAG = "FileUtils"
    internal const val MAX_UPLOAD_FILE_NAME_CHARS = 80
    private const val MAX_UPLOAD_FILE_NAME_BYTES = 220

    private val MIME_BY_EXTENSION = mapOf(
        // Images
        "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png",
        "gif" to "image/gif", "webp" to "image/webp", "bmp" to "image/bmp",
        "svg" to "image/svg+xml", "heic" to "image/heic", "heif" to "image/heif",
        "avif" to "image/avif", "ico" to "image/x-icon", "tif" to "image/tiff",
        "tiff" to "image/tiff",
        // Audio
        "mp3" to "audio/mpeg", "wav" to "audio/wav", "flac" to "audio/flac",
        "aac" to "audio/aac", "m4a" to "audio/mp4", "ogg" to "audio/ogg",
        "opus" to "audio/ogg", "aiff" to "audio/aiff", "aif" to "audio/aiff",
        "wma" to "audio/x-ms-wma", "amr" to "audio/amr", "mid" to "audio/midi",
        "midi" to "audio/midi",
        // Video
        "mp4" to "video/mp4", "m4v" to "video/x-m4v", "mkv" to "video/x-matroska",
        "mov" to "video/quicktime", "webm" to "video/webm", "avi" to "video/x-msvideo",
        "3gp" to "video/3gpp", "ts" to "video/mp2t", "flv" to "video/x-flv",
        "wmv" to "video/x-ms-wmv", "mts" to "video/mp2t", "m2ts" to "video/mp2t",
        // Documents
        "pdf" to "application/pdf", "epub" to "application/epub+zip",
        "doc" to "application/msword", "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "odt" to "application/vnd.oasis.opendocument.text", "rtf" to "application/rtf",
        "xls" to "application/vnd.ms-excel", "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "ods" to "application/vnd.oasis.opendocument.spreadsheet",
        "ppt" to "application/vnd.ms-powerpoint", "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "odp" to "application/vnd.oasis.opendocument.presentation",
        "csv" to "text/csv", "tsv" to "text/tab-separated-values",
        "txt" to "text/plain", "text" to "text/plain", "md" to "text/markdown",
        "markdown" to "text/markdown", "json" to "application/json", "jsonl" to "application/x-ndjson",
        "xml" to "application/xml", "yaml" to "application/yaml", "yml" to "application/yaml",
        "toml" to "application/toml", "html" to "text/html", "htm" to "text/html",
        "css" to "text/css", "js" to "application/javascript", "mjs" to "application/javascript",
        "ts" to "application/typescript", "tsx" to "application/typescript",
        "py" to "text/x-python", "kt" to "text/x-kotlin", "java" to "text/x-java",
        "sh" to "application/x-sh", "sql" to "application/sql", "srt" to "application/x-subrip",
        "vtt" to "text/vtt", "log" to "text/plain", "ini" to "text/plain",
        "cfg" to "text/plain", "conf" to "text/plain", "properties" to "text/plain",
        "env" to "text/plain", "gradle" to "text/plain", "kts" to "text/plain",
        // Archives
        "zip" to "application/zip", "jar" to "application/java-archive",
        "war" to "application/java-archive", "ear" to "application/java-archive",
        "apk" to "application/vnd.android.package-archive",
        "xpi" to "application/x-xpinstall", "ipa" to "application/octet-stream",
        "aar" to "application/zip", "whl" to "application/zip", "egg" to "application/zip",
        "tar" to "application/x-tar", "gz" to "application/gzip", "tgz" to "application/gzip",
        "bz2" to "application/x-bzip2", "tbz2" to "application/x-bzip2",
        "xz" to "application/x-xz", "txz" to "application/x-xz",
        "7z" to "application/x-7z-compressed",
        "rar" to "application/vnd.rar",
        "zst" to "application/zstd", "lz4" to "application/x-lz4",
        "cab" to "application/vnd.ms-cab-compressed",
    )

    private val EXTENSION_BY_MIME = mapOf(
        "image/jpeg" to "jpg", "image/png" to "png", "image/gif" to "gif",
        "image/webp" to "webp", "image/bmp" to "bmp", "image/svg+xml" to "svg",
        "image/heic" to "heic", "image/heif" to "heif", "image/avif" to "avif",
        "audio/mpeg" to "mp3", "audio/wav" to "wav", "audio/x-wav" to "wav",
        "audio/flac" to "flac", "audio/mp4" to "m4a", "audio/ogg" to "ogg",
        "audio/aac" to "aac",
        "video/mp4" to "mp4", "video/webm" to "webm", "video/quicktime" to "mov",
        "video/x-matroska" to "mkv", "video/x-msvideo" to "avi",
        "application/pdf" to "pdf",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" to "docx",
        "application/msword" to "doc",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" to "xlsx",
        "application/vnd.ms-excel" to "xls",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation" to "pptx",
        "application/vnd.ms-powerpoint" to "ppt",
        "application/epub+zip" to "epub",
        "application/zip" to "zip", "application/x-zip-compressed" to "zip",
        "application/java-archive" to "jar",
        "application/vnd.android.package-archive" to "apk",
        "application/x-tar" to "tar", "application/gzip" to "gz",
        "application/x-gzip" to "gz", "application/x-bzip2" to "bz2",
        "application/x-xz" to "xz", "application/x-7z-compressed" to "7z",
        "application/vnd.rar" to "rar", "application/x-rar-compressed" to "rar",
        "text/plain" to "txt", "text/markdown" to "md", "text/csv" to "csv",
        "text/html" to "html", "application/json" to "json",
    )

    private val ARCHIVE_EXTENSIONS = setOf(
        "zip", "jar", "war", "ear", "apk", "xpi", "ipa", "aar", "whl", "egg",
        "tar", "gz", "tgz", "bz2", "tbz2", "xz", "txz", "7z", "rar", "zst", "lz4", "cab",
    )

    private val UNSAFE_FILE_NAME_CHARS = setOf('<', '>', ':', '"', '|', '?', '*')
    private val COMPOUND_ARCHIVE_SUFFIXES = listOf(".tar.gz", ".tar.bz2", ".tar.xz")

    private fun normalizeMime(mime: String?): String? = mime
        ?.substringBefore(';')
        ?.trim()
        ?.lowercase(Locale.ROOT)
        ?.takeIf { it.isNotEmpty() && it != "*/*" }

    private fun fileNameForMatching(fileName: String): String =
        fileName.replace('\\', '/').substringAfterLast('/').trim()

    /**
     * Infer MIME type purely from the file name so callers do not lose image/audio/archive kinds
     * when content providers report null, application/octet-stream or a bogus default text/plain.
     */
    fun inferMimeTypeFromFileName(fileName: String): String? {
        val cleaned = fileNameForMatching(fileName).lowercase(Locale.ROOT)
        if (cleaned.isEmpty()) return null
        if (COMPOUND_ARCHIVE_SUFFIXES.any { cleaned.endsWith(it) }) {
            return when {
                cleaned.endsWith(".tar.gz") -> "application/gzip"
                cleaned.endsWith(".tar.bz2") -> "application/x-bzip2"
                else -> "application/x-xz"
            }
        }
        val ext = cleaned.substringAfterLast('.', "")
        if (ext.isEmpty() || ext == cleaned) return null
        return MIME_BY_EXTENSION[ext]
    }

    fun isArchiveFileName(fileName: String): Boolean {
        val cleaned = fileNameForMatching(fileName).lowercase(Locale.ROOT)
        val ext = cleaned.substringAfterLast('.', "")
        return ext in ARCHIVE_EXTENSIONS
    }

    fun preferredExtensionForMime(mimeType: String?): String? =
        normalizeMime(mimeType)?.let { EXTENSION_BY_MIME[it] }

    /**
     * Resolve the effective MIME for an uploaded file. A concrete content-provider type wins;
     * generic/missing types are replaced with the name-based (or sniffed) type.
     */
    fun resolveUploadMimeType(
        fileName: String,
        contentMime: String?,
        sniffedMime: String? = null,
    ): String {
        val content = normalizeMime(contentMime)
        val sniffed = normalizeMime(sniffedMime)
        val contentIsGeneric = content == null || content == "application/octet-stream" || content == "text/plain"
        if (!contentIsGeneric && content != null) return content

        val inferred = inferMimeTypeFromFileName(fileName)
        if (inferred != null) return inferred

        if (content == "text/plain") {
            if (sniffed != null && !sniffed.startsWith("text/") && sniffed != "application/octet-stream") {
                return sniffed
            }
            return "text/plain"
        }
        if (sniffed != null && sniffed != "application/octet-stream") return sniffed
        return content ?: "application/octet-stream"
    }

    private fun splitNameExtension(name: String): Pair<String, String> {
        val lower = name.lowercase(Locale.ROOT)
        val compound = COMPOUND_ARCHIVE_SUFFIXES.firstOrNull { lower.endsWith(it) && name.length > it.length }
        if (compound != null) {
            val baseEnd = name.length - compound.length
            return name.substring(0, baseEnd) to name.substring(baseEnd)
        }
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot == name.lastIndex) return name to ""
        return name.substring(0, dot) to name.substring(dot)
    }

    /**
     * Build a readable, filesystem-safe upload name from the original display name.
     * Path separators, control characters and reserved characters are removed/replaced,
     * overlong names are shortened while preserving the extension, and [conflictIndex] > 0
     * appends `-N` before the extension.
     */
    fun sanitizeUploadFileName(
        rawName: String?,
        mimeType: String? = null,
        conflictIndex: Int = 0,
    ): String {
        val baseName = fileNameForMatching(rawName.orEmpty())
        val cleaned = buildString {
            baseName.forEach { ch ->
                when {
                    ch == '\u0000' || ch.isISOControl() -> Unit
                    ch in UNSAFE_FILE_NAME_CHARS -> append('_')
                    else -> append(ch)
                }
            }
        }
            .trim()
            .trimStart('.')
            .trimEnd('.', ' ')
            .replace(Regex("\\s+"), " ")
        var name = cleaned.ifBlank { "file" }
        if (name == "." || name == "..") name = "file"

        if (!name.contains('.')) {
            preferredExtensionForMime(mimeType)?.let { name = "$name.$it" }
        }

        val (base, extension) = splitNameExtension(name)
        val suffix = if (conflictIndex > 0) "-$conflictIndex" else ""
        val extensionPart = extension.take(16)
        val maxBase = (MAX_UPLOAD_FILE_NAME_CHARS - extensionPart.length - suffix.length).coerceAtLeast(1)
        var safeBase = base.ifBlank { "file" }.take(maxBase)
        val maxBaseBytes = (MAX_UPLOAD_FILE_NAME_BYTES - suffix.toByteArray(Charsets.UTF_8).size -
            extensionPart.toByteArray(Charsets.UTF_8).size).coerceAtLeast(1)
        while (safeBase.length > 1 && safeBase.toByteArray(Charsets.UTF_8).size > maxBaseBytes) {
            safeBase = safeBase.dropLast(1)
        }
        return "$safeBase$suffix$extensionPart"
    }

    /**
     * Reserve a unique readable file inside [dir] using atomic createNewFile so concurrent
     * uploads cannot overwrite each other. The caller writes content into the returned file.
     */
    fun allocateSafeUploadFile(
        dir: File,
        displayName: String?,
        mimeType: String?,
    ): File {
        if (!dir.exists()) dir.mkdirs()
        var index = 0
        while (index < 10_000) {
            val candidate = File(dir, sanitizeUploadFileName(displayName, mimeType, index))
            if (runCatching { candidate.createNewFile() }.getOrDefault(false)) return candidate
            index++
        }
        val fallback = File(dir, buildUuidFileName(displayName, mimeType))
        fallback.createNewFile()
        return fallback
    }

    fun buildUuidFileName(displayName: String?, mimeType: String?): String {
        val extFromName = displayName
            ?.substringAfterLast('.', "")
            ?.takeIf { it.isNotBlank() && it != displayName }
            ?.lowercase()
        val extFromMime = mimeType
            ?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it.lowercase()) }
            ?.takeIf { it.isNotBlank() }
            ?.lowercase()
        val ext = extFromName ?: extFromMime ?: "bin"
        return "${Uuid.random()}.$ext"
    }

    fun buildRelativePath(folder: String, file: File): String =
        "$folder/${file.name}"

    fun getRelativePathInFilesDir(filesDir: File, file: File): String? {
        val canonicalFile = runCatching { file.canonicalFile }.getOrNull() ?: return null
        val canonicalFilesDir = runCatching { filesDir.canonicalFile }.getOrNull() ?: return null
        val basePath = canonicalFilesDir.path
        val filePath = canonicalFile.path
        if (!filePath.startsWith("$basePath${File.separator}")) {
            return null
        }
        return canonicalFile.relativeTo(canonicalFilesDir).path.replace(File.separatorChar, '/')
    }

    fun getFileNameFromUri(context: Context, uri: Uri): String? {
        return runCatching {
            var fileName: String? = null
            val projection = arrayOf(
                OpenableColumns.DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME
            )
            context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val documentDisplayNameIndex =
                        cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    if (documentDisplayNameIndex != -1) {
                        fileName = cursor.getString(documentDisplayNameIndex)
                    } else {
                        val openableDisplayNameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (openableDisplayNameIndex != -1) {
                            fileName = cursor.getString(openableDisplayNameIndex)
                        }
                    }
                }
            }
            fileName
        }.onFailure {
            Log.w(TAG, "getFileNameFromUri: Failed to query display name for $uri", it)
        }.getOrNull()
    }

    fun getFileMimeType(context: Context, uri: Uri): String? {
        return when (uri.scheme) {
            "content" -> runCatching {
                context.contentResolver.getType(uri)
            }.onFailure {
                Log.w(TAG, "getFileMimeType: Failed to resolve MIME for $uri", it)
            }.getOrNull()
            else -> null
        }
    }

    fun guessMimeType(file: File, fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext.isNotEmpty()) {
            val mapped = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            if (!mapped.isNullOrBlank()) return mapped
        }
        return sniffMimeType(file)
    }

    fun compressBitmapToPng(bitmap: Bitmap): ByteArray = ByteArrayOutputStream().use {
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        it.toByteArray()
    }

    private fun sniffMimeType(file: File): String {
        val header = ByteArray(16)
        val read = runCatching {
            FileInputStream(file).use { input ->
                input.read(header)
            }
        }.getOrDefault(-1)

        if (read <= 0) return "application/octet-stream"

        if (header.startsWithBytes(0x89, 0x50, 0x4E, 0x47)) return "image/png"
        if (header.startsWithBytes(0xFF, 0xD8, 0xFF)) return "image/jpeg"
        if (header.startsWithBytes(0x47, 0x49, 0x46, 0x38)) return "image/gif"
        if (header.startsWithBytes(0x25, 0x50, 0x44, 0x46)) return "application/pdf"
        if (header.startsWithBytes(0x50, 0x4B, 0x03, 0x04)) return "application/zip"
        if (header.startsWithBytes(0x50, 0x4B, 0x05, 0x06)) return "application/zip"
        if (header.startsWithBytes(0x50, 0x4B, 0x07, 0x08)) return "application/zip"
        if (header.startsWithBytes(0x1F, 0x8B)) return "application/gzip"
        if (header.startsWithBytes(0x37, 0x7A, 0xBC, 0xAF, 0x27, 0x1C)) return "application/x-7z-compressed"
        if (header.startsWithBytes(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07)) return "application/vnd.rar"
        if (header.startsWithBytes(0x42, 0x5A, 0x68)) return "application/x-bzip2"
        if (header.startsWithBytes(0xFD, 0x37, 0x7A, 0x58, 0x5A, 0x00)) return "application/x-xz"
        if (header.startsWithBytes(0x49, 0x44, 0x33)) return "audio/mpeg"
        if (header.startsWithBytes(0xFF, 0xFB) || header.startsWithBytes(0xFF, 0xF3) || header.startsWithBytes(0xFF, 0xF2)) {
            return "audio/mpeg"
        }
        if (header.startsWithBytes(0x66, 0x4C, 0x61, 0x43)) return "audio/flac"
        if (header.startsWithBytes(0x4F, 0x67, 0x67, 0x53)) return "audio/ogg"
        if (header.startsWithBytes(0x52, 0x49, 0x46, 0x46) && read >= 12 &&
            header.sliceArray(8..11).contentEquals(byteArrayOf(0x57, 0x41, 0x56, 0x45))
        ) {
            return "audio/wav"
        }
        if (header.startsWithBytes(0x1A, 0x45, 0xDF, 0xA3)) return "video/x-matroska"
        if (header.startsWithBytes(0x52, 0x49, 0x46, 0x46) && header.sliceArray(8..11)
                .contentEquals(byteArrayOf(0x57, 0x45, 0x42, 0x50))
        ) {
            return "image/webp"
        }
        // HEIF/HEIC/AVIF: ISO-BMFF 容器，"ftyp" box 位于字节 4..8，主品牌码位于 8..12
        if (read >= 12 && header.sliceArray(4..7).toString(Charsets.US_ASCII) == "ftyp") {
            when (header.sliceArray(8..11).toString(Charsets.US_ASCII)) {
                "heic", "heix", "heim", "heis",
                "hevc", "hevx", "hevm", "hevs",
                "mif1", "msf1", "heif",
                    -> return "image/heic"

                "avif", "avis" -> return "image/avif"
                "qt  " -> return "video/quicktime"
                "M4A " -> return "audio/mp4"
                else -> return "video/mp4"
            }
        }

        val textSample = runCatching {
            val sample = ByteArray(512)
            FileInputStream(file).use { input ->
                val len = input.read(sample)
                if (len <= 0) return@runCatching null
                sample.copyOf(len)
            }
        }.getOrNull()
        if (textSample != null && isLikelyText(textSample)) {
            return "text/plain"
        }

        return "application/octet-stream"
    }

    private fun isLikelyText(bytes: ByteArray): Boolean {
        var printable = 0
        var total = 0
        bytes.forEach { b ->
            val c = b.toInt() and 0xFF
            total += 1
            if (c == 0x09 || c == 0x0A || c == 0x0D) {
                printable += 1
            } else if (c in 0x20..0x7E) {
                printable += 1
            }
        }
        return total > 0 && printable.toDouble() / total >= 0.8
    }

    private fun ByteArray.startsWithBytes(vararg values: Int): Boolean {
        if (this.size < values.size) return false
        for (i in values.indices) {
            if ((this[i].toInt() and 0xFF) != values[i]) return false
        }
        return true
    }
}
