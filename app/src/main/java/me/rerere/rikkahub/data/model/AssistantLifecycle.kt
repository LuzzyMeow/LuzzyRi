package me.rerere.rikkahub.data.model

import kotlinx.serialization.Serializable
import kotlin.uuid.Uuid

@Serializable
data class AssistantArchive(
    val id: String = Uuid.random().toString(),
    val kind: String = "archived",
    val archivedAt: Long = System.currentTimeMillis(),
    val reason: String = "",
    val assistant: Assistant,
)

@Serializable
data class AssistantRevision(
    val id: String = Uuid.random().toString(),
    val assistantId: Uuid,
    val createdAt: Long = System.currentTimeMillis(),
    val reason: String = "",
    val changedFields: List<String> = emptyList(),
    val assistant: Assistant,
)
