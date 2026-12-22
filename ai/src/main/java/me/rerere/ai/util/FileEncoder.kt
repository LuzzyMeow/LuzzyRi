package me.rerere.ai.util

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import androidx.core.net.toUri
import me.rerere.ai.ui.UIMessagePart
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import java.util.Base64
import kotlin.math.max
import kotlin.math.sqrt

private val supportedTypes = setOf(
    "image/jpeg",
    "image/png",
    "image/gif",
    "image/webp",
)

data class EncodedImage(
    val base64: String,
    val mimeType: String
)

data class EncodedAudio(
    val base64: String,
    val mimeType: String,
    val format: String,
)

private const val MAX_AUDIO_FILE_BYTES = 32L * 1024 * 1024
private const val MAX_AUDIO_DURATION_MILLIS = 20L * 60 * 1000

internal enum class ExifTransformType {
    NONE,
    FLIP_HORIZONTAL,
    ROTATE_180,
    FLIP_VERTICAL,
    TRANSPOSE,
    ROTATE_90,
    TRANSVERSE,
    ROTATE_270,
}

internal fun mapExifOrientationToTransform(orientation: Int): ExifTransformType = when (orientation) {
    ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> ExifTransformType.FLIP_HORIZONTAL
    ExifInterface.ORIENTATION_ROTATE_180 -> ExifTransformType.ROTATE_180
    ExifInterface.ORIENTATION_FLIP_VERTICAL -> ExifTransformType.FLIP_VERTICAL
    ExifInterface.ORIENTATION_TRANSPOSE -> ExifTransformType.TRANSPOSE
    ExifInterface.ORIENTATION_ROTATE_90 -> ExifTransformType.ROTATE_90
    ExifInterface.ORIENTATION_TRANSVERSE -> ExifTransformType.TRANSVERSE
    ExifInterface.ORIENTATION_ROTATE_270 -> ExifTransformType.ROTATE_270
    ExifInterface.ORIENTATION_NORMAL,
    ExifInterface.ORIENTATION_UNDEFINED
    -> ExifTransformType.NONE

    else -> ExifTransformType.NONE
}

fun UIMessagePart.Image.encodeBase64(withPrefix: Boolean = true): Result<EncodedImage> = runCatching {
    when {
        this.url.startsWith("file://") -> {
            val filePath =
                this.url.toUri().path ?: throw IllegalArgumentException("Invalid file URI: ${this.url}")
            val file = File(filePath)
            if (!file.exists()) {
                throw IllegalArgumentException("File does not exist: ${this.url}")
            }
            val mimeType = file.guessMimeType().getOrThrow()
            // 统一进行压缩处理
            val (encoded, outputMimeType) = file.compressAndEncode(mimeType)
            EncodedImage(
                base64 = if (withPrefix) "data:$outputMimeType;base64,$encoded" else encoded,
                mimeType = outputMimeType
            )
        }

        this.url.startsWith("data:") -> {
            // 从 data URL 提取 mime type
            val mimeType = url.substringAfter("data:").substringBefore(";")
            EncodedImage(base64 = url, mimeType = mimeType)
        }
        this.url.startsWith("http") -> {
            // HTTP URL 无法确定 mime type，默认使用 image/png
            EncodedImage(base64 = url, mimeType = "image/png")
        }
        else -> throw IllegalArgumentException("Unsupported URL format: $url")
    }
}

fun UIMessagePart.Video.encodeBase64(withPrefix: Boolean = true): Result<String> = runCatching {
    when {
        this.url.startsWith("file://") -> {
            val filePath =
                this.url.toUri().path ?: throw IllegalArgumentException("Invalid file URI: ${this.url}")
            val file = File(filePath)
            if (!file.exists()) {
                throw IllegalArgumentException("File does not exist: ${this.url}")
            }
            if (file.looksLikeArchiveContainer()) {
                throw IllegalArgumentException("Archive or binary content cannot be sent as video: ${file.name}")
            }
            val encoded = file.encodeToBase64Streaming()
            if (withPrefix) "data:video/mp4;base64,$encoded" else encoded
        }

        else -> throw IllegalArgumentException("Unsupported URL format: $url")
    }
}

fun UIMessagePart.Audio.encodeBase64(withPrefix: Boolean = true): Result<EncodedAudio> = runCatching {
    require(url.startsWith("file://")) { "Only local file audio is supported; content:// audio must be copied first" }
    val filePath = URI(url).path ?: throw IllegalArgumentException("Invalid file URI: $url")
    val localPath = if (Regex("^/[A-Za-z]:/").containsMatchIn(filePath)) filePath.drop(1) else filePath
    val file = File(localPath)
    require(file.isFile && file.canRead()) { "Audio file is missing or unreadable: ${file.name}" }
    require(file.length() in 1..MAX_AUDIO_FILE_BYTES) {
        "Audio file must be between 1 byte and ${MAX_AUDIO_FILE_BYTES / (1024 * 1024)} MiB"
    }
    require(!file.looksLikeArchiveContainer()) { "Archive or binary content cannot be sent as audio: ${file.name}" }
    val (mimeType, format) = audioMimeAndFormat(file.extension)
    file.requireWithinAudioDuration()
    val encoded = file.encodeToBase64Streaming(maxBytes = MAX_AUDIO_FILE_BYTES)
    EncodedAudio(
        base64 = if (withPrefix) "data:$mimeType;base64,$encoded" else encoded,
        mimeType = mimeType,
        format = format,
    )
}

internal fun audioMimeAndFormat(extension: String): Pair<String, String> = when (extension.lowercase()) {
    "wav", "wave" -> "audio/wav" to "wav"
    "mp3", "mpga" -> "audio/mpeg" to "mp3"
    "m4a", "mp4" -> "audio/mp4" to "mp4"
    "ogg", "oga", "opus" -> "audio/ogg" to "ogg"
    "webm" -> "audio/webm" to "webm"
    "aac" -> "audio/aac" to "aac"
    "flac" -> "audio/flac" to "flac"
    "3gp" -> "audio/3gpp" to "3gp"
    "amr" -> "audio/amr" to "amr"
    "caf" -> "audio/x-caf" to "caf"
    "pcm" -> throw IllegalArgumentException("Raw PCM audio requires a sample rate that is not available")
    else -> throw IllegalArgumentException("Unsupported audio file extension: .$extension")
}

private fun File.requireWithinAudioDuration() {
    val durationMillis = runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        } finally {
            runCatching { retriever.release() }
        }
    }.getOrNull()
    require(durationMillis == null || durationMillis <= MAX_AUDIO_DURATION_MILLIS) {
        "Audio duration exceeds 20 minutes"
    }
}

private fun File.looksLikeArchiveContainer(): Boolean {
    val prefix = ByteArray(512)
    val read = runCatching { inputStream().use { it.read(prefix) } }.getOrDefault(0)
    if (read >= 4) {
        val a = prefix[0].toInt() and 0xFF
        val b = prefix[1].toInt() and 0xFF
        val c = prefix[2].toInt() and 0xFF
        val d = prefix[3].toInt() and 0xFF
        if (a == 0x50 && b == 0x4B && (c == 0x03 || c == 0x05 || c == 0x07)) return true
        if (a == 0x1F && b == 0x8B) return true
        if (a == 0x42 && b == 0x5A && c == 0x68) return true
        if (a == 0xFD && b == 0x37 && c == 0x7A && d == 0x58) return true
        if (a == 0x28 && b == 0xB5 && c == 0x2F && d == 0xFD) return true
        if (a == 0x04 && b == 0x22 && c == 0x4D && d == 0x18) return true
    }
    if (read >= 6) {
        val sevenZip = byteArrayOf(0x37, 0x7A, 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C)
        if (sevenZip.indices.all { prefix[it] == sevenZip[it] }) return true
        val rar = byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07)
        if (rar.indices.all { prefix[it] == rar[it] }) return true
    }
    if (read >= 262) {
        val ustar = String(prefix, 257, 5, Charsets.US_ASCII)
        if (ustar == "ustar") return true
    }
    return false
}

// 主流提供商收到图片后也会缩到 1~2K，再大只会放大请求体：多张原图一起发时 JSON 可达上百 MB 而 OOM (#2365)。
// 只按总像素限制而不限长边，长截图保持原宽度，文字仍然清晰
private const val MAX_IMAGE_PIXELS = 4_000_000L
private const val MAX_IMAGE_DIMENSION = 8_000
private const val MAX_UNCOMPRESSED_IMAGE_BYTES = 20L * 1024 * 1024

private fun File.compressAndEncode(
    mimeType: String,
    maxDimension: Int = MAX_IMAGE_DIMENSION,
    maxPixels: Long = MAX_IMAGE_PIXELS,
    quality: Int = 85
): Pair<String, String> {
    val traceEnabled = ProviderPerfTrace.isEnabled
    val traceStartedAt = if (traceEnabled) ProviderPerfTrace.nowNanos() else 0L
    var cacheHit = 0L
    var cacheMiss = 0L
    var encodedBytes = 0L
    var compressionNanos = 0L
    var outcome = "success"
    try {
        // GIF 保持原样（可能是动图）
        if (mimeType == "image/gif") {
            require(length() <= MAX_UNCOMPRESSED_IMAGE_BYTES) {
                "GIF is too large to send without re-encoding: ${length()} bytes (limit $MAX_UNCOMPRESSED_IMAGE_BYTES)"
            }
            val base64 = encodeToBase64Streaming()
            encodedBytes = length()
            return Pair(base64, mimeType)
        }

        // 历史图片每轮请求都会重新编码，命中缓存时跳过解码和 JPEG 重编码
        val cacheKey = "$absolutePath|${lastModified()}|${length()}|$maxDimension|$maxPixels|$quality"
        // 缓存文件可能在命中后、读取前被系统清理，读取失败按未命中处理，继续从原图编码
        val cachedFile = ImageEncodeCache.get(cacheKey)
        val cachedEncoding = cachedFile?.let { cached ->
            runCatching { cached.encodeToBase64Streaming() }.getOrNull()?.let { base64 ->
                cacheHit = 1L
                encodedBytes = cached.length()
                base64
            }
        }
        if (cachedEncoding != null) return Pair(cachedEncoding, "image/jpeg")
        cacheMiss = 1L

        val compressionStartedAt = if (traceEnabled) ProviderPerfTrace.nowNanos() else 0L
        val jpegBytes = compressToJpeg(maxDimension = maxDimension, maxPixels = maxPixels, quality = quality)
        if (traceEnabled) compressionNanos = (ProviderPerfTrace.nowNanos() - compressionStartedAt).coerceAtLeast(0L)
        encodedBytes = jpegBytes.size.toLong()
        ImageEncodeCache.put(cacheKey, jpegBytes)
        return Pair(Base64.getEncoder().encodeToString(jpegBytes), "image/jpeg")
    } catch (error: Throwable) {
        outcome = "failed"
        throw error
    } finally {
        if (traceEnabled) {
            ProviderPerfTrace.record(
                name = "image.encode",
                startedAtNanos = traceStartedAt,
                counters = mapOf(
                    "cache_hit" to cacheHit,
                    "cache_miss" to cacheMiss,
                    "raw_bytes" to runCatching { length() }.getOrDefault(0L),
                    "compressed_bytes" to encodedBytes,
                    "compression_nanos" to compressionNanos,
                ),
                labels = mapOf("image_type" to if (mimeType == "image/gif") "gif" else "raster"),
                outcome = outcome,
            )
        }
    }
}

private fun File.compressToJpeg(maxDimension: Int, maxPixels: Long, quality: Int): ByteArray {
    // 读取图片尺寸
    val options = BitmapFactory.Options().apply {
        inJustDecodeBounds = true
    }
    BitmapFactory.decodeFile(absolutePath, options)

    val target = calculateImageTargetSize(
        width = options.outWidth,
        height = options.outHeight,
        maxDimension = maxDimension,
        maxPixels = maxPixels
    )
    // 先用 2 的幂次采样省解码内存，但不采到目标以下，剩下的缩放交给 createScaledBitmap
    options.inSampleSize = calculateImageInSampleSize(
        width = options.outWidth,
        height = options.outHeight,
        targetWidth = target.width,
        targetHeight = target.height
    )
    options.inJustDecodeBounds = false

    val decoded = BitmapFactory.decodeFile(absolutePath, options)
        ?: throw IllegalArgumentException("Failed to decode image: $absolutePath")
    // 采样后尺寸可能和 outWidth/outHeight 的整除结果差一两像素，以实际解码结果为准
    val bitmap = if (decoded.width > target.width || decoded.height > target.height) {
        Bitmap.createScaledBitmap(decoded, target.width, target.height, true).also {
            if (it !== decoded) decoded.recycle()
        }
    } else {
        decoded
    }
    val normalizedBitmap = normalizeByExif(bitmap)

    return try {
        val outputStream = ByteArrayOutputStream()
        // 强制使用 JPEG 格式，因为很多提供商不支持 webp
        check(normalizedBitmap.compress(Bitmap.CompressFormat.JPEG, quality, outputStream)) {
            "Failed to compress image: $absolutePath"
        }
        outputStream.toByteArray()
    } finally {
        if (normalizedBitmap !== bitmap) {
            normalizedBitmap.recycle()
        }
        bitmap.recycle()
    }
}

private fun File.normalizeByExif(bitmap: Bitmap): Bitmap {
    val orientation = runCatching {
        ExifInterface(absolutePath).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL
        )
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    val transform = mapExifOrientationToTransform(orientation)
    return applyExifTransform(bitmap, transform)
}

private fun applyExifTransform(bitmap: Bitmap, transform: ExifTransformType): Bitmap {
    if (transform == ExifTransformType.NONE) return bitmap

    val matrix = Matrix()
    when (transform) {
        ExifTransformType.NONE -> return bitmap
        ExifTransformType.FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
        ExifTransformType.ROTATE_180 -> matrix.setRotate(180f)
        ExifTransformType.FLIP_VERTICAL -> matrix.setScale(1f, -1f)
        ExifTransformType.TRANSPOSE -> {
            matrix.setRotate(90f)
            matrix.postScale(-1f, 1f)
        }
        ExifTransformType.ROTATE_90 -> matrix.setRotate(90f)
        ExifTransformType.TRANSVERSE -> {
            matrix.setRotate(270f)
            matrix.postScale(-1f, 1f)
        }
        ExifTransformType.ROTATE_270 -> matrix.setRotate(270f)
    }

    return runCatching {
        Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }.getOrElse { bitmap }
}

private fun File.encodeToBase64Streaming(maxBytes: Long = Long.MAX_VALUE): String {
    val byteArrayOutputStream = ByteArrayOutputStream()
    Base64.getEncoder().wrap(byteArrayOutputStream).use { base64Stream ->
        inputStream().use { input ->
            val buffer = ByteArray(8 * 1024)
            var totalBytes = 0L
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                totalBytes += read
                require(totalBytes <= maxBytes) { "File exceeds the ${maxBytes / (1024 * 1024)} MiB size limit" }
                base64Stream.write(buffer, 0, read)
            }
        }
    }
    return byteArrayOutputStream.toString(Charsets.ISO_8859_1.name())
}

internal data class ImageSize(val width: Int, val height: Int)

/** 等比缩放到长边不超过 [maxDimension]、总像素不超过 [maxPixels]，已在限制内时保持原尺寸 */
internal fun calculateImageTargetSize(
    width: Int,
    height: Int,
    maxDimension: Int,
    maxPixels: Long
): ImageSize {
    if (width <= 0 || height <= 0) return ImageSize(width, height)

    val pixelScale = sqrt(maxPixels.toDouble() / (width.toLong() * height))
    val dimensionScale = maxDimension.toDouble() / max(width, height)
    val scale = minOf(1.0, pixelScale, dimensionScale)
    if (scale >= 1.0) return ImageSize(width, height)

    return ImageSize(
        width = (width * scale).toInt().coerceAtLeast(1),
        height = (height * scale).toInt().coerceAtLeast(1)
    )
}

/** 不让采样后的尺寸小于目标尺寸的最大 2 的幂次采样率 */
internal fun calculateImageInSampleSize(
    width: Int,
    height: Int,
    targetWidth: Int,
    targetHeight: Int
): Int {
    if (width <= 0 || height <= 0) return 1

    var inSampleSize = 1
    while (width / (inSampleSize * 2) >= targetWidth && height / (inSampleSize * 2) >= targetHeight) {
        inSampleSize *= 2
    }
    return inSampleSize
}

private fun File.guessMimeType(): Result<String> = runCatching {
    inputStream().use { input ->
        val bytes = ByteArray(16)
        val read = input.read(bytes)
        if (read < 12) error("File too short to determine MIME type")

        // 判断 HEIF/HEIC/AVIF 格式：ISO-BMFF 容器，"ftyp" box 位于字节 4..8，主品牌码位于 8..12
        // 新手机的 HDR HEIF 照片常用 heix/hevc/mif1/msf1 等品牌码，而非仅 heic，需全部识别
        if (bytes.copyOfRange(4, 8).toString(Charsets.US_ASCII) == "ftyp") {
            when (bytes.copyOfRange(8, 12).toString(Charsets.US_ASCII)) {
                "heic", "heix", "heim", "heis",
                "hevc", "hevx", "hevm", "hevs",
                "mif1", "msf1", "heif",
                -> return@runCatching "image/heic"

                "avif", "avis" -> return@runCatching "image/avif"
            }
        }

        // 判断 JPEG 格式：开头为 0xFF 0xD8
        if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()) {
            return@runCatching "image/jpeg"
        }

        // 判断 PNG 格式：开头为 89 50 4E 47 0D 0A 1A 0A
        if (bytes.copyOfRange(0, 8).contentEquals(
                byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
            )
        ) {
            return@runCatching "image/png"
        }

        // 判断WebP格式：开头为 "RIFF" + 4字节长度 + "WEBP"
        if (bytes.copyOfRange(0, 4).toString(Charsets.US_ASCII) == "RIFF" && bytes.copyOfRange(8, 12)
                .toString(Charsets.US_ASCII) == "WEBP"
        ) {
            return@runCatching "image/webp"
        }

        // 判断 GIF 格式：开头为 "GIF89a" 或 "GIF87a"
        val header = bytes.copyOfRange(0, 6).toString(Charsets.US_ASCII)
        if (header == "GIF89a" || header == "GIF87a") {
            return@runCatching "image/gif"
        }

        error(
            "Failed to guess MIME type: $header, ${
                bytes.joinToString(",") {
                    it.toUByte().toString()
                }
            }"
        )
    }
}
