package me.rerere.rikkahub.data.trpg.runtime

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.provider.trpg.TrpgToolDefinitionV1
import me.rerere.rikkahub.data.db.entity.TrpgSaveEntity
import me.rerere.rikkahub.data.db.entity.TrpgTurnEntity
import java.nio.charset.StandardCharsets

private val strictRuntimeJson = Json {
    ignoreUnknownKeys = false
    isLenient = false
}

@Serializable
data class TrpgRequestManifestV1(
    val schemaVersion: Int,
    val kind: String,
    val turnId: String,
    val stepNumber: Int,
    val purpose: String,
    val actionId: String,
    val actionDigestHex: String,
    val baseSeq: Int,
    val baseHashHex: String,
    val storyCardId: String,
    val storyRevision: Int,
    val storyDefinitionHashHex: String,
    val pcId: String,
    val pcRevision: Int,
    val projectionHashHex: String,
    val messageDigests: List<String>,
    val toolResultDigests: List<String>,
    val memoryEpoch: Int,
    val routeHashHex: String,
    val providerId: String,
    val apiModelId: String,
    val protocolVersion: String,
    val builderVersion: Int,
    val serializerVersion: Int,
    val maxOutputTokens: Int,
    val temperaturePermille: Int?,
    val topPPermille: Int?,
    val wireBytesHashHex: String,
    val messageCount: Int,
    val toolNames: List<String>,
    val publicResultDigestHex: String? = null,
) {
    fun canonicalMap(): Map<String, Any?> = mapOf(
        "schemaVersion" to schemaVersion,
        "kind" to kind,
        "turnId" to turnId,
        "stepNumber" to stepNumber,
        "purpose" to purpose,
        "actionId" to actionId,
        "actionDigestHex" to actionDigestHex,
        "baseSeq" to baseSeq,
        "baseHashHex" to baseHashHex,
        "storyCardId" to storyCardId,
        "storyRevision" to storyRevision,
        "storyDefinitionHashHex" to storyDefinitionHashHex,
        "pcId" to pcId,
        "pcRevision" to pcRevision,
        "projectionHashHex" to projectionHashHex,
        "messageDigests" to messageDigests,
        "toolResultDigests" to toolResultDigests,
        "memoryEpoch" to memoryEpoch,
        "routeHashHex" to routeHashHex,
        "providerId" to providerId,
        "apiModelId" to apiModelId,
        "protocolVersion" to protocolVersion,
        "builderVersion" to builderVersion,
        "serializerVersion" to serializerVersion,
        "maxOutputTokens" to maxOutputTokens,
        "temperaturePermille" to temperaturePermille,
        "topPPermille" to topPPermille,
        "wireBytesHashHex" to wireBytesHashHex,
        "messageCount" to messageCount,
        "toolNames" to toolNames,
    ) + (publicResultDigestHex?.let { mapOf("publicResultDigestHex" to it) } ?: emptyMap())

    fun canonicalJson(): String = TrpgJson.encode(canonicalMap())

    fun manifestHash(): ByteArray = TrpgDigests.manifestHash(canonicalJson())

    companion object {
        const val SCHEMA_VERSION = 1
        const val KIND = "request-manifest"
        const val PURPOSE_PLAN = "PLAN"
        const val PURPOSE_NARRATE = "NARRATE"
        val json: Json = strictRuntimeJson

        fun decode(text: String): TrpgRequestManifestV1 = try {
            json.decodeFromString(text)
        } catch (_: Exception) {
            throw TrpgRuntimeException("MANIFEST_INVALID")
        }
    }
}

@Serializable
data class TrpgSealedToolCallV1(
    val slot: Int,
    val id: String,
    val name: String,
    val argumentsJson: String,
    val argumentsDigestHex: String,
) {
    fun canonicalMap(): Map<String, Any?> = mapOf(
        "slot" to slot,
        "id" to id,
        "name" to name,
        "argumentsJson" to argumentsJson,
        "argumentsDigestHex" to argumentsDigestHex,
    )
}

@Serializable
data class TrpgSealedUsageV1(
    val promptTokens: Int,
    val completionTokens: Int,
    val totalTokens: Int,
) {
    fun canonicalMap(): Map<String, Any?> = mapOf(
        "promptTokens" to promptTokens,
        "completionTokens" to completionTokens,
        "totalTokens" to totalTokens,
    )
}

@Serializable
data class TrpgSealedStepEnvelopeV1(
    val schemaVersion: Int,
    val kind: String,
    val turnId: String,
    val stepNumber: Int,
    val responseId: String,
    val finishReason: String,
    val text: String,
    val toolCalls: List<TrpgSealedToolCallV1>,
    val usage: TrpgSealedUsageV1?,
    val terminalSeen: Boolean,
) {
    fun canonicalMap(): Map<String, Any?> = mapOf(
        "schemaVersion" to schemaVersion,
        "kind" to kind,
        "turnId" to turnId,
        "stepNumber" to stepNumber,
        "responseId" to responseId,
        "finishReason" to finishReason,
        "text" to text,
        "toolCalls" to toolCalls.map(TrpgSealedToolCallV1::canonicalMap),
        "usage" to usage?.canonicalMap(),
        "terminalSeen" to terminalSeen,
    )

    fun canonicalJson(): String = TrpgJson.encode(canonicalMap())

    fun envelopeHash(): ByteArray = TrpgDigests.envelopeHash(canonicalJson())

    companion object {
        const val SCHEMA_VERSION = 1
        const val KIND = "sealed-step-envelope"
        val json: Json = strictRuntimeJson

        fun decode(text: String): TrpgSealedStepEnvelopeV1 = try {
            json.decodeFromString(text)
        } catch (_: Exception) {
            throw TrpgRuntimeException("SEALED_ENVELOPE_INVALID")
        }
    }
}

@Serializable
data class TrpgNarrationEnvelopeV1(
    val schemaVersion: Int,
    val kind: String,
    val mode: String,
    val body: String,
    val publicFactsDigestHex: String,
    val templateId: String?,
) {
    fun canonicalMap(): Map<String, Any?> = mapOf(
        "schemaVersion" to schemaVersion,
        "kind" to kind,
        "mode" to mode,
        "body" to body,
        "publicFactsDigestHex" to publicFactsDigestHex,
        "templateId" to templateId,
    )

    fun canonicalJson(): String = TrpgJson.encode(canonicalMap())

    companion object {
        const val SCHEMA_VERSION = 1
        const val KIND = "narration-envelope"
        const val MODE_MODEL = "MODEL"
        const val MODE_FALLBACK = "FALLBACK"
        val json: Json = strictRuntimeJson

        fun decode(text: String): TrpgNarrationEnvelopeV1 = try {
            json.decodeFromString(text)
        } catch (_: Exception) {
            throw TrpgRuntimeException("NARRATION_ENVELOPE_INVALID")
        }
    }
}

data class TrpgNarrationTemplate(
    val id: String,
    val body: String,
)

data class TrpgCommittedPublicTurnV1(
    val schemaVersion: Int,
    val kind: String,
    val publicResult: JsonElement,
    val publicResultDigestHex: String,
    val narration: TrpgNarrationEnvelopeV1,
    val narrationDigestHex: String,
) {
    fun canonicalMap(): Map<String, Any?> = mapOf(
        "schemaVersion" to schemaVersion,
        "kind" to kind,
        "publicResult" to publicResult,
        "publicResultDigestHex" to publicResultDigestHex,
        "narration" to narration.canonicalMap(),
        "narrationDigestHex" to narrationDigestHex,
    )

    fun canonicalJson(): String = TrpgJson.encode(canonicalMap())

    companion object {
        const val SCHEMA_VERSION = 1
        const val KIND = "committed-public-turn"
    }
}

data class TrpgWorldPlanV1(
    val schemaVersion: Int = 1,
    val kind: String = "world-plan",
    val baseSeq: Int,
    val baseHashHex: String,
    val resolvedAction: String,
    val orderedEffects: List<String>,
    val rollRefs: List<String>,
    val processedEvents: List<String>,
    val chapterTransitions: List<String>,
    val ending: String?,
    val afterStateJson: String,
    val statePatchJson: String?,
    val publicResultJson: String,
)

data class TrpgSealedStepView(
    val stepNumber: Int,
    val purpose: String,
    val envelope: TrpgSealedStepEnvelopeV1,
)

data class TrpgToolReceiptView(
    val stepNumber: Int,
    val ordinal: Int,
    val callKey: String,
    val toolName: String,
    val validatedArgsJson: String,
    val status: String,
    val resultJson: String?,
    val resultDigestHex: String?,
)

data class TrpgReduceInput(
    val save: TrpgSaveEntity,
    val turn: TrpgTurnEntity,
    val actionText: String,
    val selectionJson: String?,
    val baseStateJson: String,
    val baseSeq: Int,
    val baseHashHex: String,
    val planningSteps: List<TrpgSealedStepView>,
    val toolReceipts: List<TrpgToolReceiptView>,
)

data class TrpgToolCallContext(
    val saveId: String,
    val turnId: String,
    val stepNumber: Int,
    val ordinal: Int,
    val callKey: String,
    val runEpoch: Int,
    val baseSeq: Int,
    val baseHashHex: String,
    val actionText: String,
    val publicStateJson: String,
    val selectionJson: String? = null,
)

data class TrpgToolResult(
    val ok: Boolean,
    val payload: Map<String, Any?>,
) {
    fun canonicalJson(): String = TrpgJson.encode(payload)
}

interface TrpgToolHost {
    suspend fun read(call: TrpgValidatedToolCall.Read, context: TrpgToolCallContext): TrpgToolResult
    suspend fun propose(call: TrpgValidatedToolCall.Propose, context: TrpgToolCallContext): TrpgToolResult
    suspend fun check(call: TrpgValidatedToolCall.Check, context: TrpgToolCallContext): TrpgToolResult
}

sealed interface TrpgValidatedToolCall {
    val toolName: String
    val canonicalArgsJson: String

    data class Read(
        val section: String,
        override val canonicalArgsJson: String,
    ) : TrpgValidatedToolCall {
        override val toolName: String = TrpgValidatedToolCall.TOOL_READ
    }

    data class Propose(
        val optionRef: String,
        val text: String?,
        override val canonicalArgsJson: String,
    ) : TrpgValidatedToolCall {
        override val toolName: String = TrpgValidatedToolCall.TOOL_PROPOSE
    }

    data class Check(
        val checkRef: String,
        val checkDefId: String,
        val targetId: String?,
        override val canonicalArgsJson: String,
    ) : TrpgValidatedToolCall {
        override val toolName: String = TrpgValidatedToolCall.TOOL_CHECK
    }

    companion object {
        const val TOOL_READ = "trpg_read"
        const val TOOL_PROPOSE = "trpg_propose"
        const val TOOL_CHECK = "trpg_check"
        val ALLOWED_NAMES = setOf(TOOL_READ, TOOL_PROPOSE, TOOL_CHECK)
    }
}

object TrpgToolSchema {
    val definitions: List<TrpgToolDefinitionV1> = listOf(
        TrpgToolDefinitionV1(
            name = TrpgValidatedToolCall.TOOL_READ,
            description = "Read one bounded public section of the current TRPG save.",
            parameters = buildJsonObject {
                put("type", "object")
                put("additionalProperties", false)
                put("required", buildJsonArray { add(JsonPrimitive("section")) })
                put("properties", buildJsonObject {
                    put("section", buildJsonObject {
                        put("type", "string")
                        put("enum", buildJsonArray {
                            add(JsonPrimitive("SCENE"))
                            add(JsonPrimitive("AVAILABLE_ACTIONS"))
                            add(JsonPrimitive("PENDING_CHECKS"))
                        })
                    })
                })
            },
        ),
        TrpgToolDefinitionV1(
            name = TrpgValidatedToolCall.TOOL_PROPOSE,
            description = "Propose one publicly available option for the current action. Never include effects or deltas.",
            parameters = buildJsonObject {
                put("type", "object")
                put("additionalProperties", false)
                put("required", buildJsonArray { add(JsonPrimitive("optionRef")) })
                put("properties", buildJsonObject {
                    put("optionRef", buildJsonObject {
                        put("type", "string")
                        put("maxLength", 80)
                    })
                    put("text", buildJsonObject {
                        put("type", buildJsonArray {
                            add(JsonPrimitive("string"))
                            add(JsonPrimitive("null"))
                        })
                        put("maxLength", 1024)
                    })
                })
            },
        ),
        TrpgToolDefinitionV1(
            name = TrpgValidatedToolCall.TOOL_CHECK,
            description = "Request one locally sealed check for the current turn.",
            parameters = buildJsonObject {
                put("type", "object")
                put("additionalProperties", false)
                put("required", buildJsonArray {
                    add(JsonPrimitive("checkRef"))
                    add(JsonPrimitive("checkDefId"))
                })
                put("properties", buildJsonObject {
                    put("checkRef", buildJsonObject {
                        put("type", "string")
                        put("maxLength", 80)
                        put("description", "Copy checkRef exactly from the AvailableOptions entry for this checkDefId.")
                    })
                    put("checkDefId", buildJsonObject {
                        put("type", "string")
                        put("maxLength", 80)
                        put("description", "Copy checkDefId exactly from the AvailableOptions entry.")
                    })
                    put("targetId", buildJsonObject {
                        put("type", buildJsonArray {
                            add(JsonPrimitive("string"))
                            add(JsonPrimitive("null"))
                        })
                        put("maxLength", 80)
                    })
                })
            },
        ),
    )

    fun validate(toolName: String, argsJson: String): TrpgValidatedToolCall {
        val argsBytes = argsJson.toByteArray(StandardCharsets.UTF_8)
        if (argsBytes.size > TrpgRuntimeLimits.MAX_TOOL_ARGS_BYTES) {
            throw TrpgRuntimeException("INVALID_ARGS")
        }
        val raw = TrpgJson.parse(argsJson) as? JsonObject ?: throw TrpgRuntimeException("INVALID_ARGS")
        val canonicalObject: Map<String, Any?> = when (toolName) {
            TrpgValidatedToolCall.TOOL_READ -> {
                rejectUnknownKeys(raw, setOf("section"))
                val section = requiredString(raw, "section")
                if (section !in setOf("SCENE", "AVAILABLE_ACTIONS", "PENDING_CHECKS")) {
                    throw TrpgRuntimeException("INVALID_ARGS")
                }
                mapOf("section" to section)
            }
            TrpgValidatedToolCall.TOOL_PROPOSE -> {
                rejectUnknownKeys(raw, setOf("optionRef", "text"))
                val optionRef = requireRef(requiredString(raw, "optionRef"))
                val text = optionalString(raw, "text")?.also {
                    if (it.toByteArray(StandardCharsets.UTF_8).size > 1024) {
                        throw TrpgRuntimeException("INVALID_ARGS")
                    }
                }?.let(::normalizePlainText)
                mapOf("optionRef" to optionRef, "text" to text)
            }
            TrpgValidatedToolCall.TOOL_CHECK -> {
                rejectUnknownKeys(raw, setOf("checkRef", "checkDefId", "targetId"))
                val checkRef = requireRef(requiredString(raw, "checkRef"))
                val checkDefId = requireRef(requiredString(raw, "checkDefId"))
                val targetId = optionalString(raw, "targetId")?.let(::requireRef)
                mapOf("checkRef" to checkRef, "checkDefId" to checkDefId, "targetId" to targetId)
            }
            else -> throw TrpgRuntimeException("UNKNOWN_TOOL")
        }
        val canonical = TrpgJson.encode(canonicalObject)
        if (canonical.toByteArray(StandardCharsets.UTF_8).size > TrpgRuntimeLimits.MAX_TOOL_ARGS_BYTES) {
            throw TrpgRuntimeException("INVALID_ARGS")
        }
        return when (toolName) {
            TrpgValidatedToolCall.TOOL_READ -> TrpgValidatedToolCall.Read(
                section = (canonicalObject.getValue("section") as String),
                canonicalArgsJson = canonical,
            )
            TrpgValidatedToolCall.TOOL_PROPOSE -> TrpgValidatedToolCall.Propose(
                optionRef = (canonicalObject.getValue("optionRef") as String),
                text = canonicalObject.getValue("text") as String?,
                canonicalArgsJson = canonical,
            )
            else -> TrpgValidatedToolCall.Check(
                checkRef = (canonicalObject.getValue("checkRef") as String),
                checkDefId = (canonicalObject.getValue("checkDefId") as String),
                targetId = canonicalObject.getValue("targetId") as String?,
                canonicalArgsJson = canonical,
            )
        }
    }

    fun callKey(turnId: String, stepNumber: Int, ordinal: Int, call: TrpgValidatedToolCall): String {
        val normalizedArgs = TrpgJson.parse(call.canonicalArgsJson)
        val canonicalInput: Any = listOf(
            "trpg-call-v1",
            turnId,
            stepNumber,
            ordinal,
            call.toolName,
            normalizedArgs,
        )
        return TrpgJson.sha256Hex(TrpgJson.bytes(canonicalInput))
    }

    fun checkRef(turnId: String, checkDefId: String): String {
        val digest = TrpgJson.sha256Hex(TrpgJson.encode(listOf("trpg-check-v1", turnId, checkDefId)).toByteArray(StandardCharsets.UTF_8))
        return "chk_" + digest.take(28)
    }

    fun canonicalizeArgs(argsJson: String): String = TrpgJson.canonicalize(argsJson)

    private fun rejectUnknownKeys(obj: JsonObject, allowed: Set<String>) {
        if (obj.keys.any { it !in allowed }) throw TrpgRuntimeException("INVALID_ARGS")
    }

    private fun requiredString(obj: JsonObject, key: String): String {
        val element = obj[key] ?: throw TrpgRuntimeException("INVALID_ARGS")
        val primitive = element as? JsonPrimitive ?: throw TrpgRuntimeException("INVALID_ARGS")
        if (!primitive.isString) throw TrpgRuntimeException("INVALID_ARGS")
        return primitive.content
    }

    private fun optionalString(obj: JsonObject, key: String): String? {
        val element = obj[key] ?: return null
        if (element is JsonPrimitive && element.content == "null" && !element.isString) return null
        val primitive = element as? JsonPrimitive ?: throw TrpgRuntimeException("INVALID_ARGS")
        if (!primitive.isString) throw TrpgRuntimeException("INVALID_ARGS")
        return primitive.content
    }

    private fun requireRef(value: String): String {
        val bytes = value.toByteArray(StandardCharsets.UTF_8)
        if (bytes.isEmpty() || bytes.size > 80 || value.any { it.code !in 0x21..0x7e }) {
            throw TrpgRuntimeException("INVALID_ARGS")
        }
        return value
    }

    private fun normalizePlainText(value: String): String = value
        .filter { it == '\n' || it == '\r' || it == '\t' || it.code >= 0x20 }
        .let { java.text.Normalizer.normalize(it, java.text.Normalizer.Form.NFC) }
        .trim()
}

data class TrpgMemoryFence(
    val saveId: String,
    val memoryEpoch: Int,
    val memoryMinSeq: Int,
    val clearedRows: Int,
)

data class TrpgRecoverySnapshot(
    val saveId: String,
    val activeTurn: TrpgTurnEntity?,
    val phase: String?,
    val failedStepNumbers: List<Int>,
    val unknownAttemptCount: Int,
)

sealed interface TrpgTurnOutcome {
    data class Committed(
        val saveId: String,
        val turnId: String,
        val commitSequence: Int,
        val stateHashHex: String,
        val publicTurnJson: String,
        val narration: TrpgNarrationEnvelopeV1,
    ) : TrpgTurnOutcome

    data class Failed(
        val saveId: String,
        val turnId: String,
        val phase: String,
        val errorCode: String,
        val sealedStepCount: Int,
    ) : TrpgTurnOutcome
}

data class TrpgSubmitActionRequest(
    val saveId: String,
    val actionId: String,
    val actionText: String,
    val selectionJson: String? = null,
    val route: TrpgResolvedRoute,
    val turnId: String? = null,
)

data class TrpgRunTurnRequest(
    val saveId: String,
    val turnId: String,
    val route: TrpgResolvedRoute,
    val runnerId: String,
)
