package me.rerere.rikkahub.data.ai.rtk

import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.INVOKE_TOOL_TOOL_NAME
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.rikkahub.utils.JsonInstant

class RtkToolAdapterTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `shell json keeps keys and compresses stdout`() {
        val noisy = "\u001B[31m" + "same line\n".repeat(300)
        val input = """{"exitCode":0,"stdout":${JsonInstant.encodeToString(kotlinx.serialization.json.JsonPrimitive(noisy))},"stderr":""}"""
        val spill = tempFolder.newFolder("shell-outputs")
        val result = RtkToolAdapter.compress(
            "workspace_shell",
            listOf(UIMessagePart.Text(input)),
            spillDir = spill,
        )
        assertEquals(1, result.parts.size)
        val text = (result.parts.single() as UIMessagePart.Text).text
        val root = JsonInstant.parseToJsonElement(text).jsonObject
        assertEquals("0", root["exitCode"]?.jsonPrimitive?.content)
        assertTrue(root["rtk"]?.jsonPrimitive?.content == "compressed")
        assertTrue(text.toByteArray(Charsets.UTF_8).size < input.toByteArray(Charsets.UTF_8).size)
        assertTrue(result.originalPath != null)
    }

    @Test
    fun `search web is untouched`() {
        val input = """{"results":[${"x".repeat(600)}]}"""
        val result = RtkToolAdapter.compress("search_web", listOf(UIMessagePart.Text(input)), null)
        assertEquals(input, (result.parts.single() as UIMessagePart.Text).text)
        assertEquals(null, result.report)
    }

    @Test
    fun `non whitelisted tool is untouched even with spill`() {
        val input = "same line\n".repeat(1000)
        val spill = tempFolder.newFolder("whitelist-outputs")
        val result = RtkToolAdapter.compress(
            "workspace_read_file",
            listOf(UIMessagePart.Text(input)),
            spillDir = spill,
        )
        assertEquals(input, (result.parts.single() as UIMessagePart.Text).text)
        assertEquals(null, result.report)
        assertTrue(spill.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `lossy compression is skipped without spill capability`() {
        val input = "same line\n".repeat(1000)
        val result = RtkToolAdapter.compress(
            "mcp__test__tool",
            listOf(UIMessagePart.Text(input)),
            spillDir = null,
        )
        assertEquals(input, (result.parts.single() as UIMessagePart.Text).text)
        assertEquals(null, result.report)
        assertEquals(null, result.originalPath)
    }

    @Test
    fun `large compressed text spills original`() {
        val input = "same line\n".repeat(1000)
        val spill = tempFolder.newFolder("tool_outputs")
        val result = RtkToolAdapter.compress(
            "mcp__test__tool",
            listOf(UIMessagePart.Text(input)),
            spillDir = spill,
        )
        val text = (result.parts.single() as UIMessagePart.Text).text
        assertTrue(result.originalPath != null)
        assertTrue(text.contains("/tool_outputs/"))
        assertTrue(spill.listFiles()?.isNotEmpty() == true)
        val spilled = spill.listFiles()!!.single().readText()
        assertEquals(input, spilled)
    }

    @Test
    fun `hint that makes the result larger rolls back and removes spill`() {
        val input = "abc\nabc\nabc"
        val spill = tempFolder.newFolder("rollback-outputs")
        val result = RtkToolAdapter.compress(
            "mcp__test__tool",
            listOf(UIMessagePart.Text(input)),
            spillDir = spill,
            config = RtkConfig(minBytes = 1, maxBytes = 1024),
        )
        assertEquals(input, (result.parts.single() as UIMessagePart.Text).text)
        assertEquals(null, result.report)
        assertEquals(null, result.originalPath)
        assertTrue(spill.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun dynamic_wrappers_use_the_same_model_output_budget_as_native_calls() {
        val big = "x".repeat(40_000)
        val native = UIMessagePart.Tool(toolCallId = "native-search", toolName = "search_web", input = "{}", output = listOf(UIMessagePart.Text(big)))
        val wrapped = UIMessagePart.Tool(
            toolCallId = "wrapped-search",
            toolName = INVOKE_TOOL_TOOL_NAME,
            input = """{"name":"search_web","arguments":"{\"query\":\"weather\"}"}""",
            output = listOf(UIMessagePart.Text(big)),
        )
        val messages = listOf(me.rerere.ai.ui.UIMessage(role = me.rerere.ai.core.MessageRole.ASSISTANT, parts = listOf(native, wrapped)))
        val capped = messages.capModelToolOutputs(maxBytes = 1_024).single()
        val outputs = capped.parts.filterIsInstance<UIMessagePart.Tool>().map { (it.output.single() as UIMessagePart.Text).text }
        assertEquals(outputs[0], outputs[1])
        assertTrue(outputs.all { it.toByteArray(Charsets.UTF_8).size <= 1_024 })
        assertEquals(big, (messages.single().parts[1] as UIMessagePart.Tool).output.single().let { (it as UIMessagePart.Text).text })
    }

    @Test
    fun `model budget caps search and bilibili copies without changing originals`() {
        val big = "x".repeat(40_000)
        val searchTool = UIMessagePart.Tool(
            toolCallId = "search-1",
            toolName = "search_web",
            input = "{}",
            output = listOf(UIMessagePart.Text(big)),
        )
        val biliTool = UIMessagePart.Tool(
            toolCallId = "bili-1",
            toolName = "bilibili_dynamic_get",
            input = "{}",
            output = listOf(UIMessagePart.Text(big)),
        )
        val shellTool = UIMessagePart.Tool(
            toolCallId = "shell-1",
            toolName = "workspace_shell",
            input = "{}",
            output = listOf(UIMessagePart.Text(big)),
        )
        val message = me.rerere.ai.ui.UIMessage(
            role = me.rerere.ai.core.MessageRole.ASSISTANT,
            parts = listOf(searchTool, biliTool, shellTool),
        )

        val capped = listOf(message).capModelToolOutputs(maxBytes = 1_024).single()
        val cappedSearch = (capped.parts[0] as UIMessagePart.Tool).output.single() as UIMessagePart.Text
        val cappedBili = (capped.parts[1] as UIMessagePart.Tool).output.single() as UIMessagePart.Text
        val cappedShell = (capped.parts[2] as UIMessagePart.Tool).output.single() as UIMessagePart.Text

        assertTrue(cappedSearch.text.toByteArray(Charsets.UTF_8).size <= 1_024)
        assertTrue(cappedSearch.text.contains("truncated for model context"))
        assertTrue(cappedBili.text.toByteArray(Charsets.UTF_8).size <= 1_024)
        assertEquals(big, cappedShell.text)
        // 原消息/UI 数据保持不变
        assertEquals(big, (message.parts[0] as UIMessagePart.Tool).output.single().let {
            (it as UIMessagePart.Text).text
        })
    }
}
