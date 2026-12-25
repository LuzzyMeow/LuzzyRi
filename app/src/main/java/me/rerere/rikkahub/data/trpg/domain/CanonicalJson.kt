package me.rerere.rikkahub.data.trpg.domain

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.text.Normalizer

/** Stable JSON encoding for the closed TRPG domain values. */
object CanonicalJson {
    fun encode(value: Any?): String = buildString { appendValue(value) }

    fun bytes(value: Any?): ByteArray = encode(value).toByteArray(StandardCharsets.UTF_8)

    fun sha256(value: Any?): String = sha256(bytes(value))

    fun sha256Bytes(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    fun sha256(bytes: ByteArray): String = sha256Bytes(bytes).joinToString("") { "%02x".format(it) }

    fun sha256Bytes(value: Any?): ByteArray = sha256Bytes(bytes(value))

    fun domainHash(domain: String, value: Any?): String =
        sha256(domain.toByteArray(StandardCharsets.UTF_8) + byteArrayOf(0) + bytes(value))

    fun domainHashBytes(domain: String, value: Any?): ByteArray =
        sha256Bytes(domain.toByteArray(StandardCharsets.UTF_8) + byteArrayOf(0) + bytes(value))

    private fun StringBuilder.appendValue(value: Any?) {
        when (value) {
            null -> append("null")
            is CanonicalValue -> appendValue(value.canonicalValue())
            is String -> appendString(Normalizer.normalize(value, Normalizer.Form.NFC))
            is Boolean -> append(if (value) "true" else "false")
            is Byte, is Short, is Int, is Long -> append(value.toString())
            is Float, is Double -> error("Floating-point values are forbidden in canonical JSON")
            is Enum<*> -> appendString(value.name)
            is Map<*, *> -> {
                require(value.keys.all { it is String }) { "Canonical object keys must be strings" }
                val entries = value.entries.map { entry ->
                    val normalizedKey = Normalizer.normalize(entry.key as String, Normalizer.Form.NFC)
                    normalizedKey to entry.value
                }
                require(entries.map { it.first }.toSet().size == entries.size) { "Duplicate object key after NFC" }
                val sorted = entries.sortedWith { first, second -> compareCodePoints(first.first, second.first) }
                append('{')
                sorted.forEachIndexed { index, entry ->
                    if (index > 0) append(',')
                    appendString(entry.first)
                    append(':')
                    appendValue(entry.second)
                }
                append('}')
            }
            is Iterable<*> -> {
                append('[')
                value.forEachIndexed { index, item ->
                    if (index > 0) append(',')
                    appendValue(item)
                }
                append(']')
            }
            is Array<*> -> appendValue(value.asList())
            else -> error("Unsupported canonical JSON value")
        }
    }

    private fun StringBuilder.appendString(value: String) {
        append('"')
        value.forEach { char ->
            when (char) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000c' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (char.code < 0x20) append("\\u%04x".format(char.code)) else append(char)
            }
        }
        append('"')
    }

    private fun compareCodePoints(first: String, second: String): Int {
        var left = 0
        var right = 0
        while (left < first.length && right < second.length) {
            val leftCodePoint = first.codePointAt(left)
            val rightCodePoint = second.codePointAt(right)
            if (leftCodePoint != rightCodePoint) return leftCodePoint.compareTo(rightCodePoint)
            left += Character.charCount(leftCodePoint)
            right += Character.charCount(rightCodePoint)
        }
        return (first.length - left).compareTo(second.length - right)
    }
}

interface CanonicalValue {
    fun canonicalValue(): Any?
}
