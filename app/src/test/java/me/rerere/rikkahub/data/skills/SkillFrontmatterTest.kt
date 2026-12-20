package me.rerere.rikkahub.data.skills

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SkillFrontmatterTest {
    @Test
    fun `nested metadata round trips and patch keeps unknown frontmatter and body bytes`() {
        val content = "---\r\n" +
            "name: meta-skill\r\n" +
            "description: \"old\"\r\n" +
            "license: MIT\r\n" +
            "category: tools\r\n" +
            "tags: [alpha, beta]\r\n" +
            "unknown_top: keep-me-verbatim\r\n" +
            "metadata:\r\n" +
            "  version: \"2.1.0\"\r\n" +
            "  nested:\r\n" +
            "    keep: kept\r\n" +
            "    removeMe: bye\r\n" +
            "---\r\n\r\n" +
            "# Body\r\n\r\nline 1\r\nline 2\r\n"

        val parsed = SkillFrontmatterParser.parse(content)
        assertEquals("MIT", parsed["license"])
        assertEquals("tools", parsed["category"])
        assertEquals(listOf("alpha", "beta"), parsed.getStringList("tags"))
        assertEquals("2.1.0", parsed.metadataVersion())

        val validation = SkillDocumentValidator.inspect(content)
        assertTrue(validation.issues.toString(), validation.valid)
        assertEquals("2.1.0", validation.version)
        assertEquals("MIT", validation.license)
        assertEquals(listOf("alpha", "beta"), validation.tags)
        assertEquals("keep-me-verbatim", validation.frontmatter["unknown_top"])

        val patched = SkillDocumentEditor.patch(
            content = content,
            description = "new description",
            metadataPatch = mapOf(
                "newKey" to "added",
                "nested" to mapOf(
                    "removeMe" to null,
                    "version" to "2.2.0",
                ),
            ),
        )
        assertTrue(patched.contains("\r\n"))
        assertTrue(patched.contains("unknown_top: keep-me-verbatim"))
        assertTrue(patched.endsWith("# Body\r\n\r\nline 1\r\nline 2\r\n"))

        val after = SkillDocumentValidator.inspect(patched)
        assertTrue(after.issues.toString(), after.valid)
        assertEquals("new description", after.description)
        assertEquals("2.1.0", after.version)
        assertEquals("kept", after.metadata.get("nested").let { (it as Map<*, *>)["keep"] })
        assertEquals("2.2.0", after.metadata.get("nested").let { (it as Map<*, *>)["version"] })
        assertFalse(after.metadata.get("nested").let { (it as Map<*, *>).containsKey("removeMe") })
        assertEquals("added", after.metadata["newKey"])
        assertEquals("keep-me-verbatim", after.frontmatter["unknown_top"])
    }

    @Test
    fun `replace metadata removes only the metadata block and keeps top level fields`() {
        val content = """
            ---
            name: replace-test
            description: desc
            unknown:
              nested: value
            metadata:
              old: true
              nested:
                a: b
            tags:
            - one
            - two
            ---
            body
        """.trimIndent()

        val patched = SkillDocumentEditor.patch(
            content = content,
            replaceMetadata = mapOf("version" to "3.0.0", "fresh" to mapOf("x" to 2)),
            tags = emptyList(),
        )
        val after = SkillDocumentValidator.inspect(patched)
        assertTrue(after.issues.toString(), after.valid)
        assertTrue(after.frontmatter.containsKey("unknown"))
        assertEquals("3.0.0", after.version)
        assertFalse(after.metadata.containsKey("old"))
        assertEquals(2, after.metadata["fresh"].let { (it as Map<*, *>)["x"] })
        assertFalse(after.frontmatter.containsKey("tags"))
        assertTrue(patched.endsWith("---\nbody"))
    }

    @Test
    fun `metadata depth size and types are validated`() {
        var deep: Map<String, Any?> = mapOf("leaf" to "x")
        repeat(9) { index -> deep = mapOf("level$index" to deep) }
        val deepContent = SkillFrontmatterParser.compose(
            mapOf(
                "name" to "deep",
                "description" to "desc",
                "metadata" to deep,
            ),
            "body",
        )
        val deepValidation = SkillDocumentValidator.inspect(deepContent)
        assertFalse(deepValidation.valid)
        assertTrue(deepValidation.issues.any { it.code == "metadata_too_deep" })

        val largeContent = SkillFrontmatterParser.compose(
            mapOf(
                "name" to "large",
                "description" to "desc",
                "metadata" to mapOf("blob" to "x".repeat(SkillValidator.MAX_METADATA_BYTES + 1)),
            ),
            "body",
        )
        val largeValidation = SkillDocumentValidator.inspect(largeContent)
        assertFalse(largeValidation.valid)
        assertTrue(largeValidation.issues.any { it.code == "metadata_too_large" })
    }
}
