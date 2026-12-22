package me.rerere.rikkahub.data.ai.transformers

import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Modality
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.applyRpRequestPrompt
import me.rerere.rikkahub.data.datastore.DisplaySetting
import me.rerere.rikkahub.data.model.Avatar
import me.rerere.rikkahub.data.model.NarrativePerspective
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UserProfileTransformerTest {
    private val localAvatarUrl = "file:///protected/avatar.png"
    private val visionModel = Model(inputModalities = listOf(Modality.TEXT, Modality.IMAGE))
    private val textOnlyModel = Model(inputModalities = listOf(Modality.TEXT))

    @Test
    fun includesEveryConfiguredUserFieldAndPerspective() {
        val block = buildUserProfileBlock(
            DisplaySetting(
                userNickname = "沐梓溪",
                userNarrativePerspective = NarrativePerspective.THIRD_PERSON,
                userPreferences = "喜欢慢热剧情",
                userDescription = "长期角色设定",
            )
        )

        assertTrue(block.contains("<user_profile>"))
        assertTrue(block.contains("Name: 沐梓溪"))
        assertTrue(block.contains("Narrative perspective: third person"))
        assertTrue(block.contains("Preferences: 喜欢慢热剧情"))
        assertTrue(block.contains("Details: 长期角色设定"))
        assertTrue(block.contains("</user_profile>"))
    }

    @Test
    fun stillSendsPerspectiveWhenOnlyPerspectiveIsConfigured() {
        val block = buildUserProfileBlock(
            DisplaySetting(userNarrativePerspective = NarrativePerspective.SECOND_PERSON)
        )

        assertTrue(block.contains("Narrative perspective: second person"))
    }

    @Test
    fun doesNotInjectAvatarWhenSwitchIsOff() {
        val display = DisplaySetting(
            userAvatar = Avatar.Image(localAvatarUrl),
            injectUserAvatar = false,
        )
        val messages = listOf(
            UIMessage.system("系统提示"),
            UIMessage.user("你好"),
        )

        val result = transformUserProfileMessages(display, visionModel, messages)

        assertEquals(2, result.size)
        assertTrue(result.none { message -> message.parts.any { it is UIMessagePart.Image } })
        assertTrue(result.none { message -> message.toText().contains("<user_avatar>") })
    }

    @Test
    fun injectsLocalAvatarBeforeFirstRealUserForVisionModel() {
        val display = DisplaySetting(
            userNickname = "沐梓溪",
            userAvatar = Avatar.Image(localAvatarUrl),
            userNarrativePerspective = NarrativePerspective.THIRD_PERSON,
            injectUserAvatar = true,
        )
        val timeReminder = UIMessage.user("<time_reminder>提醒</time_reminder>").copy(isSynthetic = true)
        val firstUser = UIMessage.user("第一轮")
        val assistant = UIMessage.assistant("回复")
        val secondUser = UIMessage.user("第二轮")
        val messages = listOf(
            UIMessage.system("系统提示"),
            timeReminder,
            firstUser,
            assistant,
            secondUser,
        )

        val result = transformUserProfileMessages(display, visionModel, messages)

        val avatarIndex = result.indexOfFirst { message ->
            message.isSynthetic &&
                message.role == MessageRole.USER &&
                message.toText().contains("<user_avatar>")
        }
        val firstRealUserIndex = result.indexOfFirst {
            it.role == MessageRole.USER && !it.isSynthetic
        }
        assertTrue(avatarIndex >= 0)
        assertEquals(avatarIndex + 1, firstRealUserIndex)
        assertEquals(timeReminder, result[avatarIndex - 1])

        val avatarMessage = result[avatarIndex]
        assertEquals(MessageRole.USER, avatarMessage.role)
        assertTrue(avatarMessage.isSynthetic)
        assertTrue(
            avatarMessage.parts.any { it is UIMessagePart.Text && it.text == USER_AVATAR_PROMPT }
        )
        val image = avatarMessage.parts.filterIsInstance<UIMessagePart.Image>().single()
        assertEquals(localAvatarUrl, image.url)

        val system = result.first { it.role == MessageRole.SYSTEM }
        assertTrue(system.parts.none { it is UIMessagePart.Image })
        assertTrue(system.toText().contains("<user_profile>"))
        assertTrue(system.toText().contains("Name: 沐梓溪"))
        assertEquals("第一轮", result[firstRealUserIndex].toText())
        assertEquals("第二轮", result.last().toText())
        assertTrue(messages.none { message -> message.parts.any { it is UIMessagePart.Image } })
    }

    @Test
    fun doesNotInjectAvatarWhenModelLacksImageInput() {
        val display = DisplaySetting(
            userAvatar = Avatar.Image(localAvatarUrl),
            injectUserAvatar = true,
        )
        val messages = listOf(
            UIMessage.system("系统提示"),
            UIMessage.user("你好"),
        )

        val result = transformUserProfileMessages(display, textOnlyModel, messages)

        assertEquals(2, result.size)
        assertTrue(result.none { message -> message.parts.any { it is UIMessagePart.Image } })
        assertTrue(result.none { message -> message.toText().contains("<user_avatar>") })
        assertTrue(result.first().toText().contains("<user_profile>"))
    }

    @Test
    fun doesNotInjectAvatarForDummyEmojiRemoteOrDataAvatar() {
        val avatars = listOf(
            Avatar.Dummy,
            Avatar.Emoji("😀"),
            Avatar.Image("https://example.com/avatar.png"),
            Avatar.Image("data:image/png;base64,AAAA"),
        )

        for (avatar in avatars) {
            val display = DisplaySetting(
                userAvatar = avatar,
                injectUserAvatar = true,
            )
            val messages = listOf(
                UIMessage.system("系统提示"),
                UIMessage.user("你好"),
            )

            val result = transformUserProfileMessages(display, visionModel, messages)

            assertEquals("avatar=$avatar", 2, result.size)
            assertTrue(
                "avatar=$avatar",
                result.none { message -> message.parts.any { it is UIMessagePart.Image } },
            )
            assertTrue(
                "avatar=$avatar",
                result.none { message -> message.toText().contains("<user_avatar>") },
            )
        }
    }

    @Test
    fun skipsAvatarInjectionWhenThereIsNoRealUser() {
        val display = DisplaySetting(
            userAvatar = Avatar.Image(localAvatarUrl),
            injectUserAvatar = true,
        )
        val messages = listOf(
            UIMessage.system("系统提示"),
            UIMessage.user("<time_reminder>提醒</time_reminder>").copy(isSynthetic = true),
            UIMessage.assistant("回复"),
        )

        val result = transformUserProfileMessages(display, visionModel, messages)

        assertEquals(3, result.size)
        assertTrue(result.none { message -> message.parts.any { it is UIMessagePart.Image } })
        assertTrue(result.none { message -> message.toText().contains("<user_avatar>") })
    }

    @Test
    fun avatarStaysBeforeHistoryWhileRpAnalysisDirectiveStaysOnLastRealUser() {
        val display = DisplaySetting(
            userAvatar = Avatar.Image(localAvatarUrl),
            injectUserAvatar = true,
        )
        val messages = listOf(
            UIMessage.system("系统提示"),
            UIMessage.user("第一轮"),
            UIMessage.assistant("回复"),
            UIMessage.user("第二轮"),
        )
        val transformed = transformUserProfileMessages(display, visionModel, messages)
        val avatarIndex = transformed.indexOfFirst { message ->
            message.isSynthetic && message.toText().contains("<user_avatar>")
        }
        val firstRealUserIndex = transformed.indexOfFirst {
            it.role == MessageRole.USER && !it.isSynthetic
        }
        assertTrue(avatarIndex >= 0)
        assertEquals(avatarIndex + 1, firstRealUserIndex)
        assertTrue(transformed[avatarIndex].parts.any { it is UIMessagePart.Image })

        val analysis = applyRpRequestPrompt(
            messages = transformed,
            rpEnhancementPrompt = "RP 分析阶段提示",
            rpAnalysisPhase = true,
        )
        val lastUser = analysis.last { it.role == MessageRole.USER }
        assertFalse(lastUser.isSynthetic)
        assertEquals("第二轮", lastUser.toText().substringBefore("\n\n<rp_analysis_only>"))
        assertTrue(lastUser.toText().contains("<rp_analysis_only>"))
        val analysisAvatarIndex = analysis.indexOfFirst { message ->
            message.isSynthetic && message.toText().contains("<user_avatar>")
        }
        assertEquals(avatarIndex, analysisAvatarIndex)
        assertFalse(analysis[analysisAvatarIndex].toText().contains("<rp_analysis_only>"))
        assertTrue(analysis[analysisAvatarIndex].parts.any { it is UIMessagePart.Image })

        val finalPhase = applyRpRequestPrompt(
            messages = transformed,
            rpEnhancementPrompt = "RP 最终正文提示",
            rpAnalysisPhase = false,
        )
        val finalAvatarIndex = finalPhase.indexOfFirst { message ->
            message.isSynthetic && message.toText().contains("<user_avatar>")
        }
        assertEquals(avatarIndex, finalAvatarIndex)
        assertTrue(finalPhase[finalAvatarIndex].parts.any { it is UIMessagePart.Image })
        assertTrue(finalPhase.none { message -> message.toText().contains("<rp_analysis_only>") })
    }
}
