package me.rerere.rikkahub.data.localmodels

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * GGUF 头部解析器单测：合成最小 GGUF 字节，覆盖全部标量类型、大数组跳过、坏文件容错。
 */
class GgufMetadataReaderTest {

    @Test
    fun readsV3HeaderAndAllScalarValueTypes() {
        val builder = GgufTestBuilder(version = 3)
        builder.string("general.architecture", "qwen35")
        builder.string("general.name", "Qwen3.5-0.8B")
        builder.string("general.basename", "Qwen3.5-0.8B")
        builder.string("general.quantized_by", "Unsloth")
        builder.u8("general.test_u8", 255)
        builder.i8("general.test_i8", -5)
        builder.u16("general.test_u16", 65535)
        builder.i16("general.test_i16", -1234)
        builder.u32("general.test_u32", 0xFFFF_FFFF.toInt())
        builder.i32("general.test_i32", -42)
        builder.f32("general.test_f32", 0.125f)
        builder.bool("general.test_bool", true)
        builder.u64("general.test_u64", 1L shl 62)
        builder.u64("general.test_u64_high", Long.MIN_VALUE)
        builder.i64("general.test_i64", -1_234_567_890_123L)
        builder.f64("general.test_f64", -0.125)
        builder.f32("general.sampling.temp", 0.7f)
        builder.u32("general.sampling.top_k", 20)
        builder.f32("general.sampling.top_p", 0.95f)
        builder.f32("general.sampling.penalty_repeat", 1.05f)
        builder.f32("general.sampling.min_p", 0.0f)
        builder.string("tokenizer.ggml.model", "gpt2")

        withGgufFile(builder.build()) { file ->
            val raw = GgufMetadataReader.read(file)
            assertNotNull(raw)
            val metadata = raw!!
            assertEquals(3, metadata.version)
            assertEquals("qwen35", metadata.architecture)
            assertEquals("Qwen3.5-0.8B", metadata.name)
            assertEquals("Qwen3.5-0.8B", metadata.basename)
            assertEquals(GgufScalar.Text("Unsloth"), metadata.scalars["general.quantized_by"])
            assertEquals(GgufScalar.Number(255.0), metadata.scalars["general.test_u8"])
            assertEquals(GgufScalar.Number(-5.0), metadata.scalars["general.test_i8"])
            assertEquals(GgufScalar.Number(65535.0), metadata.scalars["general.test_u16"])
            assertEquals(GgufScalar.Number(-1234.0), metadata.scalars["general.test_i16"])
            assertEquals(GgufScalar.Number(4_294_967_295.0), metadata.scalars["general.test_u32"])
            assertEquals(GgufScalar.Number(-42.0), metadata.scalars["general.test_i32"])
            assertEquals(GgufScalar.Number(0.125), metadata.scalars["general.test_f32"])
            assertEquals(GgufScalar.Bool(true), metadata.scalars["general.test_bool"])
            assertEquals(GgufScalar.Number((1L shl 62).toDouble()), metadata.scalars["general.test_u64"])
            assertEquals(GgufScalar.Number(9_223_372_036_854_775_808.0), metadata.scalars["general.test_u64_high"])
            assertEquals(GgufScalar.Number(-1_234_567_890_123.0), metadata.scalars["general.test_i64"])
            assertEquals(GgufScalar.Number(-0.125), metadata.scalars["general.test_f64"])
            // 非 general.* 的标量不保留，确认不会把 tokenizer 模板之类的大字符串带入内存。
            assertFalse(metadata.scalars.containsKey("tokenizer.ggml.model"))

            val sampling = metadata.sampling
            assertEquals(0.7f.toDouble(), sampling["temp"]!!, 0.0)
            assertEquals(20.0, sampling["top_k"]!!, 0.0)
            assertEquals(0.95f.toDouble(), sampling["top_p"]!!, 0.0)
            assertEquals(1.05f.toDouble(), sampling["penalty_repeat"]!!, 0.0)
            assertEquals(0.0, sampling["min_p"]!!, 0.0)
            assertEquals(5, sampling.size)
        }
    }

    @Test
    fun readsV2AndV1Headers() {
        val v2 = GgufTestBuilder(version = 2).apply {
            string("general.architecture", "qwen35")
            f32("general.sampling.temp", 0.6f)
        }.build()
        withGgufFile(v2) { file ->
            val metadata = GgufMetadataReader.read(file)
            assertEquals(2, metadata?.version)
            assertEquals("qwen35", metadata?.architecture)
            assertEquals(0.6f.toDouble(), metadata?.sampling?.get("temp")!!, 0.0)
        }

        val v1 = GgufTestBuilder(version = 1).apply {
            string("general.architecture", "qwen35")
        }.build()
        withGgufFile(v1) { file ->
            val metadata = GgufMetadataReader.read(file)
            assertEquals(1, metadata?.version)
            assertEquals("qwen35", metadata?.architecture)
        }
    }

    @Test
    fun skipsLargeStringAndNumericArraysWithoutAllocatingValues() {
        val builder = GgufTestBuilder(version = 3)
        builder.string("general.architecture", "qwen35")
        builder.string("general.name", "Qwen3.5-0.8B")
        // 模拟真实 Qwen3.5 GGUF：几万个词表 token / merges 字符串 + token_type 整数数组，
        // 采样键放在这些大数组之后，只有正确跳过才能读到。
        val tokens = ArrayList<String>(50_004)
        tokens.add("")
        for (i in 1 until 50_000) tokens.add("tok$i")
        tokens.add("汉字")
        tokens.add("</s>")
        builder.stringArray("tokenizer.ggml.tokens", tokens)
        builder.stringArray("tokenizer.ggml.merges", List(40_000) { "a b $it" })
        builder.u32Array("tokenizer.ggml.token_type", 50_002, value = 1)
        // 非 general.* 的超长字符串也应直接跳过。
        builder.string("tokenizer.chat_template", "tpl-".repeat(20_000))
        builder.f32("general.sampling.temp", 0.65f)
        builder.u32("general.sampling.top_k", 33)
        builder.f32("general.sampling.top_p", 0.9f)
        builder.f32("general.sampling.penalty_repeat", 1.05f)
        builder.string("general.basename", "Qwen3.5-0.8B")

        withGgufFile(builder.build()) { file ->
            val raw = GgufMetadataReader.read(file)
            assertNotNull(raw)
            val metadata = raw!!
            assertEquals("qwen35", metadata.architecture)
            assertEquals(0.65f.toDouble(), metadata.sampling["temp"]!!, 0.0)
            assertEquals(33.0, metadata.sampling["top_k"]!!, 0.0)
            assertEquals(0.9f.toDouble(), metadata.sampling["top_p"]!!, 0.0)
            assertEquals(1.05f.toDouble(), metadata.sampling["penalty_repeat"]!!, 0.0)
            assertEquals("Qwen3.5-0.8B", metadata.basename)
            assertFalse(metadata.scalars.containsKey("tokenizer.ggml.tokens"))
            assertFalse(metadata.scalars.containsKey("tokenizer.ggml.token_type"))
            assertFalse(metadata.scalars.containsKey("tokenizer.chat_template"))
        }
    }

    @Test
    fun returnsNullForMissingOrMalformedFilesWithoutThrowing() {
        val missing = File("definitely-not-a-real-gguf-${System.nanoTime()}.gguf")
        assertNull(GgufMetadataReader.read(missing))

        withGgufFile(ByteArray(0)) { assertNull(GgufMetadataReader.read(it)) }
        withGgufFile("GGUF".toByteArray(Charsets.US_ASCII)) { assertNull(GgufMetadataReader.read(it)) }
        withGgufFile("ABCD".toByteArray(Charsets.US_ASCII) + ByteArray(40)) { assertNull(GgufMetadataReader.read(it)) }
        withGgufFile(GgufTestBuilder(version = 4).apply { string("general.architecture", "x") }.build()) {
            assertNull(GgufMetadataReader.read(it))
        }

        val valid = GgufTestBuilder(version = 3).apply {
            string("general.architecture", "qwen35")
            f32("general.sampling.temp", 0.7f)
        }.build()
        withGgufFile(valid) { assertNotNull(GgufMetadataReader.read(it)) }
        withGgufFile(valid.copyOf(valid.size - 2)) { assertNull(GgufMetadataReader.read(it)) }
        withGgufFile(valid.copyOf(20)) { assertNull(GgufMetadataReader.read(it)) }

        // Header 声明的 KV 数量比实际多 → 读取越界按坏文件处理。
        withGgufFile(GgufTestBuilder(version = 3).apply { string("general.architecture", "qwen35") }.build(declaredKvCount = 3)) {
            assertNull(GgufMetadataReader.read(it))
        }
        // 未知值类型 / 未知数组元素类型 / 超大键长度 / 不可能的大数组计数。
        withGgufFile(GgufTestBuilder(version = 3).apply { unknownValueType("general.architecture") }.build()) {
            assertNull(GgufMetadataReader.read(it))
        }
        withGgufFile(GgufTestBuilder(version = 3).apply { unknownArrayElement("general.arr") }.build()) {
            assertNull(GgufMetadataReader.read(it))
        }
        withGgufFile(GgufTestBuilder(version = 3).apply { hugeKeyLength(1L shl 40) }.build()) {
            assertNull(GgufMetadataReader.read(it))
        }
        withGgufFile(GgufTestBuilder(version = 3).apply { stringArrayClaimingCount("tokenizer.ggml.tokens", Long.MAX_VALUE / 4) }.build()) {
            assertNull(GgufMetadataReader.read(it))
        }
        withGgufFile(GgufTestBuilder(version = 3).apply { stringArrayClaimingCount("tokenizer.ggml.tokens", -1L) }.build()) {
            assertNull(GgufMetadataReader.read(it))
        }
        // 目录不是文件 → null。
        val dir = Files.createTempDirectory("luzzy-gguf-dir-test").toFile()
        try {
            assertNull(GgufMetadataReader.read(dir))
        } finally {
            dir.delete()
        }
    }

    @Test
    fun fileLoaderAndAdvisorCacheInvalidateWhenFileChanges() {
        LocalModelSamplingAdvisor.clearCache()
        val first = GgufTestBuilder(version = 3).apply {
            string("general.architecture", "qwen35")
            f32("general.sampling.temp", 0.7f)
        }.build()
        val second = GgufTestBuilder(version = 3).apply {
            string("general.architecture", "qwen35")
            f32("general.sampling.temp", 1.2f)
            f32("general.sampling.top_p", 0.8f)
        }.build()
        val dir = Files.createTempDirectory("luzzy-gguf-cache-test").toFile()
        val file = File(dir, "model.gguf")
        try {
            file.writeBytes(first)
            val loaded = loadLocalSamplingRecommendation(file)
            assertEquals(0.7f, loaded?.settings?.temperature)
            assertEquals(LocalSamplingRecommendationSource.GGUF_METADATA, loaded?.source)

            val cached1 = LocalModelSamplingAdvisor.recommendCached("entry-1", file)
            val cached2 = LocalModelSamplingAdvisor.recommendCached("entry-1", file)
            assertSame("同一 entryId + path + mtime + length 应命中缓存", cached1, cached2)
            assertEquals(0.7f, cached1?.settings?.temperature)

            val oldModified = file.lastModified()
            file.writeBytes(second)
            file.setLastModified(maxOf(oldModified + 5_000L, System.currentTimeMillis()))
            val refreshed = LocalModelSamplingAdvisor.recommendCached("entry-1", file)
            assertNotNull(refreshed)
            assertTrue(refreshed !== cached1)
            assertEquals(1.2f, refreshed?.settings?.temperature)
            assertEquals(0.8f, refreshed?.settings?.topP)

            assertNull(LocalModelSamplingAdvisor.recommendCached("missing", File(dir, "missing.gguf")))
        } finally {
            file.delete()
            dir.delete()
            LocalModelSamplingAdvisor.clearCache()
        }
    }

    private fun withGgufFile(bytes: ByteArray, block: (File) -> Unit) {
        val dir = Files.createTempDirectory("luzzy-gguf-test").toFile()
        val file = File(dir, "model.gguf")
        try {
            file.writeBytes(bytes)
            block(file)
        } finally {
            file.delete()
            dir.delete()
        }
    }
}

/** 测试用最小 GGUF 写入器：只写头部元数据 KV，不写张量。 */
private class GgufTestBuilder(private val version: Int = 3) {
    private val body = ByteArrayOutputStream()
    private var kvCount = 0
    private val wide get() = version >= 2

    private fun beginKey(name: String) {
        body.writeGgufString(name, wide)
        kvCount++
    }

    fun string(name: String, value: String) {
        beginKey(name)
        body.writeU32Le(8)
        body.writeGgufString(value, wide)
    }

    fun u8(name: String, value: Int) = scalar(name, 0) { body.write(value and 0xFF) }
    fun i8(name: String, value: Int) = scalar(name, 1) { body.write(value and 0xFF) }
    fun u16(name: String, value: Int) = scalar(name, 2) { body.writeU16Le(value) }
    fun i16(name: String, value: Int) = scalar(name, 3) { body.writeU16Le(value) }
    fun u32(name: String, value: Int) = scalar(name, 4) { body.writeU32Le(value) }
    fun i32(name: String, value: Int) = scalar(name, 5) { body.writeU32Le(value) }
    fun f32(name: String, value: Float) = scalar(name, 6) { body.writeU32Le(value.toRawBits()) }
    fun bool(name: String, value: Boolean) = scalar(name, 7) { body.write(if (value) 1 else 0) }
    fun u64(name: String, value: Long) = scalar(name, 10) { body.writeU64Le(value) }
    fun i64(name: String, value: Long) = scalar(name, 11) { body.writeU64Le(value) }
    fun f64(name: String, value: Double) = scalar(name, 12) { body.writeU64Le(value.toRawBits()) }

    private inline fun scalar(name: String, type: Int, writeValue: () -> Unit) {
        beginKey(name)
        body.writeU32Le(type)
        writeValue()
    }

    fun stringArray(name: String, values: List<String>) {
        beginKey(name)
        body.writeU32Le(9)
        body.writeU32Le(8)
        body.writeU64Le(values.size.toLong())
        for (value in values) body.writeGgufString(value, wide)
    }

    fun stringArrayClaimingCount(name: String, count: Long) {
        beginKey(name)
        body.writeU32Le(9)
        body.writeU32Le(8)
        body.writeU64Le(count)
    }

    fun u32Array(name: String, count: Int, value: Int) {
        beginKey(name)
        body.writeU32Le(9)
        body.writeU32Le(4)
        body.writeU64Le(count.toLong())
        repeat(count) { body.writeU32Le(value) }
    }

    fun unknownValueType(name: String) {
        beginKey(name)
        body.writeU32Le(99)
    }

    fun unknownArrayElement(name: String) {
        beginKey(name)
        body.writeU32Le(9)
        body.writeU32Le(99)
        body.writeU64Le(1)
    }

    fun hugeKeyLength(length: Long) {
        body.writeU64Le(length)
        kvCount++
    }

    fun build(tensorCount: Long = 0L, declaredKvCount: Long = kvCount.toLong()): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("GGUF".toByteArray(Charsets.US_ASCII))
        out.writeU32Le(version)
        if (wide) {
            out.writeU64Le(tensorCount)
            out.writeU64Le(declaredKvCount)
        } else {
            out.writeU32Le(tensorCount.toInt())
            out.writeU32Le(declaredKvCount.toInt())
        }
        out.write(body.toByteArray())
        return out.toByteArray()
    }
}

private fun ByteArrayOutputStream.writeU16Le(value: Int) {
    write(value and 0xFF)
    write((value ushr 8) and 0xFF)
}

private fun ByteArrayOutputStream.writeU32Le(value: Int) {
    write(value and 0xFF)
    write((value ushr 8) and 0xFF)
    write((value ushr 16) and 0xFF)
    write((value ushr 24) and 0xFF)
}

private fun ByteArrayOutputStream.writeU64Le(value: Long) {
    for (i in 0 until 8) write(((value ushr (8 * i)) and 0xFFL).toInt())
}

private fun ByteArrayOutputStream.writeGgufString(value: String, wide: Boolean) {
    val bytes = value.toByteArray(Charsets.UTF_8)
    if (wide) writeU64Le(bytes.size.toLong()) else writeU32Le(bytes.size)
    write(bytes)
}
