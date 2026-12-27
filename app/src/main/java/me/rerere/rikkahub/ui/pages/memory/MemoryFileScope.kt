package me.rerere.rikkahub.ui.pages.memory

import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.ai.tools.SemanticEmbeddingResolution
import me.rerere.rikkahub.data.ai.tools.resolveSemanticSearchEmbedding
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.AssistantMemoryMode
import me.rerere.rikkahub.data.repository.memoryId

/** A manual test sends file contents, so never borrow the global RP or another role's model. */
internal fun resolveFileRecall(settings: Settings, memoryId: String): SemanticEmbeddingResolution? {
    val owner = settings.assistants.singleOrNull {
        it.memoryMode == AssistantMemoryMode.NORMAL && !it.isGroup && it.memoryId == memoryId
    } ?: return null
    return resolveSemanticSearchEmbedding(settings, owner)
        .takeIf { it.available && it.providerSetting is ProviderSetting.OpenAI }
}
