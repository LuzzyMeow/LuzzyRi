package me.rerere.rikkahub.data.ai.transformers

import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Modality
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.DisplaySetting
import me.rerere.rikkahub.data.model.Avatar
import me.rerere.rikkahub.data.model.NarrativePerspective

internal const val USER_AVATAR_PROMPT = "<user_avatar>用户头像，用于理解用户人设。</user_avatar>"

object UserProfileTransformer : InputMessageTransformer {
    override suspend fun transform(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> = transformUserProfileMessages(
        display = ctx.settings.displaySetting,
        model = ctx.model,
        messages = messages,
    )
}

internal fun transformUserProfileMessages(
    display: DisplaySetting,
    model: Model,
    messages: List<UIMessage>,
): List<UIMessage> {
    val withProfile = applyUserProfileBlock(messages, buildUserProfileBlock(display))
    return injectUserAvatarMessage(withProfile, display, model)
}

private fun applyUserProfileBlock(
    messages: List<UIMessage>,
    block: String,
): List<UIMessage> {
    val systemIndex = messages.indexOfFirst { it.role == MessageRole.SYSTEM }
    if (systemIndex < 0) {
        return listOf(UIMessage.system(block).copy(isSynthetic = true)) + messages
    }

    val system = messages[systemIndex]
    val text = system.parts
        .filterIsInstance<UIMessagePart.Text>()
        .joinToString("") { it.text }
    val updated = if (text.isBlank()) block else "$text\n\n$block"
    return messages.toMutableList().apply {
        this[systemIndex] = system.copy(
            parts = listOf(UIMessagePart.Text(updated)),
            isSynthetic = true,
        )
    }
}

private fun injectUserAvatarMessage(
    messages: List<UIMessage>,
    display: DisplaySetting,
    model: Model,
): List<UIMessage> {
    if (!display.injectUserAvatar) return messages
    if (!model.inputModalities.contains(Modality.IMAGE)) return messages
    val avatarUrl = (display.userAvatar as? Avatar.Image)
        ?.url
        ?.takeIf { it.startsWith("file://") }
        ?: return messages
    val firstRealUserIndex = messages.indexOfFirst {
        it.role == MessageRole.USER && !it.isSynthetic
    }
    if (firstRealUserIndex < 0) return messages

    val avatarMessage = UIMessage(
        role = MessageRole.USER,
        parts = listOf(
            UIMessagePart.Text(USER_AVATAR_PROMPT),
            UIMessagePart.Image(url = avatarUrl),
        ),
        isSynthetic = true,
    )
    return messages.toMutableList().apply {
        add(firstRealUserIndex, avatarMessage)
    }
}

internal fun buildUserProfileBlock(display: DisplaySetting): String {
    val perspective = when (display.userNarrativePerspective) {
        NarrativePerspective.SECOND_PERSON -> "second person (address the user as \"you\")"
        NarrativePerspective.THIRD_PERSON -> "third person"
    }
    return buildString {
        appendLine("<user_profile>")
        display.userNickname.trim().takeIf { it.isNotEmpty() }?.let { appendLine("Name: $it") }
        appendLine("Narrative perspective: $perspective")
        display.userPreferences.trim().takeIf { it.isNotEmpty() }?.let { appendLine("Preferences: $it") }
        display.userDescription.trim().takeIf { it.isNotEmpty() }?.let { appendLine("Details: $it") }
        append("</user_profile>")
    }
}
