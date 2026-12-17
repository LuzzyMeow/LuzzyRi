package me.rerere.ai.provider.providers.local

import kotlinx.serialization.Serializable

/** Serialized sampling fields from previous on-device model settings and snapshots. */
@Serializable
data class LocalSamplingSettings(
    val temperature: Float? = null,
    val topP: Float? = null,
    val topK: Int? = null,
    val repeatPenalty: Float? = null,
    val maxTokens: Int? = null,
    val autoFilled: Boolean = false,
    val autoFillSuppressed: Boolean = false,
)
