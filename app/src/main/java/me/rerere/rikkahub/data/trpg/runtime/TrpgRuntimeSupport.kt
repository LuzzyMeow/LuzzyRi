package me.rerere.rikkahub.data.trpg.runtime

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.text.Normalizer

/** Leak-free runtime failure. The message is always a stable machine code, never provider text. */
class TrpgRuntimeException(val code: String) : RuntimeException(code)

object TrpgRuntimeLimits {
    const val MAX_PHYSICAL_ATTEMPTS_PER_TURN = 8
    const val MAX_PHYSICAL_ATTEMPTS_PER_STEP = 2
    const val MAX_TOKEN_UNITS_PER_TURN = 32_768L
    const val MAX_STEPS_PER_TURN = 32
    const val MAX_PLANNING_STEPS = 3
    const val MAX_TOOL_SLOTS_PER_STEP = 3
    const val MAX_TOOL_SLOTS_PER_TURN = 6
    const val MAX_CHECKS_PER_TURN = 2
    const val MAX_STATE_JSON_BYTES = 65_536
    const val MAX_PATCH_BYTES = 8_192
    const val CHECKPOINT_INTERVAL = 32
    const val MAX_NARRATION_BYTES = 2_048
    const val MAX_TOOL_ARGS_BYTES = 2_048
    const val MAX_TOOL_RESULT_BYTES = 2_048
    const val MAX_TOOL_BATCH_RESULT_BYTES = 4_096
    const val MAX_SEALED_ENVELOPE_BYTES = 65_536
    const val MAX_PLANNING_TEXT_BYTES = 8_192
    const val MAX_PUBLIC_RESULT_BYTES = 65_536
    const val MAX_COMMITTED_PUBLIC_TURN_BYTES = 131_072
    const val MAX_ACTION_TEXT_BYTES = 4_096
    const val PLANNING_OUTPUT_TOKENS = 384
    const val NARRATION_OUTPUT_TOKENS = 768
    const val REASONING_RESERVE_TOKENS = 1_024
    const val SAFETY_RESERVE_TOKENS = 256
    const val FIRST_PHASE_CONTEXT_CAP = 16_384
    const val MIN_CONTEXT_WINDOW = 8_192
    const val LEASE_TTL_MS = 20_000L
    const val HEARTBEAT_INTERVAL_MS = 5_000L
}

object TrpgJson {
    private val parser = Json { isLenient = false }
    private val integerPattern = Regex("-?(0|[1-9][0-9]*)")

    fun parse(text: String): JsonElement = try {
        parser.parseToJsonElement(text)
    } catch (_: SerializationException) {
        throw TrpgRuntimeException("JSON_INVALID")
    } catch (_: IllegalArgumentException) {
        throw TrpgRuntimeException("JSON_INVALID")
    }

    fun canonicalize(text: String): String = encode(parse(text))

    fun encode(value: Any?): String = buildString { appendCanonical(this, value, 0) }

    fun bytes(value: Any?): ByteArray = encode(value).toByteArray(StandardCharsets.UTF_8)

    fun canonicalBytes(text: String): ByteArray = canonicalize(text).toByteArray(StandardCharsets.UTF_8)

    fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    fun sha256Hex(bytes: ByteArray): String = sha256(bytes).toHex()

    private fun appendCanonical(out: StringBuilder, value: Any?, depth: Int) {
        if (depth > 64) throw TrpgRuntimeException("JSON_DEPTH_LIMIT")
        when (value) {
            null -> out.append("null")
            is JsonElement -> appendElement(out, value, depth)
            is String -> appendString(out, value)
            is Boolean -> out.append(if (value) "true" else "false")
            is Byte, is Short, is Int, is Long -> out.append(value.toString())
            is Float, is Double -> throw TrpgRuntimeException("CANONICAL_JSON_FLOAT")
            is Map<*, *> -> appendMap(out, value, depth)
            is Iterable<*> -> appendArray(out, value.toList(), depth)
            is Array<*> -> appendArray(out, value.asList(), depth)
            else -> throw TrpgRuntimeException("CANONICAL_JSON_UNSUPPORTED")
        }
    }

    private fun appendElement(out: StringBuilder, element: JsonElement, depth: Int) {
        when (element) {
            JsonNull -> out.append("null")
            is JsonPrimitive -> {
                if (element.isString) {
                    appendString(out, element.content)
                } else {
                    val raw = element.content
                    when {
                        raw == "true" || raw == "false" || raw == "null" -> out.append(raw)
                        integerPattern.matches(raw) -> out.append(raw)
                        else -> throw TrpgRuntimeException("CANONICAL_JSON_FLOAT")
                    }
                }
            }
            is JsonObject -> appendMap(out, element, depth)
            is JsonArray -> appendArray(out, element, depth)
        }
    }

    private fun appendMap(out: StringBuilder, raw: Map<*, *>, depth: Int) {
        val normalized = linkedMapOf<String, Any?>()
        raw.forEach { (key, value) ->
            if (key !is String) throw TrpgRuntimeException("CANONICAL_JSON_KEY_TYPE")
            val normalizedKey = normalizeString(key)
            if (normalized.containsKey(normalizedKey)) throw TrpgRuntimeException("CANONICAL_JSON_KEY_COLLISION")
            normalized[normalizedKey] = value
        }
        val keys = normalized.keys.sortedWith(::compareCodePoints)
        out.append('{')
        keys.forEachIndexed { index, key ->
            if (index > 0) out.append(',')
            appendString(out, key)
            out.append(':')
            appendCanonical(out, normalized.getValue(key), depth + 1)
        }
        out.append('}')
    }

    private fun appendArray(out: StringBuilder, items: Iterable<*>, depth: Int) {
        out.append('[')
        var first = true
        items.forEach { item ->
            if (!first) out.append(',')
            first = false
            appendCanonical(out, item, depth + 1)
        }
        out.append(']')
    }

    private fun appendString(out: StringBuilder, value: String) {
        val normalized = normalizeString(value)
        out.append('"')
        var index = 0
        while (index < normalized.length) {
            val char = normalized[index]
            when (char) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\b' -> out.append("\\b")
                '\u000c' -> out.append("\\f")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> if (char.code < 0x20) out.append("\\u%04x".format(char.code)) else out.append(char)
            }
            index += 1
        }
        out.append('"')
    }

    private fun normalizeString(value: String): String {
        validateUtf16(value)
        return Normalizer.normalize(value, Normalizer.Form.NFC)
    }

    private fun validateUtf16(value: String) {
        var index = 0
        while (index < value.length) {
            val char = value[index]
            if (Character.isHighSurrogate(char)) {
                if (index + 1 >= value.length || !Character.isLowSurrogate(value[index + 1])) {
                    throw TrpgRuntimeException("JSON_STRING_INVALID")
                }
                index += 2
            } else if (Character.isLowSurrogate(char)) {
                throw TrpgRuntimeException("JSON_STRING_INVALID")
            } else {
                index += 1
            }
        }
    }

    private fun compareCodePoints(left: String, right: String): Int {
        var leftIndex = 0
        var rightIndex = 0
        while (leftIndex < left.length && rightIndex < right.length) {
            val leftCodePoint = left.codePointAt(leftIndex)
            val rightCodePoint = right.codePointAt(rightIndex)
            if (leftCodePoint != rightCodePoint) return leftCodePoint.compareTo(rightCodePoint)
            leftIndex += Character.charCount(leftCodePoint)
            rightIndex += Character.charCount(rightCodePoint)
        }
        return (left.length - leftIndex).compareTo(right.length - rightIndex)
    }
}

object TrpgDigests {
    private const val STATE_DOMAIN = "LZY/TRPG/STATE/v1\u0000"
    private const val INTENT_DOMAIN = "LZY/TRPG/INTENT/v1\u0000"
    private const val ROUTE_DOMAIN = "LZY/TRPG/ROUTE/v1\u0000"
    private const val MANIFEST_DOMAIN = "LZY/TRPG/MANIFEST/v1\u0000"
    private const val ENVELOPE_DOMAIN = "LZY/TRPG/ENVELOPE/v1\u0000"
    private const val PUBLIC_DOMAIN = "LZY/TRPG/PUBLIC/v1\u0000"
    private const val NARRATION_DOMAIN = "LZY/TRPG/NARRATION/v1\u0000"
    private const val FORK_DOMAIN = "LZY/TRPG/FORK/v1\u0000"

    fun stateHash(stateJson: String): ByteArray = domainHash(STATE_DOMAIN, TrpgJson.canonicalBytes(stateJson))

    fun intentDigest(
        saveId: String,
        actionId: String,
        observedHeadSeq: Int,
        baseHashHex: String,
        text: String,
        selectionJson: String?,
    ): ByteArray {
        val value: Any? = mapOf(
            "saveId" to saveId,
            "actionId" to actionId,
            "observedHeadSeq" to observedHeadSeq,
            "baseHashHex" to baseHashHex,
            "schemaVersion" to 1,
            "kind" to "action-intent",
            "selection" to selectionJson?.let(TrpgJson::parse),
            "text" to text,
        )
        return domainHash(INTENT_DOMAIN, TrpgJson.bytes(value))
    }

    fun routeHash(canonicalRouteJson: String): ByteArray =
        domainHash(ROUTE_DOMAIN, canonicalRouteJson.toByteArray(StandardCharsets.UTF_8))

    fun manifestHash(canonicalManifestJson: String): ByteArray =
        domainHash(MANIFEST_DOMAIN, canonicalManifestJson.toByteArray(StandardCharsets.UTF_8))

    fun envelopeHash(canonicalEnvelopeJson: String): ByteArray =
        domainHash(ENVELOPE_DOMAIN, canonicalEnvelopeJson.toByteArray(StandardCharsets.UTF_8))

    fun publicResultDigest(canonicalPublicResultJson: String): ByteArray =
        domainHash(PUBLIC_DOMAIN, canonicalPublicResultJson.toByteArray(StandardCharsets.UTF_8))

    fun narrationDigest(canonicalNarrationJson: String): ByteArray =
        domainHash(NARRATION_DOMAIN, canonicalNarrationJson.toByteArray(StandardCharsets.UTF_8))

    fun forkInputHash(parentSaveId: String, forkFromSeq: Int, forkOpId: String): ByteArray =
        domainHash(
            FORK_DOMAIN,
            TrpgJson.bytes(
                mapOf(
                    "parentSaveId" to parentSaveId,
                    "forkFromSeq" to forkFromSeq,
                    "forkOpId" to forkOpId,
                    "schemaVersion" to 1,
                    "kind" to "fork-input",
                )
            ),
        )

    private fun domainHash(domain: String, bytes: ByteArray): ByteArray =
        TrpgJson.sha256(domain.toByteArray(StandardCharsets.UTF_8) + bytes)
}

fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

fun String.hexToBytesOrNull(): ByteArray? {
    if (length % 2 != 0 || !all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
    return ByteArray(length / 2) { index ->
        substring(index * 2, index * 2 + 2).toInt(16).toByte()
    }
}

interface TrpgTimeSource {
    fun nowEpochMs(): Long
    fun nowMonoMs(): Long
}

object SystemTrpgTimeSource : TrpgTimeSource {
    override fun nowEpochMs(): Long = System.currentTimeMillis()
    override fun nowMonoMs(): Long = System.nanoTime() / 1_000_000L
}
