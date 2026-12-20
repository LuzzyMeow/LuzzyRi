package me.rerere.rikkahub.data.files

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Avatar
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtectedMediaMigrationTest {
    @Test
    fun `json remap changes only image urls and preserves text substrings`() {
        val old = "file:///data/upload/old.png"
        val new = "file:///data/protected_media/new.png"
        val text = "see $old for details"
        val message = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Text(text),
                UIMessagePart.Image(
                    url = old,
                    metadata = JsonObject(mapOf("cardImageName" to JsonPrimitive("hero"))),
                ),
            ),
        )
        val encoded = JsonInstant.encodeToString(listOf(message))
        val remapped = remapProtectedMediaJson(encoded, mapOf(old to new))
        val decoded = JsonInstant.decodeFromString<List<UIMessage>>(remapped)
        assertEquals(text, (decoded.single().parts[0] as UIMessagePart.Text).text)
        val image = decoded.single().parts[1] as UIMessagePart.Image
        assertEquals(new, image.url)
        assertEquals("hero", image.metadata?.get("cardImageName")?.let { (it as JsonPrimitive).content })
        assertTrue(remapped.contains(new))
    }

    @Test
    fun `settings references include user avatar assistant media and image assets`() {
        val urls = listOf(
            "file:///protected/user.png",
            "file:///protected/avatar.png",
            "file:///protected/background.png",
            "file:///protected/asset.png",
            "file:///protected/preset.png",
        )
        val assistant = Assistant(
            avatar = Avatar.Image(urls[1]),
            background = urls[2],
            imageAssets = mapOf("hero" to urls[3]),
            presetMessages = listOf(
                UIMessage(
                    role = MessageRole.USER,
                    parts = listOf(UIMessagePart.Image(urls[4])),
                )
            ),
        )
        val settings = Settings(assistants = listOf(assistant)).let { current ->
            current.copy(displaySetting = current.displaySetting.copy(userAvatar = Avatar.Image(urls[0])))
        }
        val references = protectedMediaReferencedBySettings(settings)
        urls.forEach { url -> assertTrue("missing reference $url", url in references) }
    }
}
