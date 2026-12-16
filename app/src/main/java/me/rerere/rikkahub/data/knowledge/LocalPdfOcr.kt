package me.rerere.rikkahub.data.knowledge

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.ceil
import kotlin.math.min

/** On-device Chinese/Latin OCR for image-only PDF pages. */
class LocalPdfOcr(
    private val maxPages: Int = MAX_PAGES,
    private val maxPageEdge: Int = MAX_PAGE_EDGE,
) {
    suspend fun recognize(file: File): KnowledgeParseResult = withContext(Dispatchers.IO) {
        if (!file.isFile) {
            return@withContext KnowledgeParseResult.Failure(KnowledgeErrorCode.PARSE_FAILED, "PDF file not found")
        }
        if (file.length() > MAX_SOURCE_FILE_BYTES) {
            return@withContext KnowledgeParseResult.Failure(
                KnowledgeErrorCode.FILE_TOO_LARGE,
                (MAX_SOURCE_FILE_BYTES / (1024 * 1024)).toString(),
            )
        }
        runCatching { recognizePages(file) }.fold(
            onSuccess = { text ->
                val normalized = KnowledgeParser.normalizeText(text)
                if (normalized.trim().length < MIN_INDEXABLE_TEXT_LENGTH) {
                    KnowledgeParseResult.Failure(
                        KnowledgeErrorCode.OCR_FAILED,
                        "未识别到足够的文字内容",
                    )
                } else if (normalized.length > MAX_EXTRACTED_TEXT_CHARS) {
                    KnowledgeParseResult.Failure(
                        KnowledgeErrorCode.FILE_TOO_LARGE,
                        (MAX_EXTRACTED_TEXT_CHARS / (1024 * 1024)).toString(),
                    )
                } else {
                    KnowledgeParseResult.Success(normalized)
                }
            },
            onFailure = { error ->
                if (error is CancellationException) throw error
                val code = if (error is OcrPageLimitException) {
                    KnowledgeErrorCode.OCR_PAGE_LIMIT
                } else {
                    KnowledgeErrorCode.OCR_FAILED
                }
                KnowledgeParseResult.Failure(code, error.message ?: error::class.simpleName.orEmpty())
            },
        )
    }

    private suspend fun recognizePages(file: File): String {
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = PdfRenderer(descriptor)
        try {
            if (renderer.pageCount > maxPages) throw OcrPageLimitException()
            val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
            try {
                return buildString {
                    for (pageIndex in 0 until renderer.pageCount) {
                        currentCoroutineContext().ensureActive()
                        val page = renderer.openPage(pageIndex)
                        val recognized = try {
                            val longestEdge = maxOf(page.width, page.height).coerceAtLeast(1)
                            val scale = min(2.5f, maxPageEdge.toFloat() / longestEdge)
                            val bitmapWidth = ceil(page.width * scale).toInt().coerceAtLeast(1)
                            val bitmapHeight = ceil(page.height * scale).toInt().coerceAtLeast(1)
                            val bitmap = Bitmap.createBitmap(bitmapWidth, bitmapHeight, Bitmap.Config.ARGB_8888)
                            try {
                                val matrix = Matrix().apply { setScale(bitmapWidth.toFloat() / page.width, bitmapHeight.toFloat() / page.height) }
                                page.render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap, 0))).text
                            } finally {
                                bitmap.recycle()
                            }
                        } finally {
                            page.close()
                        }
                        if (recognized.isNotBlank()) {
                            if (isNotEmpty()) appendLine().appendLine()
                            append("[PDF 第 ").append(pageIndex + 1).appendLine(" 页]")
                            append(recognized)
                        }
                    }
                }
            } finally {
                recognizer.close()
            }
        } finally {
            renderer.close()
            descriptor.close()
        }
    }

    private class OcrPageLimitException : Exception("PDF 页数超过本地 OCR 上限 $MAX_PAGES 页")

    private companion object {
        const val MAX_PAGES = 120
        const val MAX_PAGE_EDGE = 2400
    }
}
