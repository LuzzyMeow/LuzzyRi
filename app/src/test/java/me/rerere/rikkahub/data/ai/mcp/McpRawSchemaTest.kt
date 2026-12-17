package me.rerere.rikkahub.data.ai.mcp

import io.modelcontextprotocol.kotlin.sdk.types.Tool as SdkTool
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McpRawSchemaTest {
    private val inputJson = """
        {
          "${'$'}schema": "https://json-schema.org/draft/2020-12/schema",
          "type": "object",
          "title": "SearchInput",
          "properties": {
            "query": {
              "type": "string",
              "minLength": 2,
              "maxLength": 20,
              "pattern": "^[a-z]+${'$'}",
              "format": "hostname"
            },
            "filter": {
              "type": "object",
              "properties": {
                "limit": {
                  "type": "integer",
                  "minimum": 1,
                  "maximum": 10
                }
              },
              "additionalProperties": false
            }
          },
          "required": ["query"],
          "additionalProperties": false,
          "minProperties": 1,
          "${'$'}defs": {
            "Name": {"type": "string", "minLength": 1}
          }
        }
    """.trimIndent()

    private val outputJson = """
        {
          "type": "object",
          "properties": {
            "result": {"type": "string"}
          },
          "additionalProperties": false
        }
    """.trimIndent()

    private fun parseSchema(text: String): ToolSchema =
        Json.decodeFromString<ToolSchema>(text)

    @Test
    fun `raw schema preserves root keywords defs and additionalProperties`() {
        val expected = Json.parseToJsonElement(inputJson).jsonObject
        val schema = parseSchema(inputJson)
        assertEquals(expected, schema.toRawSchema())
    }

    @Test
    fun `sdk tool preserves output schema`() {
        val sdkTool = SdkTool(
            name = "search",
            inputSchema = parseSchema(inputJson),
            outputSchema = parseSchema(outputJson),
        )
        assertEquals(Json.parseToJsonElement(inputJson).jsonObject, sdkTool.toRawInputSchema())
        assertEquals(Json.parseToJsonElement(outputJson).jsonObject, sdkTool.toRawOutputSchema())
    }

    @Test
    fun `tool refresh keeps raw schemas additionalProperties and stored enable state`() {
        val sdkTool = SdkTool(
            name = "search",
            description = "fresh description",
            inputSchema = parseSchema(inputJson),
            outputSchema = parseSchema(outputJson),
        )
        val merged = mergeTools(
            storedTools = listOf(McpTool(name = "search", enable = false)),
            serverTools = listOf(sdkTool),
        ).single()
        assertEquals(false, merged.enable)
        assertEquals("fresh description", merged.description)
        assertEquals(Json.parseToJsonElement(inputJson).jsonObject, merged.rawInputSchema)
        assertEquals(Json.parseToJsonElement(outputJson).jsonObject, merged.outputSchema)
        assertEquals(
            "false",
            merged.rawInputSchema?.get("additionalProperties")?.jsonPrimitive?.content,
        )
    }

    @Test
    fun `validator enforces root and nested additionalProperties false from raw schema`() {
        val schema = parseSchema(inputJson)
        val tool = McpTool(
            name = "search",
            inputSchema = schema.toSchema(),
            rawInputSchema = schema.toRawSchema(),
        )
        val rootExtra = McpSchemaTools.validate(
            schema = tool.inputSchema,
            arguments = Json.parseToJsonElement("""{"query":"abc","extra":true}"""),
            rawSchema = tool.rawInputSchema,
        )
        assertTrue(rootExtra.any { it.path == "$.extra" && it.code == "additional_property" })

        val nestedExtra = McpSchemaTools.validate(
            schema = tool.inputSchema,
            arguments = Json.parseToJsonElement("""{"query":"abc","filter":{"limit":2,"extra":1}}"""),
            rawSchema = tool.rawInputSchema,
        )
        assertTrue(nestedExtra.any { it.path == "$.filter.extra" && it.code == "additional_property" })
    }

    @Test
    fun `readable schema uses raw constraints including min max pattern and format`() {
        val schema = parseSchema(inputJson)
        val readable = McpSchemaTools.readable(schema.toSchema(), schema.toRawSchema())
        val query = readable.fields.single { it.path == "$.query" }
        assertEquals("^[a-z]+$", query.constraints["pattern"]?.jsonPrimitive?.content)
        assertEquals("hostname", query.constraints["format"]?.jsonPrimitive?.content)
        assertEquals(2, query.constraints["minLength"]?.jsonPrimitive?.int)
        assertEquals(20, query.constraints["maxLength"]?.jsonPrimitive?.int)

        val filter = readable.fields.single { it.path == "$.filter" }
        assertEquals(
            "false",
            (filter.constraints["additionalProperties"] as? kotlinx.serialization.json.JsonPrimitive)
                ?.content,
        )
        val limit = readable.fields.single { it.path == "$.filter.limit" }
        assertEquals(1, limit.constraints["minimum"]?.jsonPrimitive?.int)
        assertEquals(10, limit.constraints["maximum"]?.jsonPrimitive?.int)
    }

    @Test
    fun `raw input and output schemas survive tool serialization and old data stays compatible`() {
        val schema = parseSchema(inputJson)
        val output = parseSchema(outputJson)
        val tool = McpTool(
            name = "search",
            inputSchema = schema.toSchema(),
            rawInputSchema = schema.toRawSchema(),
            outputSchema = output.toRawSchema(),
        )
        val restored = JsonInstant.decodeFromString<McpTool>(JsonInstant.encodeToString(tool))
        assertEquals(schema.toRawSchema(), restored.rawInputSchema)
        assertEquals(output.toRawSchema(), restored.outputSchema)

        val legacy = JsonInstant.decodeFromString<McpTool>("""{"name":"legacy","enable":false}""")
        assertEquals("legacy", legacy.name)
        assertNull(legacy.rawInputSchema)
        assertNull(legacy.outputSchema)
    }
}
