package me.rerere.rikkahub.data.trpg.runtime

import me.rerere.ai.provider.trpg.TRPG_FIRST_EVENT_TIMEOUT_SECONDS
import me.rerere.ai.provider.trpg.TRPG_OPENAI_CHAT_PROTOCOL_VERSION
import me.rerere.ai.provider.trpg.TrpgChatPort
import me.rerere.ai.provider.trpg.TrpgPreparedRequestV1
import me.rerere.ai.provider.trpg.TrpgRouteSnapshotV1
import me.rerere.ai.provider.trpg.TrpgStrictResponseV1
import me.rerere.ai.provider.trpg.TrpgSingleRequestException
import me.rerere.ai.provider.trpg.TrpgToolDefinitionV1
import me.rerere.ai.provider.trpg.TrpgWireMessageV1
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Generator boundary for the TRPG runtime. [prepare] only freezes a request; [dispatchOnce]
 * must perform at most one physical exchange and must never retry internally.
 */
interface TrpgChatGenerator {
    fun prepare(
        route: TrpgRouteSnapshotV1,
        messages: List<TrpgWireMessageV1>,
        tools: List<TrpgToolDefinitionV1>,
        maxOutputTokens: Int,
    ): TrpgPreparedRequestV1

    suspend fun dispatchOnce(
        prepared: TrpgPreparedRequestV1,
        keyId: String,
        apiKey: String,
    ): TrpgStrictResponseV1
}

class TrpgChatPortGenerator(
    private val client: OkHttpClient = defaultTrpgClient(),
) : TrpgChatGenerator {
    override fun prepare(
        route: TrpgRouteSnapshotV1,
        messages: List<TrpgWireMessageV1>,
        tools: List<TrpgToolDefinitionV1>,
        maxOutputTokens: Int,
    ): TrpgPreparedRequestV1 {
        if (route.protocolVersion != TRPG_OPENAI_CHAT_PROTOCOL_VERSION) {
            throw TrpgRuntimeException("ROUTE_PROTOCOL_UNSUPPORTED")
        }
        try {
            route.requireValid()
            return TrpgChatPort.prepareChatV1(
                route = route,
                messages = messages,
                tools = tools,
                maxOutputTokens = maxOutputTokens,
            )
        } catch (e: TrpgSingleRequestException) {
            throw e
        } catch (_: RuntimeException) {
            throw TrpgRuntimeException("REQUEST_PREPARE_FAILED")
        }
    }

    override suspend fun dispatchOnce(
        prepared: TrpgPreparedRequestV1,
        keyId: String,
        apiKey: String,
    ): TrpgStrictResponseV1 =
        TrpgChatPort.executeChatOnce(
            client = client,
            prepared = prepared,
            keyId = keyId,
            apiKey = apiKey,
        )

    companion object {
        fun defaultTrpgClient(): OkHttpClient = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(TRPG_FIRST_EVENT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .build()
    }
}

object TrpgAttemptEstimator {
    private const val CONSERVATIVE_NUMERATOR = 5L
    private const val CONSERVATIVE_DENOMINATOR = 4L

    fun estimatedInputUnits(prepared: TrpgPreparedRequestV1, messageCount: Int): Long {
        val bodyBytes = prepared.byteCount.toLong()
        val textUnits = (bodyBytes + 3L) / 4L
        val calibrated = (textUnits * CONSERVATIVE_NUMERATOR + CONSERVATIVE_DENOMINATOR - 1L) / CONSERVATIVE_DENOMINATOR
        return calibrated + messageCount.coerceAtLeast(0).toLong() * 12L
    }

    fun requireFits(
        route: TrpgRouteSnapshotV1,
        prepared: TrpgPreparedRequestV1,
        messageCount: Int,
        maxOutputTokens: Int,
        reasoningReserveTokens: Int,
    ) {
        val input = estimatedInputUnits(prepared, messageCount)
        val required = input + maxOutputTokens.toLong() + reasoningReserveTokens.toLong()
        if (required > route.contextWindow.toLong()) {
            throw TrpgRuntimeException("CONTEXT_BUDGET_EXCEEDED")
        }
    }

    fun reservationUnits(
        prepared: TrpgPreparedRequestV1,
        messageCount: Int,
        maxOutputTokens: Int,
        reasoningReserveTokens: Int,
    ): Long = estimatedInputUnits(prepared, messageCount) +
        maxOutputTokens.toLong() +
        reasoningReserveTokens.toLong() +
        TrpgRuntimeLimits.SAFETY_RESERVE_TOKENS.toLong()
}
