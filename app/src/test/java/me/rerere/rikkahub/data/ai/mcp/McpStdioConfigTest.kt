package me.rerere.rikkahub.data.ai.mcp

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import me.rerere.rikkahub.data.ai.tools.local.parseNewMcpServer
import me.rerere.rikkahub.data.ai.tools.local.validateMcpConfig
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class McpStdioConfigTest {
    private fun stdio(
        command: String = "node",
        args: List<String> = listOf("server.js"),
        env: List<Pair<String, String>> = emptyList(),
        cwd: String = "",
    ) = McpServerConfig.StdioTransportServer(
        commonOptions = McpCommonOptions(name = "local"),
        command = command,
        args = args,
        env = env,
        cwd = cwd,
    )

    @Test
    fun `stdio config survives json round trip`() {
        val original = stdio(env = listOf("MODE" to "test", "API_KEY" to "secret"), cwd = "/tmp")
        val encoded = JsonInstant.encodeToString<McpServerConfig>(original)
        val decoded = JsonInstant.decodeFromString<McpServerConfig>(encoded)
        assertEquals(original, decoded)
    }

    @Test
    fun `stdio parsing accepts command args env and cwd`() {
        val parsed = parseNewMcpServer(
            buildJsonObject {
                put("name", "local")
                put("transport", "stdio")
                put("command", "node")
                putJsonArray("args") { add(kotlinx.serialization.json.JsonPrimitive("server.js")) }
                putJsonObject("env") { put("MODE", "test") }
                put("cwd", "/data/local")
            }
        )
        val stdio = parsed as McpServerConfig.StdioTransportServer
        assertEquals("node", stdio.command)
        assertEquals(listOf("server.js"), stdio.args)
        assertEquals(listOf("MODE" to "test"), stdio.env)
        assertEquals("/data/local", stdio.cwd)
        assertTrue(validateMcpConfig(stdio).isEmpty())
    }

    @Test
    fun `stdio validation requires command`() {
        val issues = validateMcpConfig(stdio(command = ""))
        assertTrue(issues.any { it.field == "command" && it.code == "required" })
    }

    @Test
    fun `stdio connection key includes command args env and cwd`() {
        val base = stdio()
        assertNotEquals(base.connectionKey(), stdio(command = "python").connectionKey())
        assertNotEquals(base.connectionKey(), stdio(args = listOf("other.js")).connectionKey())
        assertNotEquals(base.connectionKey(), stdio(env = listOf("MODE" to "x")).connectionKey())
        assertNotEquals(base.connectionKey(), stdio(cwd = "/tmp").connectionKey())
    }

    @Test
    fun `sensitive env values are encrypted at rest and restored`() {
        val protector = object : McpSecretProtector {
            override fun protect(plaintext: String): String = "fwd:$plaintext"
            override fun unprotect(ciphertext: String): String = ciphertext.removePrefix("fwd:")
        }
        val original = stdio(env = listOf("API_KEY" to "secret", "MODE" to "test"))
        val encoded = McpSecretCodec.encodeForStorage(listOf(original), protector)
            .single() as McpServerConfig.StdioTransportServer
        assertEquals("MODE" to "test", encoded.env.first { it.first == "MODE" })
        assertTrue(encoded.env.first { it.first == "API_KEY" }.second.startsWith(MCP_ENCRYPTED_PREFIX))
        val decoded = McpSecretCodec.decodeForStorage(listOf(encoded), protector)
            .single() as McpServerConfig.StdioTransportServer
        assertEquals(original.env.toSet(), decoded.env.toSet())
    }
}
