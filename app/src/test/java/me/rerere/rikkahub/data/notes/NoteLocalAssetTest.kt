package me.rerere.rikkahub.data.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteLocalAssetTest {
    @Test
    fun `folder import finds and rewrites relative images and obsidian embeds`() {
        val markdown = """
            ![cover](assets/cover%20art.png)
            ![[assets/diagram.svg|Diagram]]
            ![remote](https://example.com/image.png)
            `![inline](assets/ignored.png)`
        """.trimIndent()
        val available = setOf("assets/cover art.png", "assets/diagram.svg")

        val found = NoteMarkdownParser.findLocalAssetPaths(
            markdown = markdown,
            noteDirectory = "",
            availablePaths = available,
        )
        assertEquals(listOf("assets/cover art.png", "assets/diagram.svg"), found)

        val rewritten = NoteMarkdownParser.rewriteLocalAssetLinks(
            markdown = markdown,
            noteDirectory = "",
            replacements = mapOf(
                "assets/cover art.png" to NoteLocalAssetReplacement(
                    uri = "luzzi-note://attachment/cover",
                    mime = "image/png",
                ),
                "assets/diagram.svg" to NoteLocalAssetReplacement(
                    uri = "luzzi-note://attachment/diagram",
                    mime = "image/svg+xml",
                ),
            ),
        )

        assertTrue(rewritten.contains("![cover](luzzi-note://attachment/cover)"))
        assertTrue(rewritten.contains("![Diagram](luzzi-note://attachment/diagram)"))
        assertTrue(rewritten.contains("https://example.com/image.png"))
        assertTrue(rewritten.contains("`![inline](assets/ignored.png)`"))
    }

    @Test
    fun `asset resolver stays inside the imported root`() {
        val found = NoteMarkdownParser.findLocalAssetPaths(
            markdown = "[escape](../../outside.png) [absolute](/tmp/file.png)",
            noteDirectory = "folder",
            availablePaths = setOf("outside.png"),
        )

        assertEquals(emptyList<String>(), found)
    }
}
