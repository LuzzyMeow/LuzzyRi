package me.rerere.rikkahub.data.trpg.runtime

import me.rerere.ai.provider.trpg.TrpgChatPort
import me.rerere.ai.provider.trpg.TrpgRouteSnapshotV1
import me.rerere.ai.provider.trpg.TrpgWireMessageV1
import org.junit.Assert.assertTrue
import org.junit.Test

class TrpgAttemptEstimatorTest {
    @Test
    fun `reservation applies conservative calibration margin and message overhead`() {
        val route = TrpgRouteSnapshotV1(
            providerId = "provider-1",
            endpoint = "https://api.example.com/v1/chat/completions",
            apiModelId = "model-1",
            allowedKeyIds = listOf("key-1"),
            contextWindow = 16_384,
            verifiedAt = 1,
        )
        val prepared = TrpgChatPort.prepareChatV1(
            route = route,
            messages = listOf(
                TrpgWireMessageV1.System("你是跑团主持人。" + "雾从港口漫上石阶，".repeat(40)),
                TrpgWireMessageV1.User("读信"),
            ),
            tools = emptyList(),
            maxOutputTokens = TrpgRuntimeLimits.PLANNING_OUTPUT_TOKENS,
        )
        val rawTextUnits = (prepared.byteCount.toLong() + 3L) / 4L
        val estimated = TrpgAttemptEstimator.estimatedInputUnits(prepared, messageCount = 2)
        val calibratedFloor = (rawTextUnits * 5L + 3L) / 4L
        assertTrue("estimate must include 1.25x calibration: $estimated < $calibratedFloor", estimated >= calibratedFloor + 24L)
        val reserved = TrpgAttemptEstimator.reservationUnits(
            prepared = prepared,
            messageCount = 2,
            maxOutputTokens = TrpgRuntimeLimits.PLANNING_OUTPUT_TOKENS,
            reasoningReserveTokens = 0,
        )
        assertTrue(reserved >= estimated + TrpgRuntimeLimits.PLANNING_OUTPUT_TOKENS + TrpgRuntimeLimits.SAFETY_RESERVE_TOKENS)
    }
}
