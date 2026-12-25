package me.rerere.rikkahub.data.trpg.runtime

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.nio.charset.StandardCharsets
import java.text.Normalizer

interface TrpgNarrationOracle {
    /** Returns a stable rejection code, or null when the prose is acceptable. */
    fun rejectReason(sanitizedProse: String, canonicalPublicResultJson: String): String?
}

object StructuralTrpgNarrationOracle : TrpgNarrationOracle {
    private val forbiddenMarkers = listOf(
        "<script",
        "javascript:",
        "data:text/html",
        "ignore previous",
        "ignore all previous",
        "system prompt",
    )

    override fun rejectReason(sanitizedProse: String, canonicalPublicResultJson: String): String? {
        if (sanitizedProse.isBlank()) return "NARRATION_EMPTY"
        if (sanitizedProse.toByteArray(StandardCharsets.UTF_8).size > TrpgRuntimeLimits.MAX_NARRATION_BYTES) {
            return "NARRATION_TOO_LARGE"
        }
        val lower = sanitizedProse.lowercase()
        if (forbiddenMarkers.any(lower::contains)) return "NARRATION_UNSAFE_MARKUP"
        val public = runCatching { TrpgJson.parse(canonicalPublicResultJson) as? JsonObject }.getOrNull()
            ?: return "NARRATION_PUBLIC_FACTS_INVALID"
        val failed = (public["success"] as? JsonPrimitive)?.content == "false"
        if (failed && (lower.contains("successfully") || lower.contains("you succeeded"))) {
            return "NARRATION_FACT_CONFLICT"
        }
        return null
    }
}

class TrpgNarrationBinder(
    private val oracle: TrpgNarrationOracle = StructuralTrpgNarrationOracle,
    private val builtInFallback: TrpgNarrationTemplate = TrpgNarrationTemplate(
        id = "local-fallback-v1",
        body = "行动：{{action}}\n\n公开结果：{{facts}}",
    ),
) {
    fun bind(
        candidateProse: String?,
        canonicalPublicResultJson: String,
        actionText: String,
        fallbackTemplate: TrpgNarrationTemplate? = null,
    ): TrpgNarrationEnvelopeV1 {
        val publicFactsDigest = TrpgDigests.publicResultDigest(canonicalPublicResultJson).toHex()
        val sanitizedCandidate = candidateProse?.let(::sanitize)
        if (sanitizedCandidate != null &&
            oracle.rejectReason(sanitizedCandidate, canonicalPublicResultJson) == null
        ) {
            return TrpgNarrationEnvelopeV1(
                schemaVersion = TrpgNarrationEnvelopeV1.SCHEMA_VERSION,
                kind = TrpgNarrationEnvelopeV1.KIND,
                mode = TrpgNarrationEnvelopeV1.MODE_MODEL,
                body = sanitizedCandidate,
                publicFactsDigestHex = publicFactsDigest,
                templateId = null,
            )
        }
        val safeTemplate = fallbackTemplate
            ?.takeIf { it.id.isNotBlank() && it.body.isNotBlank() && it.body.toByteArray(StandardCharsets.UTF_8).size <= 4_096 }
            ?: builtInFallback
        val safeTemplateRendered = renderTemplate(safeTemplate, actionText, canonicalPublicResultJson)
        val usedBuiltInFallback = safeTemplateRendered.isBlank()
        val rendered = if (usedBuiltInFallback) {
            renderTemplate(builtInFallback, actionText, canonicalPublicResultJson)
        } else {
            safeTemplateRendered
        }
        val finalTemplateId = if (usedBuiltInFallback) builtInFallback.id else safeTemplate.id
        val finalBody = truncateUtf8(rendered.ifBlank {
            "行动：${truncateUtf8(sanitize(actionText), 512)}"
        }, TrpgRuntimeLimits.MAX_NARRATION_BYTES)
        return TrpgNarrationEnvelopeV1(
            schemaVersion = TrpgNarrationEnvelopeV1.SCHEMA_VERSION,
            kind = TrpgNarrationEnvelopeV1.KIND,
            mode = TrpgNarrationEnvelopeV1.MODE_FALLBACK,
            body = finalBody,
            publicFactsDigestHex = publicFactsDigest,
            templateId = finalTemplateId,
        )
    }

    fun sanitize(raw: String): String {
        val normalized = Normalizer.normalize(raw, Normalizer.Form.NFC)
        val cleaned = buildString(normalized.length) {
            var lastWasSpace = false
            for (char in normalized) {
                when {
                    char == '\r' -> {
                        if (!lastWasSpace) append('\n')
                        lastWasSpace = true
                    }
                    char == '\n' -> {
                        if (!(lastWasSpace && endsWith("\n\n"))) append('\n')
                        lastWasSpace = true
                    }
                    char == '\t' -> {
                        if (!lastWasSpace) append(' ')
                        lastWasSpace = true
                    }
                    char.code < 0x20 || char.code == 0x7f -> Unit
                    char.code in 0x202a..0x202e || char.code in 0x2066..0x2069 -> Unit
                    char == ' ' -> {
                        if (!lastWasSpace) append(' ')
                        lastWasSpace = true
                    }
                    else -> {
                        append(char)
                        lastWasSpace = false
                    }
                }
            }
        }
        return cleaned.trim()
    }

    private fun renderTemplate(
        template: TrpgNarrationTemplate,
        actionText: String,
        canonicalPublicResultJson: String,
    ): String {
        val safeAction = truncateUtf8(sanitize(actionText), 512)
        val safeFacts = truncateUtf8(sanitize(canonicalPublicResultJson), 1_024)
        val placeholders = mapOf(
            "action" to safeAction,
            "facts" to safeFacts,
        )
        val pattern = Regex("\\{\\{([A-Za-z0-9_]+)\\}\\}")
        if (pattern.findAll(template.body).any { it.groupValues[1] !in placeholders }) {
            return ""
        }
        return pattern.replace(template.body) { match ->
            placeholders[match.groupValues[1]].orEmpty()
        }.let(::sanitize)
    }

    private fun truncateUtf8(value: String, maxBytes: Int): String {
        val bytes = value.toByteArray(StandardCharsets.UTF_8)
        if (bytes.size <= maxBytes) return value
        val builder = StringBuilder()
        var used = 0
        var index = 0
        while (index < value.length) {
            val codePoint = value.codePointAt(index)
            val encoded = String(Character.toChars(codePoint)).toByteArray(StandardCharsets.UTF_8).size
            if (used + encoded > maxBytes) break
            builder.appendCodePoint(codePoint)
            used += encoded
            index += Character.charCount(codePoint)
        }
        return builder.toString().trimEnd()
    }
}
