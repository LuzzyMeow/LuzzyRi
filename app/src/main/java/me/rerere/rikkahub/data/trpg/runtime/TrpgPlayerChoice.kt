package me.rerere.rikkahub.data.trpg.runtime

import me.rerere.rikkahub.data.trpg.domain.CheckDefV1
import me.rerere.rikkahub.data.trpg.rules.PublicOption
import java.text.Normalizer

internal fun PublicOption.selectionJson(): String =
    TrpgJson.encode(mapOf("optionId" to optionId, "actionId" to actionId))

internal fun List<PublicOption>.matchPlayerInput(text: String): PublicOption? {
    val input = Normalizer.normalize(text.trim(), Normalizer.Form.NFC)
    return singleOrNull { option ->
        option.isAvailable && (
            Normalizer.normalize(option.label.trim(), Normalizer.Form.NFC).equals(input, ignoreCase = true) ||
                option.optionId.equals(input, ignoreCase = true)
            )
    }
}

/** Only the selected public option and its pinned check can enter the planning protocol. */
data class TrpgPlayerChoice(val option: PublicOption, val check: CheckDefV1?) {
    fun planningOptionsJson(turnId: String): String = TrpgJson.encode(
        listOf(
            mapOf(
                "optionRef" to option.optionId,
                "actionId" to option.actionId,
                "label" to option.label,
                "needsCheck" to option.needsCheck,
                "checkDefId" to check?.checkDefId,
                "checkRef" to check?.let { TrpgToolSchema.checkRef(turnId, it.checkDefId) },
                "targetId" to check?.targetId,
            ),
        ),
    )

    fun requireMatches(call: TrpgValidatedToolCall, turnId: String) {
        when (call) {
            is TrpgValidatedToolCall.Read -> Unit
            is TrpgValidatedToolCall.Propose -> {
                if (call.optionRef != option.optionId) throw TrpgRuntimeException("PROPOSAL_MISMATCH")
            }
            is TrpgValidatedToolCall.Check -> {
                if (check == null || check.checkDefId != call.checkDefId) throw TrpgRuntimeException("CHECK_UNEXPECTED")
                if (call.targetId != null && call.targetId != check.targetId) throw TrpgRuntimeException("TARGET_MISMATCH")
                if (call.checkRef != TrpgToolSchema.checkRef(turnId, check.checkDefId)) {
                    throw TrpgRuntimeException("CHECK_REF_INVALID")
                }
            }
        }
    }
}
