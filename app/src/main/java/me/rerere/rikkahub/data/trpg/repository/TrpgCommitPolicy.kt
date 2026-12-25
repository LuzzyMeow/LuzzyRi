package me.rerere.rikkahub.data.trpg.repository

import me.rerere.rikkahub.data.trpg.runtime.TrpgJson
import me.rerere.rikkahub.data.trpg.runtime.TrpgRuntimeLimits
import java.nio.charset.StandardCharsets

data class TrpgPatchDecision(
    val canonicalPatch: String?,
    val patchBytes: Int,
    val overPatchLimit: Boolean,
)

object TrpgCommitPolicy {
    fun decidePatch(patchJson: String?): TrpgPatchDecision {
        val canonical = patchJson?.takeIf(String::isNotBlank)?.let { TrpgJson.canonicalize(it) }
        val bytes = canonical?.toByteArray(StandardCharsets.UTF_8)?.size ?: 0
        val overLimit = canonical != null && bytes > TrpgRuntimeLimits.MAX_PATCH_BYTES
        return TrpgPatchDecision(
            canonicalPatch = if (overLimit) null else canonical,
            patchBytes = bytes,
            overPatchLimit = overLimit,
        )
    }

    fun shouldSnapshot(sequence: Int, decision: TrpgPatchDecision): Boolean =
        decision.overPatchLimit ||
            decision.canonicalPatch == null ||
            sequence % TrpgRuntimeLimits.CHECKPOINT_INTERVAL == 0
}
