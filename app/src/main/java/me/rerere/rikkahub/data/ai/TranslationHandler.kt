package me.rerere.rikkahub.data.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.CustomBody
import me.rerere.ai.provider.Provider
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.registry.ModelRegistry
import me.rerere.ai.ui.StreamChunkHandler
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.datastore.getCurrentTranslationModel
import me.rerere.rikkahub.data.ai.prompts.TRANSLATION_STRUCTURE_RETRY_PROMPT
import me.rerere.rikkahub.data.ai.translation.TranslationStructureValidator
import me.rerere.rikkahub.data.ai.translation.TranslationValidationResult
import me.rerere.rikkahub.utils.applyPlaceholders
import java.util.Locale

class TranslationHandler(
    private val providerManager: ProviderManager,
    private val usageRecorder: UsageRecorder,
) {
    fun translateText(
        settings: Settings,
        sourceText: String,
        targetLanguage: Locale,
        onStreamUpdate: ((String) -> Unit)? = null,
    ): Flow<String> = flow {
        val model = settings.getCurrentTranslationModel()
            ?: error("Translation model not found")
        val provider = model.findProvider(settings.providers)
            ?: error("Translation provider not found")

        val providerHandler = usageRecorder.wrap(
            providerManager.getProviderByType(provider),
            UsageTag(UsageSource.TRANSLATION),
        )

        val sourceIsHtmlRich = TranslationStructureValidator.isHtmlRich(sourceText)
        // Qwen MT 的纯文本路径保留原行为；HTML 源需要提示词约束和结构校验，
        // 不能交给专用翻译接口直接改写标签。
        val usePromptPath = !ModelRegistry.QWEN_MT.match(model.modelId) || sourceIsHtmlRich

        if (usePromptPath) {
            val maxRetries = if (sourceIsHtmlRich) {
                // 结构校验至少重试一次；用户把 UI 脚本自动重试关掉时也不少于一次。
                if (settings.uiScriptSettings.autoRetryOnParseError) {
                    settings.uiScriptSettings.maxAutoRetryCount.coerceIn(1, 3)
                } else {
                    1
                }
            } else {
                0
            }
            var lastValidation: TranslationValidationResult? = null
            var finalHtmlText = ""

            for (attempt in 0..maxRetries) {
                val prompt = buildTranslationPrompt(
                    settings = settings,
                    sourceText = sourceText,
                    targetLanguage = targetLanguage,
                    previousValidation = lastValidation,
                    attempt = attempt,
                )
                var attemptText = ""
                promptTranslationFlow(
                    providerHandler = providerHandler,
                    providerSetting = provider,
                    model = model,
                    prompt = prompt,
                    settings = settings,
                ).collect { translatedText ->
                    attemptText = translatedText
                    // HTML 面板翻译等结构校验通过后再一次性提交，避免半截/坏 HTML 在
                    // 译文区闪烁，也避免重试期间的无效尝试覆盖已显示内容。
                    if (!sourceIsHtmlRich) {
                        onStreamUpdate?.invoke(translatedText)
                        emit(translatedText)
                    }
                }

                if (!sourceIsHtmlRich) break
                if (attemptText.isBlank()) continue
                finalHtmlText = attemptText
                val validation = TranslationStructureValidator.validate(sourceText, attemptText)
                lastValidation = validation
                if (validation.passed) break
            }

            if (sourceIsHtmlRich) {
                if (finalHtmlText.isBlank()) error("Translation returned empty text")
                onStreamUpdate?.invoke(finalHtmlText)
                emit(finalHtmlText)
            }
        } else {
            // Use Qwen MT model with special translation options
            val messages = listOf(UIMessage.user(sourceText))
            val result = providerHandler.generateText(
                providerSetting = provider,
                messages = messages,
                params = TextGenerationParams(
                    model = model,
                    temperature = 0.3f,
                    topP = 0.95f,
                    sessionId = model.id.toString(),
                    rotateKeysOnFailure = true,
                    customBody = listOf(
                        CustomBody(
                            key = "translation_options",
                            value = buildJsonObject {
                                put("source_lang", JsonPrimitive("auto"))
                                put(
                                    "target_lang",
                                    JsonPrimitive(targetLanguage.getDisplayLanguage(Locale.ENGLISH)),
                                )
                            },
                        )
                    ),
                ),
            )
            val translatedText = result.message.toText()

            if (translatedText.isNotBlank()) {
                onStreamUpdate?.invoke(translatedText)
                emit(translatedText)
            }
        }
    }.flowOn(Dispatchers.IO)

    private fun buildTranslationPrompt(
        settings: Settings,
        sourceText: String,
        targetLanguage: Locale,
        previousValidation: TranslationValidationResult?,
        attempt: Int,
    ): String {
        val prompt = settings.translatePrompt.applyPlaceholders(
            "source_text" to sourceText,
            "target_lang" to targetLanguage.getDisplayName(Locale.ENGLISH),
        )
        if (attempt == 0 || previousValidation == null || previousValidation.passed) {
            return prompt
        }
        val issues = previousValidation.summary.take(1000)
        return prompt + "\n\n" + TRANSLATION_STRUCTURE_RETRY_PROMPT.applyPlaceholders(
            "issues" to issues,
        )
    }

    private fun promptTranslationFlow(
        providerHandler: Provider<ProviderSetting>,
        providerSetting: ProviderSetting,
        model: Model,
        prompt: String,
        settings: Settings,
    ): Flow<String> = flow {
        var messages = listOf(UIMessage.user(prompt))
        val streamChunkHandler = StreamChunkHandler(model)

        providerHandler.streamText(
            providerSetting = providerSetting,
            messages = messages,
            params = TextGenerationParams(
                model = model,
                reasoningLevel = ReasoningLevel.fromBudgetTokens(settings.translateThinkingBudget),
                sessionId = model.id.toString(),
                rotateKeysOnFailure = true,
            ),
        ).collect { chunk ->
            messages = streamChunkHandler.handle(messages, chunk)
            val translatedText = messages.lastOrNull()?.toText() ?: ""
            if (translatedText.isNotBlank()) {
                emit(translatedText)
            }
        }
    }
}
