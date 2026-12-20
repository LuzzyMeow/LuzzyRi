package me.rerere.rikkahub.data.ai.translation

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import me.rerere.ai.ui.UIMessagePart

/**
 * 拼出送给翻译模型的源文本：正文 text 原样拼接，带 cardImageName 元数据的图片
 * 还原成 <img="名称"> 占位符，避免角色卡图片在翻译消息里丢失。
 */
internal fun buildTranslationSourceText(
    parts: List<UIMessagePart>,
    imageAssets: Map<String, String> = emptyMap(),
): String {
    val chunks = mutableListOf<String>()
    parts.forEach { part ->
        when (part) {
            is UIMessagePart.Text -> part.text.takeIf { it.isNotBlank() }?.let(chunks::add)
            is UIMessagePart.Image -> {
                val name = (part.metadata?.get(CARD_IMAGE_NAME_KEY) as? JsonPrimitive)
                    ?.contentOrNull
                    ?.takeIf { it.isNotBlank() }
                    ?: imageAssets.entries.firstOrNull { it.value == part.url }?.key
                if (name != null) {
                    chunks.add("<img=\"$name\">")
                }
            }
            else -> Unit
        }
    }
    return chunks.joinToString("\n\n")
}

private const val CARD_IMAGE_NAME_KEY = "cardImageName"
