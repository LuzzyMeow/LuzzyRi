package me.rerere.rikkahub.data.knowledge

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.ceil

private const val MAX_INLINE_BYTES = 12 * 1024 * 1024
private const val MAX_INLINE_PDF_PAGES = 6
private const val MEDIA_EDGE = 1600
private const val TILE_OVERLAP = 160
private const val MAX_IMAGE_TILES = 64

internal fun interface KnowledgeMediaEmbedder {
    suspend fun embed(
        file: File,
        mimeType: String,
        provider: me.rerere.ai.provider.ProviderSetting.Google,
        emit: suspend (String?, List<Float>) -> Unit,
    )
}

/** Emits one bounded payload at a time, with a stable source location for recall. */
internal class KnowledgeMediaSlices {
    suspend fun visit(file: File, mimeType: String, emit: suspend (String?, String, ByteArray) -> Unit) =
        withContext(Dispatchers.IO) {
            check(file.isFile && file.length() in 1..MAX_SOURCE_FILE_BYTES) { "媒体文件缺失、为空或超过导入上限" }
            if (mimeType == "application/pdf") {
                visitPdf(file, emit)
            } else {
                visitImage(file, mimeType, emit)
            }
        }

    private suspend fun visitPdf(file: File, emit: suspend (String?, String, ByteArray) -> Unit) {
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = try {
            PdfRenderer(descriptor)
        } catch (error: Exception) {
            descriptor.close()
            throw error
        }
        renderer.use { pdf ->
            check(pdf.pageCount > 0) { "PDF 没有可索引页面" }
            if (pdf.pageCount <= MAX_INLINE_PDF_PAGES && file.length() <= MAX_INLINE_BYTES) {
                emit(null, "application/pdf", file.readBytes())
                return
            }
            for (index in 0 until pdf.pageCount) {
                currentCoroutineContext().ensureActive()
                val bytes = pdf.openPage(index).use { page ->
                    val scale = MEDIA_EDGE.toFloat() / maxOf(page.width, page.height)
                    val width = ceil(page.width * scale).toInt().coerceAtLeast(1)
                    val height = ceil(page.height * scale).toInt().coerceAtLeast(1)
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    try {
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, Matrix().apply { setScale(scale, scale) }, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bitmap.jpeg()
                    } finally {
                        bitmap.recycle()
                    }
                }
                emit("PDF · 第 ${index + 1} 页", "image/jpeg", bytes)
            }
        }
    }

    @Suppress("DEPRECATION") // The one-argument decoder requires Android 12.
    private suspend fun visitImage(file: File, mimeType: String, emit: suspend (String?, String, ByteArray) -> Unit) {
        val decoder = checkNotNull(BitmapRegionDecoder.newInstance(file.absolutePath, false)) { "图片无法解码" }
        try {
            val width = decoder.width
            val height = decoder.height
            if (maxOf(width, height) <= MEDIA_EDGE && file.length() <= MAX_INLINE_BYTES) {
                emit(null, mimeType, file.readBytes())
                return
            }
            val plan = planKnowledgeImageTiles(width, height)
            for ((index, tile) in plan.tiles.withIndex()) {
                currentCoroutineContext().ensureActive()
                val bounds = Rect(tile.left, tile.top, tile.right, tile.bottom)
                val bitmap = checkNotNull(decoder.decodeRegion(bounds, BitmapFactory.Options().apply {
                    inSampleSize = plan.sampleSize
                })) { "图片分片无法解码" }
                val bytes = try {
                    bitmap.jpeg()
                } finally {
                    bitmap.recycle()
                }
                emit("图片 · 分片 ${index + 1}（${tile.left}, ${tile.top}）", "image/jpeg", bytes)
            }
        } finally {
            decoder.recycle()
        }
    }

    private fun Bitmap.jpeg(): ByteArray = ByteArrayOutputStream().use { output ->
        check(compress(Bitmap.CompressFormat.JPEG, 90, output)) { "媒体分片编码失败" }
        check(output.size() <= MAX_INLINE_BYTES) { "媒体分片超过请求大小上限" }
        output.toByteArray()
    }
}

internal data class KnowledgeImageTile(val left: Int, val top: Int, val right: Int, val bottom: Int)
internal data class KnowledgeImageTilePlan(val sampleSize: Int, val tiles: List<KnowledgeImageTile>)

/** Keep overlapping coverage across tile edges and downsample only when the image has too many tiles. */
internal fun planKnowledgeImageTiles(width: Int, height: Int): KnowledgeImageTilePlan {
    require(width > 0 && height > 0)
    fun count(length: Int, sample: Int): Long {
        val remainder = (length - MEDIA_EDGE.toLong() * sample).coerceAtLeast(0)
        val stride = (MEDIA_EDGE - TILE_OVERLAP).toLong() * sample
        return 1 + (remainder + stride - 1) / stride
    }
    var sample = 1
    while (count(width, sample) * count(height, sample) > MAX_IMAGE_TILES) sample *= 2
    val edge = MEDIA_EDGE.toLong() * sample
    val stride = (MEDIA_EDGE - TILE_OVERLAP).toLong() * sample
    val tiles = buildList {
        for (row in 0 until count(height, sample)) {
            val top = row * stride
            for (column in 0 until count(width, sample)) {
                val left = column * stride
                add(KnowledgeImageTile(left.toInt(), top.toInt(), minOf(left + edge, width.toLong()).toInt(),
                    minOf(top + edge, height.toLong()).toInt()))
            }
        }
    }
    return KnowledgeImageTilePlan(sample, tiles)
}
