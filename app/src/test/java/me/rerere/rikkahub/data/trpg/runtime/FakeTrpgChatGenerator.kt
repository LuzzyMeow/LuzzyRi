package me.rerere.rikkahub.data.trpg.runtime

import kotlinx.coroutines.CancellationException
import me.rerere.ai.provider.trpg.TrpgChatPort
import me.rerere.ai.provider.trpg.TrpgPreparedRequestV1
import me.rerere.ai.provider.trpg.TrpgRouteSnapshotV1
import me.rerere.ai.provider.trpg.TrpgStrictResponseV1
import me.rerere.ai.provider.trpg.TrpgStrictToolCallV1
import me.rerere.ai.provider.trpg.TrpgTokenUsageV1
import me.rerere.ai.provider.trpg.TrpgToolDefinitionV1
import me.rerere.ai.provider.trpg.TrpgWireMessageV1

class FakeTrpgChatGenerator : TrpgChatGenerator {
    val queued = ArrayDeque<suspend () -> TrpgStrictResponseV1>()
    val dispatchedKeys = mutableListOf<String>()
    val preparedBodies = mutableListOf<ByteArray>()
    var dispatchCalls = 0
    var fallbackFailure: Throwable? = null
    var streamStarted: Boolean = false

    fun enqueue(response: TrpgStrictResponseV1) {
        queued.addLast { response }
    }

    fun enqueueFailure(error: Throwable) {
        queued.addLast { throw error }
    }

    fun enqueueCancellation() {
        queued.addLast { throw CancellationException("TEST_CANCELLED") }
    }

    fun enqueueAction(action: suspend () -> TrpgStrictResponseV1) {
        queued.addLast(action)
    }

    override fun prepare(
        route: TrpgRouteSnapshotV1,
        messages: List<TrpgWireMessageV1>,
        tools: List<TrpgToolDefinitionV1>,
        maxOutputTokens: Int,
    ): TrpgPreparedRequestV1 = TrpgChatPort.prepareChatV1(
        route = route,
        messages = messages,
        tools = tools,
        maxOutputTokens = maxOutputTokens,
    )

    override suspend fun dispatchOnce(
        prepared: TrpgPreparedRequestV1,
        keyId: String,
        apiKey: String,
    ): TrpgStrictResponseV1 {
        dispatchCalls += 1
        dispatchedKeys += keyId
        preparedBodies += prepared.bodyBytes()
        val next = queued.removeFirstOrNull()
        if (next != null) return next()
        fallbackFailure?.let { error ->
            if (streamStarted) {
                throw me.rerere.ai.provider.trpg.TrpgSingleRequestException(
                    code = "TRANSPORT_FAILED",
                    message = "STREAM_INTERRUPTED",
                    eventSeen = true,
                )
            }
            throw error
        }
        throw me.rerere.ai.provider.trpg.TrpgSingleRequestException("TRANSPORT_FAILED")
    }
}

fun scriptedResponse(
    responseId: String = "response-1",
    finishReason: String = "stop",
    text: String = "",
    toolCalls: List<TrpgStrictToolCallV1> = emptyList(),
    usage: TrpgTokenUsageV1? = TrpgTokenUsageV1(100, 50, 150),
    terminalSeen: Boolean = true,
): TrpgStrictResponseV1 = TrpgStrictResponseV1(
    responseId = responseId,
    finishReason = finishReason,
    text = text,
    toolCalls = toolCalls,
    usage = usage,
    terminalSeen = terminalSeen,
)

fun scriptedToolCall(
    id: String = "call-1",
    slot: Int = 0,
    name: String = TrpgValidatedToolCall.TOOL_READ,
    argumentsJson: String = """{"section":"SCENE"}""",
): TrpgStrictToolCallV1 = TrpgStrictToolCallV1(
    slot = slot,
    id = id,
    name = name,
    argumentsJson = argumentsJson,
)
