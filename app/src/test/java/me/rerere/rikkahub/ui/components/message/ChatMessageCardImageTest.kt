package me.rerere.rikkahub.ui.components.message

import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.utils.matchingCharacterCardAssetName
import me.rerere.rikkahub.utils.resolveCardImageAsset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatMessageCardImageTest {
    @Test
    fun splitsNamedCardAssetIntoTypedImagePart() {
        val parts = splitCardImageParts(
            text = "<img=\"AidenComprian default\">\n안녕하세요",
            imageAssets = mapOf("AidenComprian default" to "file:///cache/aiden-default.webp"),
            fallbackImage = "file:///cache/card.png",
        ).orEmpty()

        assertEquals(2, parts.size)
        assertEquals(
            "file:///cache/aiden-default.webp",
            (parts[0] as UIMessagePart.Image).url,
        )
        assertEquals("\n안녕하세요", (parts[1] as UIMessagePart.Text).text)
    }

    @Test
    fun resolvesDistinctNamedAssetsIncludingNamesWithSpaces() {
        val assets = mapOf(
            "smiling" to "file:///cache/smiling.webp",
            "playful winking" to "file:///cache/playful-winking.webp",
            "giggling" to "file:///cache/giggling.webp",
        )
        val parts = splitCardImageParts(
            text = """<img="smiling"><img="playful winking"><img="giggling"><img="unknown">""",
            imageAssets = assets,
            fallbackImage = "file:///cache/default.webp",
        ).orEmpty().filterIsInstance<UIMessagePart.Image>()

        assertEquals(
            listOf(
                "file:///cache/smiling.webp",
                "file:///cache/playful-winking.webp",
                "file:///cache/giggling.webp",
                "file:///cache/default.webp",
            ),
            parts.map { it.url },
        )
    }

    @Test
    fun matchesCharacterAssetNamesIgnoringIncidentalCaseAndWhitespace() {
        val assets = mapOf(
            "Playful  Winking" to "file:///cache/wink.webp",
            "smiling" to "file:///cache/smile.webp",
        )

        assertEquals("file:///cache/wink.webp", resolveCardImageAsset(assets, "playful winking "))
        assertEquals("file:///cache/smile.webp", resolveCardImageAsset(assets, "SMILING"))
        assertEquals(null, resolveCardImageAsset(assets, "not present"))
    }

    @Test
    fun matchesCharacterCardMetadataToRequestedNamesWithSpaces() {
        val names = listOf("smiling", "playful winking", "giggling")

        assertEquals("playful winking", matchingCharacterCardAssetName(names, "Playful Winking "))
        assertEquals(null, matchingCharacterCardAssetName(names, "unknown"))
    }

    @Test
    fun usesCardBackgroundWhenOldCardHasNoAssetMap() {
        val parts = splitCardImageParts(
            text = "<img=\"AidenComprian default\">\n본문",
            imageAssets = emptyMap(),
            fallbackImage = "file:///cache/card.png",
        ).orEmpty()

        assertTrue(parts[0] is UIMessagePart.Image)
        assertEquals("file:///cache/card.png", (parts[0] as UIMessagePart.Image).url)
    }

    @Test
    fun keepsPlaceholderWhenNoImageCanBeResolved() {
        val parts = splitCardImageParts(
            text = "<img=\"AidenComprian default\">\n본문",
            imageAssets = emptyMap(),
            fallbackImage = null,
        ).orEmpty()

        assertEquals("<img=\"AidenComprian default\">", (parts[0] as UIMessagePart.Text).text)
    }

    @Test
    fun splitsCardImagesAroundHtmlPanels() {
        val parts = splitCardImagePartsAcrossHtml(
            text = """
                <img="AidenComprian bowing">
                正文一

                <div>HTML 面板</div>

                <img="AidenComprian default">
                正文二
            """.trimIndent(),
            imageAssets = mapOf(
                "AidenComprian bowing" to "file:///cache/bowing.webp",
                "AidenComprian default" to "file:///cache/default.webp",
            ),
            fallbackImage = null,
        ).orEmpty()

        assertEquals(5, parts.size)
        assertEquals("file:///cache/bowing.webp", (parts[0] as UIMessagePart.Image).url)
        assertTrue((parts[1] as UIMessagePart.Text).text.contains("正文一"))
        assertEquals("<div>HTML 面板</div>", (parts[2] as UIMessagePart.Text).text)
        assertEquals("file:///cache/default.webp", (parts[3] as UIMessagePart.Image).url)
        assertTrue((parts[4] as UIMessagePart.Text).text.contains("正文二"))
        assertTrue(parts.filterIsInstance<UIMessagePart.Text>().none { it.text.contains("<img=") })
    }
}
