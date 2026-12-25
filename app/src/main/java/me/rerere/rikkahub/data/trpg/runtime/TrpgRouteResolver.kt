package me.rerere.rikkahub.data.trpg.runtime

import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderBackend
import me.rerere.ai.provider.ProviderProtocol
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.trpg.TRPG_OPENAI_CHAT_PROTOCOL_VERSION
import me.rerere.ai.provider.trpg.TrpgRouteCapabilityV1
import me.rerere.ai.provider.trpg.TrpgRoutePriceV1
import me.rerere.ai.provider.trpg.TrpgRouteSnapshotV1
import me.rerere.rikkahub.data.datastore.Settings
import java.math.BigDecimal
import kotlin.math.roundToLong
import kotlin.uuid.Uuid

data class TrpgResolvedRoute(
    val snapshot: TrpgRouteSnapshotV1,
    private val apiKeys: Map<String, String>,
) {
    val routeHashHex: String = TrpgDigests.routeHash(
        TrpgRouteResolver.canonicalRouteJson(snapshot)
    ).toHex()

    fun requireValid(): TrpgResolvedRoute = apply {
        try {
            snapshot.requireValid()
        } catch (_: RuntimeException) {
            throw TrpgRuntimeException("ROUTE_INVALID")
        }
        if (snapshot.protocolVersion != TRPG_OPENAI_CHAT_PROTOCOL_VERSION) {
            throw TrpgRuntimeException("ROUTE_PROTOCOL_UNSUPPORTED")
        }
        if (snapshot.allowedKeyIds.any { apiKeys[it].isNullOrBlank() }) {
            throw TrpgRuntimeException("ROUTE_KEY_ALLOWLIST_INVALID")
        }
    }

    fun apiKeyFor(keyId: String): String {
        if (keyId !in snapshot.allowedKeyIds) throw TrpgRuntimeException("KEY_NOT_ALLOWED")
        return apiKeys[keyId]?.takeIf(String::isNotBlank) ?: throw TrpgRuntimeException("KEY_EMPTY")
    }

    fun keyIdForAttempt(attemptOrdinal: Int): String {
        val ids = snapshot.allowedKeyIds
        if (ids.isEmpty()) throw TrpgRuntimeException("ROUTE_KEY_ALLOWLIST_INVALID")
        return ids[Math.floorMod(attemptOrdinal, ids.size)]
    }

    override fun toString(): String =
        "TrpgResolvedRoute(providerId=${snapshot.providerId}, model=${snapshot.apiModelId}, " +
            "protocol=${snapshot.protocolVersion}, keyCount=${snapshot.allowedKeyIds.size})"
}

object TrpgRouteResolver {
    fun resolve(settings: Settings, modelId: Uuid, verifiedAt: Long): TrpgResolvedRoute {
        val owner = settings.providers.firstOrNull { provider ->
            provider.models.any { it.id == modelId && it.type == ModelType.CHAT }
        } ?: throw TrpgRuntimeException("MODEL_UNAVAILABLE")
        val model = owner.models.firstOrNull { it.id == modelId && it.type == ModelType.CHAT }
            ?: throw TrpgRuntimeException("MODEL_UNAVAILABLE")
        val actual = (model.providerOverwrite ?: owner) as? ProviderSetting.OpenAI
            ?: throw TrpgRuntimeException("ROUTE_PROTOCOL_UNSUPPORTED")
        if (!actual.enabled || actual.backend != ProviderBackend.REMOTE) {
            throw TrpgRuntimeException("MODEL_UNAVAILABLE")
        }
        if (model.modelId.isBlank() || verifiedAt <= 0) {
            throw TrpgRuntimeException("ROUTE_INVALID")
        }
        val keyEntries = actual.keyEntries.filter {
            it.enabled && it.key.isNotBlank() && it.protocol == ProviderProtocol.OPENAI_CHAT
        }
        val allowedKeyIds: List<String>
        val apiKeys: Map<String, String>
        if (actual.keyEntries.isNotEmpty()) {
            if (keyEntries.isEmpty()) throw TrpgRuntimeException("ROUTE_PROTOCOL_UNSUPPORTED")
            allowedKeyIds = keyEntries.map { it.id.toString() }
            apiKeys = keyEntries.associate { it.id.toString() to it.key }
        } else {
            if (actual.useResponseApi) throw TrpgRuntimeException("ROUTE_PROTOCOL_UNSUPPORTED")
            val apiKey = actual.apiKey.trim()
            if (apiKey.isBlank()) throw TrpgRuntimeException("MODEL_UNAVAILABLE")
            allowedKeyIds = listOf("primary")
            apiKeys = mapOf("primary" to apiKey)
        }
        if (allowedKeyIds.distinct().size != allowedKeyIds.size) {
            throw TrpgRuntimeException("ROUTE_KEY_ALLOWLIST_INVALID")
        }
        val baseUrl = actual.baseUrl.trim().trimEnd('/')
        val rawPath = actual.chatCompletionsPath.trim().ifBlank { "/chat/completions" }
        val path = if (rawPath.startsWith("/")) rawPath else "/$rawPath"
        val endpoint = baseUrl + path
        val window = if (model.contextLength <= 0) {
            TrpgRuntimeLimits.MIN_CONTEXT_WINDOW
        } else {
            model.contextLength
                .coerceAtMost(TrpgRuntimeLimits.FIRST_PHASE_CONTEXT_CAP)
                .coerceAtLeast(1_024)
        }
        val price = priceOf(model)
        val snapshot = TrpgRouteSnapshotV1(
            providerId = actual.id.toString(),
            endpoint = endpoint,
            apiModelId = model.modelId,
            allowedKeyIds = allowedKeyIds,
            capability = TrpgRouteCapabilityV1(),
            contextWindow = window,
            price = price,
            verifiedAt = verifiedAt,
        )
        return TrpgResolvedRoute(snapshot = snapshot, apiKeys = apiKeys).requireValid()
    }

    fun canonicalRouteJson(snapshot: TrpgRouteSnapshotV1): String = TrpgJson.encode(
        mapOf(
            "schemaVersion" to snapshot.schemaVersion,
            "providerId" to snapshot.providerId,
            "endpoint" to snapshot.endpoint,
            "apiModelId" to snapshot.apiModelId,
            "protocolVersion" to snapshot.protocolVersion,
            "allowedKeyIds" to snapshot.allowedKeyIds,
            "capability" to mapOf(
                "functionCalling" to snapshot.capability.functionCalling,
                "streamingSse" to snapshot.capability.streamingSse,
                "maxToolSlots" to snapshot.capability.maxToolSlots,
            ),
            "contextWindow" to snapshot.contextWindow,
            "price" to mapOf(
                "inputMicroCnyPerMillion" to snapshot.price.inputMicroCnyPerMillion,
                "outputMicroCnyPerMillion" to snapshot.price.outputMicroCnyPerMillion,
                "currency" to snapshot.price.currency,
            ),
            "builderVersion" to snapshot.builderVersion,
            "serializerVersion" to snapshot.serializerVersion,
            "maxOutputTokens" to snapshot.maxOutputTokens,
            "temperature" to snapshot.temperature?.let(::decimalString),
            "topP" to snapshot.topP?.let(::decimalString),
            "verifiedAt" to snapshot.verifiedAt,
        )
    )

    private fun priceOf(model: Model): TrpgRoutePriceV1 {
        val config = model.priceConfig ?: return TrpgRoutePriceV1()
        if (!config.enabled) return TrpgRoutePriceV1(currency = config.currency)
        val tier = config.tiers.lastOrNull { it.maxInputTokens == null } ?: config.tiers.lastOrNull()
            ?: return TrpgRoutePriceV1(currency = config.currency)
        val input = tier.inputPerMillion?.takeIf { it.isFinite() && it >= 0.0 }
            ?.let { (it * 1_000_000.0 * config.multiplier).roundToLong() } ?: 0L
        val output = tier.outputPerMillion?.takeIf { it.isFinite() && it >= 0.0 }
            ?.let { (it * 1_000_000.0 * config.multiplier).roundToLong() } ?: 0L
        return TrpgRoutePriceV1(
            inputMicroCnyPerMillion = input.coerceAtLeast(0L),
            outputMicroCnyPerMillion = output.coerceAtLeast(0L),
            currency = config.currency,
        )
    }

    private fun decimalString(value: Double): String =
        BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()
}
