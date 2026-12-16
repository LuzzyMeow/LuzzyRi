package me.rerere.rikkahub.data.localmodels

import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * GGUF 头部元数据里的一个标量值。
 *
 * 数组（tokenizer 词表、merges 等）不在这里建模：它们可能占几十 MB，解析时只跳过、不分配。
 */
sealed interface GgufScalar {
    data class Text(val value: String) : GgufScalar
    data class Number(val value: Double) : GgufScalar
    data class Bool(val value: Boolean) : GgufScalar
}

/**
 * 从 GGUF 文件头解析出的元数据（只保留 `general.*` 标量与采样推荐）。
 *
 * `general.sampling.*` 是 llama.cpp 约定的模型自带采样默认值（见 `llama.h` 的
 * `LLAMA_MODEL_META_KEY_SAMPLING_*`、`llama-model.cpp` 读取处），例如：
 * `general.sampling.temp`、`general.sampling.top_k`、`general.sampling.top_p`、
 * `general.sampling.penalty_repeat`、`general.sampling.penalty_last_n`、`general.sampling.min_p`。
 */
data class GgufMetadata(
    val version: Int,
    val scalars: Map<String, GgufScalar> = emptyMap(),
) {
    val architecture: String? get() = text("general.architecture")
    val name: String? get() = text("general.name")
    val basename: String? get() = text("general.basename")

    /** `general.sampling.` 之后的键（如 `temp`、`top_k`）→ 数值。 */
    val sampling: Map<String, Double>
        get() = buildMap {
            scalars.forEach { (key, value) ->
                if (key.startsWith(SAMPLING_PREFIX) && value is GgufScalar.Number) {
                    put(key.removePrefix(SAMPLING_PREFIX), value.value)
                }
            }
        }

    private fun text(key: String): String? = (scalars[key] as? GgufScalar.Text)?.value

    companion object {
        const val SAMPLING_PREFIX = "general.sampling."
    }
}

/**
 * 流式读取 GGUF 元数据头，不把整个模型或大数组读入内存。
 *
 * - 支持 GGUF v2/v3（u64 计数字段）以及旧 v1 的 u32 计数字段；
 * - 只读头部 KV，不解析张量数据；
 * - 大字符串（非 `general.*`）与数组逐项跳过：数组里的字符串只读长度再 seek/skip，绝不构造 String；
 * - 文件不存在、被截断、魔数/类型非法等任何错误一律返回 null，不向 UI 抛异常。
 *
 * 纯 JVM IO，可在 `Dispatchers.IO` 或 JVM 单测中直接使用。
 */
object GgufMetadataReader {
    private const val MAGIC_SIZE = 4
    private const val MAX_KV_COUNT = 2_000_000L
    private const val MAX_KEY_BYTES = 65_536
    private const val MAX_RETAINED_STRING_BYTES = 1_048_576
    private const val BUFFER_SIZE = 64 * 1024

    // GGUF metadata value types (gguf.h)
    private const val TYPE_UINT8 = 0
    private const val TYPE_INT8 = 1
    private const val TYPE_UINT16 = 2
    private const val TYPE_INT16 = 3
    private const val TYPE_UINT32 = 4
    private const val TYPE_INT32 = 5
    private const val TYPE_FLOAT32 = 6
    private const val TYPE_BOOL = 7
    private const val TYPE_STRING = 8
    private const val TYPE_ARRAY = 9
    private const val TYPE_UINT64 = 10
    private const val TYPE_INT64 = 11
    private const val TYPE_FLOAT64 = 12

    fun read(path: String): GgufMetadata? = read(File(path))

    fun read(file: File): GgufMetadata? {
        if (!file.isFile) return null
        // v1 header = 16 bytes, v2/v3 = 24 bytes; anything shorter cannot be valid.
        if (file.length() < 16L) return null
        return runCatching {
            RandomAccessFile(file, "r").use { raf -> parse(raf) }
        }.getOrNull()
    }

    private fun parse(raf: RandomAccessFile): GgufMetadata? {
        val reader = LittleEndianReader(raf)
        val magic = reader.readBytes(MAGIC_SIZE)
        if (!magic.contentEquals(byteArrayOf(0x47, 0x47, 0x55, 0x46))) return null // "GGUF"
        val version = reader.readU32().toInt()
        if (version !in 1..3) return null
        val wideCounts = version >= 2
        val tensorCount = if (wideCounts) reader.readCount64() else reader.readU32()
        val kvCount = if (wideCounts) reader.readCount64() else reader.readU32()
        if (tensorCount < 0 || kvCount < 0 || kvCount > MAX_KV_COUNT) return null

        val scalars = LinkedHashMap<String, GgufScalar>()
        var i = 0L
        while (i < kvCount) {
            val keyLength = if (wideCounts) reader.readCount64() else reader.readU32()
            if (keyLength <= 0L || keyLength > MAX_KEY_BYTES) return null
            val key = String(reader.readBytes(keyLength.toInt()), Charsets.UTF_8)
            val valueType = reader.readU32().toInt()
            val retain = key.startsWith("general.")
            var scalar: GgufScalar? = null
            when (valueType) {
                TYPE_UINT8 -> scalar = GgufScalar.Number(reader.readU8().toDouble())
                TYPE_INT8 -> scalar = GgufScalar.Number(reader.readU8().toByte().toDouble())
                TYPE_UINT16 -> scalar = GgufScalar.Number(reader.readU16().toDouble())
                TYPE_INT16 -> scalar = GgufScalar.Number(reader.readU16().toShort().toDouble())
                TYPE_UINT32 -> scalar = GgufScalar.Number(reader.readU32().toDouble())
                TYPE_INT32 -> scalar = GgufScalar.Number(reader.readU32Raw().toDouble())
                TYPE_FLOAT32 -> scalar = GgufScalar.Number(Float.fromBits(reader.readU32Raw()).toDouble())
                TYPE_BOOL -> scalar = GgufScalar.Bool(reader.readU8() != 0)
                TYPE_STRING -> {
                    val length = if (wideCounts) reader.readCount64() else reader.readU32()
                    if (retain && length in 0L..MAX_RETAINED_STRING_BYTES.toLong()) {
                        scalar = GgufScalar.Text(String(reader.readBytes(length.toInt()), Charsets.UTF_8))
                    } else {
                        reader.skip(length)
                    }
                }
                TYPE_ARRAY -> {
                    val elementType = reader.readU32().toInt()
                    val count = if (wideCounts) reader.readCount64() else reader.readU32()
                    skipArray(reader, elementType, count, wideCounts)
                }
                TYPE_UINT64 -> {
                    val raw = reader.readU64Raw()
                    val value = if (raw >= 0L) {
                        raw.toDouble()
                    } else {
                        // Unsigned 64-bit value above Long.MAX_VALUE.
                        (raw ushr 1).toDouble() * 2.0 + (raw and 1L).toDouble()
                    }
                    scalar = GgufScalar.Number(value)
                }
                TYPE_INT64 -> scalar = GgufScalar.Number(reader.readU64Raw().toDouble())
                TYPE_FLOAT64 -> scalar = GgufScalar.Number(Double.fromBits(reader.readU64Raw()))
                else -> return null
            }
            if (retain && scalar != null) {
                scalars[key] = scalar
            }
            i++
        }
        return GgufMetadata(version = version, scalars = scalars)
    }

    /**
     * 跳过一个数组的值体（类型与元素个数已由调用方读取）。
     * 定长数值数组整体 skip；字符串数组逐个读取长度后 skip 字符串本体，不分配内容。
     */
    private fun skipArray(reader: LittleEndianReader, elementType: Int, count: Long, wideCounts: Boolean) {
        if (count < 0L) throw EOFException("negative array count")
        val width = when (elementType) {
            TYPE_UINT8, TYPE_INT8, TYPE_BOOL -> 1
            TYPE_UINT16, TYPE_INT16 -> 2
            TYPE_UINT32, TYPE_INT32, TYPE_FLOAT32 -> 4
            TYPE_UINT64, TYPE_INT64, TYPE_FLOAT64 -> 8
            TYPE_STRING -> 0
            TYPE_ARRAY -> throw IOException("nested arrays are not supported")
            else -> throw IOException("unknown array element type: $elementType")
        }
        if (elementType == TYPE_STRING) {
            // 每个字符串至少有长度字段；提前拒绝明显不可能的超大 count，避免长时间空转。
            val lengthFieldBytes = if (wideCounts) 8L else 4L
            if (count > reader.remaining() / lengthFieldBytes) throw EOFException("truncated string array")
            var j = 0L
            while (j < count) {
                val length = if (wideCounts) reader.readCount64() else reader.readU32()
                if (length < 0L) throw EOFException("negative string length")
                reader.skip(length)
                j++
            }
        } else {
            val totalBytes = try {
                Math.multiplyExact(count, width.toLong())
            } catch (e: ArithmeticException) {
                throw EOFException("array too large")
            }
            reader.skip(totalBytes)
        }
    }

    /** 带 64KB 缓冲的小端顺序读取器；大跳转直接 seek，不把跳过的内容读进内存。 */
    private class LittleEndianReader(private val raf: RandomAccessFile) {
        private val buffer = ByteArray(BUFFER_SIZE)
        private val fileLength = raf.length()
        private var bufferStart = 0L
        private var bufferPos = 0
        private var bufferLen = 0

        private fun position(): Long = bufferStart + bufferPos
        fun remaining(): Long = (fileLength - position()).coerceAtLeast(0L)

        private fun refill() {
            if (bufferPos < bufferLen) return
            bufferStart += bufferLen.toLong()
            bufferPos = 0
            raf.seek(bufferStart)
            val n = raf.read(buffer, 0, buffer.size)
            if (n <= 0) {
                bufferLen = 0
                throw EOFException("unexpected end of GGUF file")
            }
            bufferLen = n
        }

        fun readU8(): Int {
            refill()
            return buffer[bufferPos++].toInt() and 0xFF
        }

        fun readBytes(count: Int): ByteArray {
            if (count < 0) throw EOFException("negative read length")
            val out = ByteArray(count)
            var offset = 0
            while (offset < count) {
                if (bufferPos >= bufferLen) refill()
                val take = minOf(count - offset, bufferLen - bufferPos)
                System.arraycopy(buffer, bufferPos, out, offset, take)
                bufferPos += take
                offset += take
            }
            return out
        }

        fun skip(count: Long) {
            if (count < 0L) throw EOFException("negative skip")
            if (count == 0L) return
            val target = position() + count
            if (target < 0L || target > fileLength) throw EOFException("skip past end of GGUF file")
            if (target <= bufferStart + bufferLen && target >= bufferStart) {
                bufferPos = (target - bufferStart).toInt()
            } else {
                bufferStart = target
                bufferPos = 0
                bufferLen = 0
                raf.seek(target)
            }
        }

        fun readU16(): Int = readU8() or (readU8() shl 8)

        fun readU32Raw(): Int =
            readU8() or (readU8() shl 8) or (readU8() shl 16) or (readU8() shl 24)

        fun readU32(): Long = readU32Raw().toLong() and 0xFFFF_FFFFL

        fun readU64Raw(): Long {
            val low = readU32Raw().toLong() and 0xFFFF_FFFFL
            val high = readU32Raw().toLong() and 0xFFFF_FFFFL
            return low or (high shl 32)
        }

        /** GGUF v2/v3 的计数/长度字段是 u64；超出 Long 范围或为负按坏文件处理。 */
        fun readCount64(): Long {
            val value = readU64Raw()
            if (value < 0L) throw EOFException("unsigned 64-bit length/count out of range")
            return value
        }
    }
}
