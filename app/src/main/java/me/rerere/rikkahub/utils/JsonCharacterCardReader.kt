package me.rerere.rikkahub.utils

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

object JsonCharacterCardReader {

    const val MAX_JSON_BYTES: Long = 4L * 1024 * 1024
    const val MAX_JSON_DEPTH: Int = 64

    private val KNOWN_SPECS = setOf("chara", "ccv3", "chara_card_v2", "chara_card_v3")

    private val lenient = Json { ignoreUnknownKeys = true; isLenient = true }

    enum class Error { TooLarge, InvalidJson, NotObject, TooDeep, MissingSpec, UnsupportedSpec }

    class ValidationException(
        val error: Error,
        val detail: String? = null,
    ) : Exception(error.name)

    fun readCardJson(bytes: ByteArray): String {
        if (bytes.size.toLong() > MAX_JSON_BYTES) throw ValidationException(Error.TooLarge)
        val text = bytes.toString(Charsets.UTF_8)
        val element = runCatching { lenient.parseToJsonElement(text) }.getOrElse {
            throw ValidationException(Error.InvalidJson, it.message)
        }
        if (element !is JsonObject) throw ValidationException(Error.NotObject)
        checkDepth(element, 0)
        validateSpec(element)
        return text
    }

    fun readCardJson(input: java.io.InputStream): String {
        val output = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(DEFAULT_READ_BUFFER_SIZE)
        var totalBytes = 0L
        while (true) {
            val read = input.read(chunk)
            if (read < 0) break
            if (read == 0) {
                val singleByte = input.read()
                if (singleByte < 0) break
                totalBytes += 1
                if (totalBytes > MAX_JSON_BYTES) throw ValidationException(Error.TooLarge)
                output.write(singleByte)
                continue
            }
            totalBytes += read
            if (totalBytes > MAX_JSON_BYTES) throw ValidationException(Error.TooLarge)
            output.write(chunk, 0, read)
        }
        return readCardJson(output.toByteArray())
    }

    private fun validateSpec(root: JsonObject) {
        val spec = (root["spec"] as? JsonPrimitive)?.content?.trim()?.lowercase()
            ?: throw ValidationException(Error.MissingSpec)
        if (spec !in KNOWN_SPECS) throw ValidationException(Error.UnsupportedSpec, spec)
    }

    private fun checkDepth(element: JsonElement, depth: Int) {
        if (depth > MAX_JSON_DEPTH) throw ValidationException(Error.TooDeep)
        when (element) {
            is JsonObject -> element.values.forEach { checkDepth(it, depth + 1) }
            is JsonArray -> element.forEach { checkDepth(it, depth + 1) }
            is JsonPrimitive, is JsonNull -> Unit
        }
    }

    private const val DEFAULT_READ_BUFFER_SIZE = 8 * 1024
}
