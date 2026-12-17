package me.rerere.rikkahub.data.bilibili

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import kotlin.math.max

internal data class PreparedDynamicImage(
    val bytes: ByteArray,
    val extension: String,
    val mimeType: String,
)

internal fun detectBilibiliImageMime(bytes: ByteArray, sourceUrl: String): String {
    if (bytes.size >= 8 &&
        bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
        bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
    ) return "image/png"
    if (bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()) return "image/jpeg"
    if (bytes.size >= 6 &&
        bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte()
    ) return "image/gif"
    if (bytes.size >= 12 &&
        bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
        bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
        bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
        bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
    ) return "image/webp"
    val path = sourceUrl.substringBefore('?').substringBefore('#').lowercase()
    return when {
        path.endsWith(".png") -> "image/png"
        path.endsWith(".webp") -> "image/webp"
        path.endsWith(".gif") -> "image/gif"
        else -> "image/jpeg"
    }
}

/**
 * Downscale Bilibili images to keep multimodal tool payloads bounded. On JVM unit tests the
 * Android bitmap decoder returns null/default values, so the raw bytes are returned unchanged.
 */
internal fun prepareDynamicImage(
    bytes: ByteArray,
    sourceUrl: String,
    maxEdge: Int,
): PreparedDynamicImage {
    val sourceMime = detectBilibiliImageMime(bytes, sourceUrl)
    val fallbackExt = when (sourceMime) {
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        else -> "jpg"
    }
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return@runCatching PreparedDynamicImage(bytes, fallbackExt, sourceMime)
        }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxEdge) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(
            bytes,
            0,
            bytes.size,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            },
        ) ?: return@runCatching PreparedDynamicImage(bytes, fallbackExt, sourceMime)
        val longest = max(decoded.width, decoded.height)
        val scaled = if (longest > maxEdge) {
            val scale = maxEdge.toFloat() / longest
            Bitmap.createScaledBitmap(
                decoded,
                (decoded.width * scale).toInt().coerceAtLeast(1),
                (decoded.height * scale).toInt().coerceAtLeast(1),
                true,
            )
        } else {
            decoded
        }
        try {
            val usePng = sourceMime == "image/png"
            val output = ByteArrayOutputStream()
            val format = if (usePng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
            val ok = scaled.compress(format, 88, output)
            if (ok && output.size() > 0) {
                PreparedDynamicImage(
                    bytes = output.toByteArray(),
                    extension = if (usePng) "png" else "jpg",
                    mimeType = if (usePng) "image/png" else "image/jpeg",
                )
            } else {
                PreparedDynamicImage(bytes, fallbackExt, sourceMime)
            }
        } finally {
            if (scaled !== decoded) scaled.recycle()
            decoded.recycle()
        }
    }.getOrElse {
        PreparedDynamicImage(bytes, fallbackExt, sourceMime)
    }
}
