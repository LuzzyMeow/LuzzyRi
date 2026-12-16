package me.rerere.rikkahub.data.ai

import android.content.Context
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.datastore.getCurrentFastModel
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.utils.applyPlaceholders
import java.util.Locale

const val TITLE_UNCHANGED = "__KEEP_CURRENT_TITLE__"
internal const val TITLE_REFRESH_INTERVAL = 3

internal fun shouldRefreshDynamicTitle(conversation: Conversation): Boolean =
    !conversation.titleManuallyEdited &&
        conversation.title.isNotBlank() &&
        conversation.messageNodes.size > 1 &&
        conversation.messageNodes.size % TITLE_REFRESH_INTERVAL == 0

/** 用快速模型生成会话的标题和聊天建议，只负责请求模型，写回会话由调用方处理 */
class ConversationMetaGenerator(
    private val context: Context,
    private val providerManager: ProviderManager,
    private val usageRecorder: UsageRecorder,
) {
    /** 快速模型或它的提供商找不到时抛出异常，提示用户检查设置 */
    suspend fun generateTitle(
        settings: Settings,
        conversation: Conversation,
        modelOverride: Model? = null,
        unchangedTitle: String? = null,
    ): String {
        val model = modelOverride ?: settings.getCurrentFastModel()
            ?: throw IllegalStateException(context.getString(R.string.error_fast_model_not_found))
        val provider = model.findProvider(settings.providers)
            ?: throw IllegalStateException(context.getString(R.string.error_fast_model_provider_not_found))
        val prompt = if (unchangedTitle == null) {
            settings.titlePrompt
        } else {
            buildString {
                append(settings.titlePrompt)
                appendLine()
                appendLine()
                append("Current title: ")
                append(34.toChar())
                append(unchangedTitle)
                append(34.toChar())
                appendLine(".")
                appendLine("Update it only if the recent conversation materially changes its central topic.")
                appendLine("If the current title is still accurate, output exactly " + TITLE_UNCHANGED + ".")
                append("Output only one short title or that exact marker.")
            }
        }
        val result = generate(
            settings,
            model,
            provider,
            conversation,
            prompt,
            recentMessages = if (unchangedTitle == null) 4 else 10,
            UsageSource.TITLE,
        ).trim()
        val quote = 34.toChar().toString()
        val unquotedResult = result.removeSurrounding(quote).removeSurrounding("'").trim()
        return if (unchangedTitle != null && unquotedResult == TITLE_UNCHANGED) {
            TITLE_UNCHANGED
        } else {
            unquotedResult
        }
    }

    /** 没有配置快速模型时返回 null */
    suspend fun generateSuggestions(settings: Settings, conversation: Conversation): List<String>? {
        val model = settings.getCurrentFastModel() ?: return null
        val provider = model.findProvider(settings.providers) ?: return null
        return generate(
            settings,
            model,
            provider,
            conversation,
            settings.suggestionPrompt,
            recentMessages = 8,
            UsageSource.SUGGESTION,
        )
            .split("\n")
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .take(10)
    }

    private suspend fun generate(
        settings: Settings,
        model: Model,
        provider: ProviderSetting,
        conversation: Conversation,
        prompt: String,
        recentMessages: Int,
        source: UsageSource,
    ): String {
        val result = usageRecorder.wrap(
            providerManager.getProviderByType(provider),
            UsageTag(source, conversation.assistantId, conversation.id),
        ).generateText(
            providerSetting = provider,
            messages = listOf(
                UIMessage.user(
                    prompt.applyPlaceholders(
                        "locale" to Locale.getDefault().displayName,
                        "content" to conversation.currentMessages
                            .takeLast(recentMessages).joinToString("\n\n") { it.summaryAsText(maxLength = 500) },
                    )
                ),
            ),
            params = backgroundTextGenerationParams(model, conversation.id, settings.fastModelReasoningLevel),
        )
        return result.message.toText()
    }
}
