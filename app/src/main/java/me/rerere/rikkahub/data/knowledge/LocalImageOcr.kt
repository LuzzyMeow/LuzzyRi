package me.rerere.rikkahub.data.knowledge

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/** On-device Chinese/Latin OCR for image knowledge items when multimodal embedding is unavailable. */
class LocalImageOcr(
    private val maxEdge: Int = MAX_EDGE,
) {
    suspend fun recognize(file: File): KnowledgeParseResult = withContext(Dispatchers.IO) {
        if (!file.isFile) {
            return@withContext KnowledgeParseResult.Failure(KnowledgeErrorCode.PARSE_FAILED, "image file not found")
        }
        if (file.length() > MAX_SOURCE_FILE_BYTES) {
            return@withContext KnowledgeParseResult.Failure(
                KnowledgeErrorCode.FILE_TOO_LARGE,
                (MAX_SOURCE_FILE_BYTES / (1024 * 1024)).toString(),
            )
        }
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            check(bounds.outWidth > 0 && bounds.outHeight > 0) { "图片无法解码" }
            val sample = sampleSize(bounds.outWidth, bounds.outHeight, maxEdge)
            val bitmap = checkNotNull(
                BitmapFactory.decodeFile(
                    file.absolutePath,
                    BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    },
                )
            ) { "图片无法解码" }
            try {
                val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
                try {
                    Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap, 0))).text
                } finally {
                    recognizer.close()
                }
            } finally {
                bitmap.recycle()
            }
        }.fold(
            onSuccess = { raw ->
                val normalized = KnowledgeParser.normalizeText(raw)
                when {
                    normalized.trim().length < MIN_INDEXABLE_TEXT_LENGTH -> KnowledgeParseResult.Failure(
                        KnowledgeErrorCode.OCR_FAILED,
                        "未识别到足够的文字内容；图片索引需要 Gemini gemini-embedding-2 多模态嵌入或更清晰的文字图片",
                    )
                    normalized.length > MAX_EXTRACTED_TEXT_CHARS -> KnowledgeParseResult.Failure(
                        KnowledgeErrorCode.FILE_TOO_LARGE,
                        (MAX_EXTRACTED_TEXT_CHARS / (1024 * 1024)).toString(),
                    )
                    else -> KnowledgeParseResult.Success(normalized)
                }
            },
            onFailure = { error ->
                if (error is CancellationException) throw error
                KnowledgeParseResult.Failure(
                    KnowledgeErrorCode.OCR_FAILED,
                    error.message ?: error::class.simpleName.orEmpty(),
                )
            },
        )
    }

    companion object {
        const val MAX_EDGE = 2400

        private fun sampleSize(width: Int, height: Int, maxEdge: Int): Int {
            var sample = 1
            var longest = max(width, height)
            while (longest / 2 >= maxEdge) {
                sample *= 2
                longest /= 2
            }
            return sample
        }

        @Suppress("unused")
        private fun scaledSize(width: Int, height: Int, maxEdge: Int): Pair<Int, Int> {
            val longest = max(width, height).coerceAtLeast(1)
            val scale = maxEdge.toFloat() / longest
            return ceil(width * scale).toInt().coerceAtLeast(1) to
                ceil(height * scale).toInt().coerceAtLeast(1)
        }
    }
}
