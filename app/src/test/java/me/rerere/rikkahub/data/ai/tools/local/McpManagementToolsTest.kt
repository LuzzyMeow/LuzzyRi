package me.rerere.rikkahub.data.ai.tools.local

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.mcp.MCP_MASKED_SECRET
import me.rerere.rikkahub.data.ai.mcp.McpCommonOptions
import me.rerere.rikkahub.data.ai.mcp.McpConnectionTestResult
import me.rerere.rikkahub.data.ai.mcp.McpFailure
import me.rerere.rikkahub.data.ai.mcp.McpOAuthState
import me.rerere.rikkahub.data.ai.mcp.McpSecretPolicy
import me.rerere.rikkahub.data.ai.mcp.McpServerArchive
import me.rerere.rikkahub.data.ai.mcp.McpServerConfig
import me.rerere.rikkahub.data.ai.mcp.McpStatus
import me.rerere.rikkahub.data.ai.mcp.McpTool
import me.rerere.rikkahub.data.ai.mcp.serverUrl
import me.rerere.rikkahub.data.ai.mcp.toSchema
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class McpManagementToolsTest {
    private class FakeSelfResourceStore(initial: Settings) : SelfResourceStore {
        override val ownerId: Uuid = initial.assistantId
        var settings: Settings = initial

        override suspend fun readSettings(): Settings = settings

        override suspend fun update(transform: (Settings, Assistant) -> Settings): Settings {
            val owner = owner(settings)
            settings = transform(settings, owner)
            return settings
        }
    }

    private class FakeMcpBackend(
        val store: FakeSelfResourceStore,
    ) : McpToolBackend {
        val statuses = mutableMapOf<Uuid, McpStatus>()
        val archives = linkedMapOf<String, McpServerArchive>()
        var connectionResult = McpConnectionTestResult(success = true, durationMs = 12, toolNames = listOf("search"))
        var lastTestedConfig: McpServerConfig? = null
        private var archiveSequence = 0

        override suspend fun listBound(): List<McpServerConfig> {
            val owner = store.owner(store.settings)
            return store.settings.mcpServers.filter { it.id in owner.mcpServers }
        }

        override suspend fun readBound(id: Uuid): McpServerConfig {
            val owner = store.owner(store.settings)
            requireMcpBound(owner, id)
            return store.settings.mcpServers.firstOrNull { it.id == id }
                ?: toolFailure("not_found", "未找到 MCP 服务器")
        }

        override suspend fun findByName(name: String, excludeId: Uuid?): McpServerConfig? =
            store.settings.mcpServers.firstOrNull {
                it.id != excludeId && it.commonOptions.name.equals(name, ignoreCase = true)
            }

        override suspend fun createAndBind(config: McpServerConfig): McpServerConfig {
            val settings = store.settings
            val owner = store.owner(settings)
            if (settings.mcpServers.any { it.id == config.id }) {
                toolFailure("already_exists", "同 ID MCP 服务器已存在")
            }
            if (settings.mcpServers.any { it.commonOptions.name.equals(config.commonOptions.name, true) }) {
                toolFailure("already_exists", "同名 MCP 服务器已存在")
            }
            store.settings = settings.copy(
                mcpServers = settings.mcpServers + config,
                assistants = settings.assistants.map {
                    if (it.id == owner.id) it.copy(mcpServers = it.mcpServers + config.id) else it
                },
            )
            return config
        }

        override suspend fun updateBound(
            id: Uuid,
            transform: (McpServerConfig) -> McpServerConfig,
        ): McpBoundMutation {
            val settings = store.settings
            val owner = store.owner(settings)
            requireMcpBound(owner, id)
            val before = settings.mcpServers.firstOrNull { it.id == id }
                ?: toolFailure("not_found", "未找到 MCP 服务器")
            val after = transform(before)
            if (settings.mcpServers.any {
                    it.id != id && it.commonOptions.name.equals(after.commonOptions.name, true)
                }
            ) {
                toolFailure("already_exists", "同名 MCP 服务器已存在")
            }
            store.settings = settings.copy(
                mcpServers = settings.mcpServers.map { if (it.id == id) after else it },
            )
            return McpBoundMutation(before, after)
        }

        override suspend fun deleteBound(
            id: Uuid,
            dryRun: Boolean,
            expectedRevision: String?,
        ): McpBoundDeletion {
            val settings = store.settings
            val owner = store.owner(settings)
            requireMcpBound(owner, id)
            val server = settings.mcpServers.firstOrNull { it.id == id }
                ?: toolFailure("not_found", "未找到 MCP 服务器")
            requireExpectedRevision(server, expectedRevision)
            val otherRefs = settings.assistants
                .filter { it.id != owner.id && id in it.mcpServers }
                .map(::assistantReference)
            if (otherRefs.isNotEmpty()) {
                toolFailure("resource_in_use", "仍被其他角色绑定")
            }
            val boundIds = settings.assistants.filter { id in it.mcpServers }.map { it.id }
            val deletion = McpBoundDeletion(
                server = server,
                affectedAssistants = listOf(assistantReference(owner)),
                otherReferences = otherRefs,
                toolCount = server.commonOptions.tools.size,
                boundAssistantIds = boundIds,
                revision = server.configFingerprint(),
            )
            if (!dryRun) {
                store.settings = settings.copy(
                    mcpServers = settings.mcpServers.filterNot { it.id == id },
                    assistants = settings.assistants.map { it.copy(mcpServers = it.mcpServers - id) },
                )
            }
            return deletion
        }

        override suspend fun testConnection(config: McpServerConfig): McpConnectionTestResult {
            lastTestedConfig = config
            return connectionResult
        }

        override suspend fun refreshTools(id: Uuid) = Unit

        override fun status(id: Uuid): McpStatus = statuses[id] ?: McpStatus.Connected

        override fun statusUpdatedAt(id: Uuid): Long? = 1234L

        override suspend fun archiveServer(
            server: McpServerConfig,
            boundAssistantIds: List<Uuid>,
        ): String {
            val archiveId = "archive-${++archiveSequence}"
            archives[archiveId] = McpServerArchive(
                archiveId = archiveId,
                createdAt = 1_700_000_000_000L + archiveSequence,
                server = server,
                boundAssistantIds = boundAssistantIds,
            )
            return archiveId
        }

        override suspend fun listArchives(): List<McpServerArchive> = archives.values.toList()

        override suspend fun loadArchive(archiveId: String): McpServerArchive? = archives[archiveId]

        override suspend fun removeArchive(archiveId: String): Boolean = archives.remove(archiveId) != null

        override suspend fun restoreArchive(
            archive: McpServerArchive,
            newName: String,
            bind: Boolean,
        ): McpArchiveRestore {
            val settings = store.settings
            val owner = store.owner(settings)
            if (settings.mcpServers.any { it.commonOptions.name.equals(newName, true) }) {
                toolFailure("already_exists", "同名 MCP 服务器已存在")
            }
            val config = when (val server = archive.server) {
                is McpServerConfig.SseTransportServer -> server.copy(
                    id = Uuid.random(),
                    commonOptions = server.commonOptions.copy(name = newName),
                )
                is McpServerConfig.StreamableHTTPServer -> server.copy(
                    id = Uuid.random(),
                    commonOptions = server.commonOptions.copy(name = newName),
                )
                is McpServerConfig.StdioTransportServer -> server.copy(
                    id = Uuid.random(),
                    commonOptions = server.commonOptions.copy(name = newName),
                )
            }
            val archivedExisting = archive.boundAssistantIds.filter { id ->
                settings.assistants.any { it.id == id }
            }.toSet()
            val targetIds = if (!bind) emptySet() else if (archivedExisting.isNotEmpty()) archivedExisting else setOf(owner.id)
            val bound = settings.assistants.filter { it.id in targetIds }.map(::assistantReference)
            store.settings = settings.copy(
                mcpServers = settings.mcpServers + config,
                assistants = settings.assistants.map {
                    if (it.id in targetIds) it.copy(mcpServers = it.mcpServers + config.id) else it
                },
            )
            return McpArchiveRestore(config, bound)
        }
    }

    private fun server(
        id: Uuid = Uuid.random(),
        name: String = "Alpha",
        url: String = "https://example.com/mcp?token=url-secret&mode=1#frag",
        headers: List<Pair<String, String>> = listOf(
            "X-Goog-Api-Key" to "header-secret",
            "X-Trace" to "trace-public",
        ),
        oauth: McpOAuthState? = McpOAuthState(
            enabled = true,
            clientId = "client-id",
            clientSecret = "client-secret",
            accessToken = "access-token",
            refreshToken = "refresh-token",
            authorizationEndpoint = "https://auth.example.com/authorize",
            tokenEndpoint = "https://auth.example.com/token",
            redirectUri = "http://localhost:8765/callback",
        ),
        tools: List<McpTool> = listOf(
            McpTool(name = "search", enable = false, description = "search tool"),
            McpTool(name = "fetch", enable = true, description = "fetch tool"),
        ),
    ): McpServerConfig = McpServerConfig.StreamableHTTPServer(
        id = id,
        commonOptions = McpCommonOptions(
            name = name,
            headers = headers,
            oauth = oauth,
            tools = tools,
        ),
        url = url,
    )

    private fun setup(
        servers: List<McpServerConfig>,
    ): Triple<FakeSelfResourceStore, FakeMcpBackend, Map<String, Tool>> {
        val ownerId = Uuid.random()
        val owner = Assistant(
            id = ownerId,
            name = "Owner",
            localTools = listOf(LocalToolOption.PresetToolManagement),
            mcpServers = servers.map { it.id }.toSet(),
        )
        val store = FakeSelfResourceStore(
            Settings(
                assistantId = ownerId,
                assistants = listOf(owner),
                mcpServers = servers,
            ),
        )
        val backend = FakeMcpBackend(store)
        val tools = mcpTools(store, backend).associateBy { it.name }
        return Triple(store, backend, tools)
    }

    private suspend fun Map<String, Tool>.call(
        name: String,
        args: JsonObject = JsonObject(emptyMap()),
    ): JsonObject {
        val text = getValue(name).execute(args)
            .filterIsInstance<UIMessagePart.Text>()
            .single()
            .text
        return Json.parseToJsonElement(text).jsonObject
    }

    private fun obj(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    @Test
    fun `schemas expose update core fields batch item fields and concurrency fields`() {
        val (_, _, tools) = setup(emptyList())
        val updateSchema = tools.getValue("mcp_update").parameters() as InputSchema.Obj
        listOf("name", "url", "transport", "enabled", "expected_revision", "expected_fingerprint")
            .forEach { key -> assertTrue("mcp_update missing $key", key in updateSchema.properties) }

        val batchSchema = tools.getValue("mcp_tool_batch_update").parameters() as InputSchema.Obj
        val item = batchSchema.properties.getValue("updates").jsonObject
            .getValue("items").jsonObject
        val itemProperties = item.getValue("properties").jsonObject
        assertTrue("tool_name" in itemProperties)
        assertTrue("enabled" in itemProperties)
        assertTrue("expected_revision" in batchSchema.properties)
        assertTrue("expected_fingerprint" in batchSchema.properties)
    }

    @Test
    fun `expected revision rejects stale update delete unbind and batch writes`() = runBlocking {
        val alpha = server()
        val (store, backend, tools) = setup(listOf(alpha))
        val initialRevision = tools.call("mcp_get", obj("""{"server_id":"${alpha.id}"}"""))
            .getValue("server").jsonObject
            .getValue("revision").jsonPrimitive.content

        val staleUpdate = tools.call(
            "mcp_update",
            obj(
                """
                {"server_id":"${alpha.id}","name":"Changed","expected_revision":"deadbeef"}
                """.trimIndent(),
            ),
        )
        assertFalse(staleUpdate.getValue("ok").jsonPrimitive.content.toBoolean())
        assertEquals("conflict", staleUpdate.getValue("code").jsonPrimitive.content)
        assertEquals("Alpha", store.settings.mcpServers.single().commonOptions.name)

        val updated = tools.call(
            "mcp_update",
            obj(
                """
                {"server_id":"${alpha.id}","name":"AlphaTwo","expected_revision":"$initialRevision"}
                """.trimIndent(),
            ),
        )
        assertTrue(updated.getValue("ok").jsonPrimitive.content.toBoolean())
        val updatedRevision = updated.getValue("revision").jsonPrimitive.content

        val staleBatch = tools.call(
            "mcp_tool_batch_update",
            obj(
                """
                {
                  "server_id":"${alpha.id}",
                  "expected_revision":"wrong",
                  "updates":[{"tool_name":"search","enabled":true}]
                }
                """.trimIndent(),
            ),
        )
        assertEquals("conflict", staleBatch.getValue("code").jsonPrimitive.content)

        val batch = tools.call(
            "mcp_tool_batch_update",
            obj(
                """
                {
                  "server_id":"${alpha.id}",
                  "expected_revision":"$updatedRevision",
                  "updates":[{"tool_name":"search","enabled":true}]
                }
                """.trimIndent(),
            ),
        )
        assertTrue(batch.getValue("ok").jsonPrimitive.content.toBoolean())
        assertTrue(store.settings.mcpServers.single().commonOptions.tools.first { it.name == "search" }.enable)
        val batchRevision = batch.getValue("revision").jsonPrimitive.content

        val staleUnbind = tools.call(
            "mcp_unbind",
            obj("""{"server_id":"${alpha.id}","expected_revision":"wrong"}"""),
        )
        assertEquals("conflict", staleUnbind.getValue("code").jsonPrimitive.content)
        assertTrue(alpha.id in store.owner(store.settings).mcpServers)

        val staleDelete = tools.call(
            "mcp_delete",
            obj("""{"server_id":"${alpha.id}","expected_revision":"wrong"}"""),
        )
        assertEquals("conflict", staleDelete.getValue("code").jsonPrimitive.content)
        assertEquals(1, store.settings.mcpServers.size)
        assertNotNull(batchRevision)
    }

    @Test
    fun `dry run create and copy report already exists while unbind reports real bound state`() = runBlocking {
        val alpha = server()
        val (_, _, tools) = setup(listOf(alpha))

        val duplicateCreate = tools.call(
            "mcp_create",
            obj("""{"name":"Alpha","url":"https://example.com/other","dry_run":true}"""),
        )
        assertFalse(duplicateCreate.getValue("ok").jsonPrimitive.content.toBoolean())
        assertEquals("already_exists", duplicateCreate.getValue("code").jsonPrimitive.content)
        assertTrue(duplicateCreate.getValue("dry_run").jsonPrimitive.content.toBoolean())

        val duplicateCopy = tools.call(
            "mcp_copy",
            obj("""{"server_id":"${alpha.id}","new_name":"Alpha","dry_run":true}"""),
        )
        assertEquals("already_exists", duplicateCopy.getValue("code").jsonPrimitive.content)
        assertTrue(duplicateCopy.getValue("dry_run").jsonPrimitive.content.toBoolean())

        val dryUnbind = tools.call(
            "mcp_unbind",
            obj("""{"server_id":"${alpha.id}","dry_run":true}"""),
        )
        assertTrue(dryUnbind.getValue("ok").jsonPrimitive.content.toBoolean())
        assertTrue(dryUnbind.getValue("bound").jsonPrimitive.content.toBoolean())
        assertFalse(dryUnbind.getValue("unbound").jsonPrimitive.content.toBoolean())
        val afterPreview = dryUnbind.getValue("after_preview").jsonObject
        assertFalse(afterPreview.getValue("bound").jsonPrimitive.content.toBoolean())

        val actualUnbind = tools.call(
            "mcp_unbind",
            obj("""{"server_id":"${alpha.id}","dry_run":false}"""),
        )
        assertTrue(actualUnbind.getValue("unbound").jsonPrimitive.content.toBoolean())
        assertFalse(actualUnbind.getValue("bound").jsonPrimitive.content.toBoolean())
    }

    @Test
    fun `connection test overrides never report saved connected status on failure`() = runBlocking {
        val alpha = server()
        val (_, backend, tools) = setup(listOf(alpha))
        backend.statuses[alpha.id] = McpStatus.Connected
        backend.connectionResult = McpConnectionTestResult(
            success = false,
            durationMs = 9,
            failure = McpFailure(
                category = "permission_error",
                message = "HTTP 403 Forbidden override-secret url-secret",
                retryable = false,
            ),
        )

        val result = tools.call(
            "mcp_test_connection",
            obj(
                """
                {
                  "server_id":"${alpha.id}",
                  "headers":{"X-Goog-Api-Key":"override-secret"}
                }
                """.trimIndent(),
            ),
        )
        assertFalse(result.getValue("ok").jsonPrimitive.content.toBoolean())
        assertEquals("failed", result.getValue("connection_status").jsonPrimitive.content)
        assertEquals("connected", result.getValue("saved_server_status").jsonPrimitive.content)
        assertEquals("permission_error", result.getValue("failure").jsonObject.getValue("category").jsonPrimitive.content)
        assertFalse(result.toString().contains("override-secret"))
        assertFalse(result.toString().contains("url-secret"))
        assertEquals(
            "override-secret",
            backend.lastTestedConfig!!.commonOptions.headers
                .first { it.first == "X-Goog-Api-Key" }.second,
        )

        val conflict = tools.call(
            "mcp_test_connection",
            obj(
                """
                {
                  "server_id":"${alpha.id}",
                  "overrides":{"headers":{"X-Trace":"a"}},
                  "headers":{"X-Trace":"b"}
                }
                """.trimIndent(),
            ),
        )
        assertEquals("invalid_argument", conflict.getValue("code").jsonPrimitive.content)
    }

    @Test
    fun `validate call enforces raw additionalProperties and redacts nested arguments`() = runBlocking {
        val rawSchema = Json.parseToJsonElement(
            """
            {
              "type":"object",
              "properties":{
                "query":{"type":"string","minLength":2,"format":"hostname"},
                "options":{
                  "type":"object",
                  "properties":{"limit":{"type":"integer"}}
                }
              },
              "required":["query"],
              "additionalProperties":false
            }
            """.trimIndent(),
        ).jsonObject
        val inputSchema = io.modelcontextprotocol.kotlin.sdk.types.ToolSchema(
            properties = rawSchema["properties"]!!.jsonObject,
            required = listOf("query"),
        ).toSchema()
        val alpha = server(
            tools = listOf(
                McpTool(
                    name = "search",
                    enable = true,
                    inputSchema = inputSchema,
                    rawInputSchema = rawSchema,
                ),
            ),
        )
        val (_, _, tools) = setup(listOf(alpha))
        val response = tools.call(
            "mcp_tool_validate_call",
            obj(
                """
                {
                  "server_id":"${alpha.id}",
                  "tool_name":"search",
                  "arguments":{
                    "query":"abc",
                    "extra":1,
                    "options":{"limit":2,"password":"pw-secret","token":"tok-secret"}
                  }
                }
                """.trimIndent(),
            ),
        )
        assertFalse(response.getValue("valid").jsonPrimitive.content.toBoolean())
        val errors = response.getValue("errors").jsonArray
        assertTrue(
            errors.any {
                it.jsonObject.getValue("path").jsonPrimitive.content == "$.extra" &&
                    it.jsonObject.getValue("code").jsonPrimitive.content == "additional_property"
            },
        )
        val preview = response.getValue("request_preview").jsonObject
        val previewArguments = preview.getValue("arguments").jsonObject
        assertEquals(
            MCP_MASKED_SECRET,
            previewArguments.getValue("options").jsonObject.getValue("password").jsonPrimitive.content,
        )
        assertEquals(
            MCP_MASKED_SECRET,
            previewArguments.getValue("options").jsonObject.getValue("token").jsonPrimitive.content,
        )
        assertTrue(preview.getValue("redacted_fields").jsonArray.isNotEmpty())
        assertFalse(response.toString().contains("pw-secret"))
        assertFalse(response.toString().contains("tok-secret"))
        assertTrue(response.getValue("warnings").jsonArray.isEmpty())

        val detail = tools.call(
            "mcp_tool_get",
            obj("""{"server_id":"${alpha.id}","tool_name":"search"}"""),
        ).getValue("tool").jsonObject
        assertEquals(
            "false",
            detail.getValue("input_schema").jsonObject
                .getValue("additionalProperties").jsonPrimitive.content,
        )
        val readableQuery = detail.getValue("parameters_readable").jsonArray
            .map { it.jsonObject }
            .single { it.getValue("path").jsonPrimitive.content == "$.query" }
        assertEquals(
            "hostname",
            readableQuery.getValue("constraints").jsonObject.getValue("format").jsonPrimitive.content,
        )
    }

    @Test
    fun `export and overwrite import preserve credentials url fragment and tool states`() = runBlocking {
        val alpha = server()
        val (store, _, tools) = setup(listOf(alpha))

        val exported = tools.call("mcp_export", obj("""{"server_id":"${alpha.id}"}"""))
        val packageObject = exported.getValue("package").jsonObject
        val packageText = packageObject.toString()
        listOf("header-secret", "url-secret", "client-secret", "access-token", "refresh-token")
            .forEach { secret -> assertFalse("export leaked $secret", packageText.contains(secret)) }
        assertTrue(packageObject.getValue("url").jsonPrimitive.content.endsWith("#frag"))
        assertTrue(packageObject.getValue("url").jsonPrimitive.content.contains("token=$MCP_MASKED_SECRET"))
        assertTrue(packageObject.getValue("redacted_headers").jsonArray.any {
            it.jsonPrimitive.content == "X-Goog-Api-Key"
        })
        val searchState = packageObject.getValue("tool_states").jsonArray
            .map { it.jsonObject }
            .single { it.getValue("name").jsonPrimitive.content == "search" }
        assertFalse(searchState.getValue("enabled").jsonPrimitive.content.toBoolean())

        val dryRun = tools.call(
            "mcp_import",
            obj(
                """
                {"package":$packageObject,"overwrite":true,"dry_run":true}
                """.trimIndent(),
            ),
        )
        assertTrue(dryRun.getValue("valid").jsonPrimitive.content.toBoolean())
        assertTrue(dryRun.getValue("would_overwrite").jsonPrimitive.content.toBoolean())
        assertTrue(dryRun.getValue("warnings").jsonArray.isNotEmpty())
        assertFalse(dryRun.toString().contains("header-secret"))
        assertFalse(dryRun.toString().contains("url-secret"))

        val imported = tools.call(
            "mcp_import",
            obj(
                """
                {"package":$packageObject,"overwrite":true,"bind":true}
                """.trimIndent(),
            ),
        )
        assertTrue(imported.getValue("ok").jsonPrimitive.content.toBoolean())
        assertTrue(imported.getValue("bound").jsonPrimitive.content.toBoolean())
        val stored = store.settings.mcpServers.single()
        assertEquals(
            "header-secret",
            stored.commonOptions.headers.first { it.first == "X-Goog-Api-Key" }.second,
        )
        assertEquals("trace-public", stored.commonOptions.headers.first { it.first == "X-Trace" }.second)
        assertEquals("url-secret", McpSecretPolicy.queryValue(stored.serverUrl, "token"))
        assertTrue(stored.serverUrl.endsWith("#frag"))
        assertEquals("client-secret", stored.commonOptions.oauth?.clientSecret)
        assertEquals("access-token", stored.commonOptions.oauth?.accessToken)
        assertEquals("refresh-token", stored.commonOptions.oauth?.refreshToken)
        assertFalse(stored.commonOptions.tools.first { it.name == "search" }.enable)
        assertTrue(stored.commonOptions.tools.first { it.name == "fetch" }.enable)
        assertFalse(imported.toString().contains("header-secret"))
        assertFalse(imported.toString().contains("url-secret"))

        val overridden = tools.call(
            "mcp_import",
            obj(
                """
                {
                  "package":$packageObject,
                  "overwrite":true,
                  "dry_run":true,
                  "url":"https://override.example/mcp?token=new-secret#frag"
                }
                """.trimIndent(),
            ),
        )
        assertTrue(overridden.getValue("valid").jsonPrimitive.content.toBoolean())
        assertTrue(overridden.getValue("url_overridden").jsonPrimitive.content.toBoolean())
        assertEquals(
            "https://override.example/mcp?token=$MCP_MASKED_SECRET#frag",
            overridden.getValue("preview").jsonObject.getValue("url").jsonPrimitive.content,
        )

        val newImport = tools.call(
            "mcp_import",
            obj(
                """
                {"package":$packageObject,"target_name":"Beta","overwrite":false,"dry_run":true}
                """.trimIndent(),
            ),
        )
        assertFalse(newImport.getValue("valid").jsonPrimitive.content.toBoolean())
        assertTrue(
            newImport.getValue("validation").jsonArray.any {
                it.jsonObject.getValue("code").jsonPrimitive.content == "placeholder"
            },
        )
    }

    @Test
    fun `delete archives full config and restore recovers config and binding without leaking secrets`() = runBlocking {
        val alpha = server()
        val (store, backend, tools) = setup(listOf(alpha))

        val deleted = tools.call("mcp_delete", obj("""{"server_id":"${alpha.id}"}"""))
        assertTrue(deleted.getValue("archived").jsonPrimitive.content.toBoolean())
        val archiveId = deleted.getValue("archive_id").jsonPrimitive.content
        assertTrue(store.settings.mcpServers.isEmpty())
        assertEquals(1, backend.archives.size)
        listOf("header-secret", "url-secret", "client-secret", "access-token").forEach {
            assertFalse("delete output leaked $it", deleted.toString().contains(it))
        }

        val listed = tools.call("mcp_archive_list")
        assertEquals("1", listed.getValue("count").jsonPrimitive.content)
        assertFalse(listed.toString().contains("enc:"))
        assertFalse(listed.toString().contains("header-secret"))

        val dryRestore = tools.call(
            "mcp_restore",
            obj("""{"archive_id":"$archiveId","dry_run":true}"""),
        )
        assertTrue(dryRestore.getValue("would_restore").jsonPrimitive.content.toBoolean())
        assertTrue(dryRestore.getValue("validation").jsonArray.isEmpty())
        assertFalse(dryRestore.toString().contains("header-secret"))

        val restored = tools.call(
            "mcp_restore",
            obj("""{"archive_id":"$archiveId","bind":true}"""),
        )
        assertTrue(restored.getValue("restored").jsonPrimitive.content.toBoolean())
        assertTrue(restored.getValue("bound").jsonPrimitive.content.toBoolean())
        assertTrue(restored.getValue("archive_removed").jsonPrimitive.content.toBoolean())
        val restoredServer = store.settings.mcpServers.single()
        assertNotEquals(alpha.id, restoredServer.id)
        assertEquals(alpha.commonOptions.name, restoredServer.commonOptions.name)
        assertEquals("header-secret", restoredServer.commonOptions.headers.first { it.first == "X-Goog-Api-Key" }.second)
        assertEquals("url-secret", McpSecretPolicy.queryValue(restoredServer.serverUrl, "token"))
        assertTrue(restoredServer.id in store.owner(store.settings).mcpServers)
        assertFalse(restored.toString().contains("header-secret"))

        assertTrue(tools.call("mcp_archive_list").getValue("archives").jsonArray.isEmpty())
    }

    @Test
    fun `list output redacts short status secrets and classifies permission and auth errors`() = runBlocking {
        val alpha = server(headers = listOf("X-Goog-Api-Key" to "z9"))
        val (_, backend, tools) = setup(listOf(alpha))
        backend.statuses[alpha.id] = McpStatus.Error(
            message = "HTTP 401 Unauthorized z9",
            detail = "stack z9",
        )
        val listed = tools.call("mcp_list")
        val error = listed.getValue("servers").jsonArray.single().jsonObject
            .getValue("connection").jsonObject
            .getValue("error").jsonObject
        assertEquals("auth_error", error.getValue("category").jsonPrimitive.content)
        assertFalse(listed.toString().contains("z9"))

        backend.statuses[alpha.id] = McpStatus.Error(
            message = "HTTP 403 Forbidden z9",
            detail = null,
        )
        val permission = tools.call("mcp_list")
            .getValue("servers").jsonArray.single().jsonObject
            .getValue("connection").jsonObject
            .getValue("error").jsonObject
        assertEquals("permission_error", permission.getValue("category").jsonPrimitive.content)
    }

    @Test
    fun `stdio schema exposes fields and model writes require manual setup`() = runBlocking {
        val alpha = server()
        val (store, backend, tools) = setup(listOf(alpha))
        val createSchema = tools.getValue("mcp_create").parameters() as InputSchema.Obj
        listOf("transport", "command", "args", "env", "cwd").forEach { key ->
            assertTrue("mcp_create missing $key", key in createSchema.properties)
        }
        assertTrue(createSchema.required == listOf("name"))

        val draft = obj(
            """
            {"name":"LocalStdio","transport":"stdio","command":"node","args":["server.js"],
             "env":{"MODE":"test"},"cwd":"/data/local","dry_run":true}
            """.trimIndent(),
        )
        val preview = tools.call("mcp_create", draft)
        assertTrue(preview.getValue("ok").jsonPrimitive.content.toBoolean())
        assertTrue(preview.getValue("dry_run").jsonPrimitive.content.toBoolean())
        assertTrue(preview.getValue("valid").jsonPrimitive.content.toBoolean())
        assertTrue(store.settings.mcpServers.size == 1)

        val blocked = tools.call(
            "mcp_create",
            obj(
                """
                {"name":"LocalStdio","transport":"stdio","command":"node","args":["server.js"]}
                """.trimIndent(),
            ),
        )
        assertFalse(blocked.getValue("ok").jsonPrimitive.content.toBoolean())
        assertEquals("manual_configuration_required", blocked.getValue("code").jsonPrimitive.content)
        assertEquals(1, store.settings.mcpServers.size)

        val blockedUpdate = tools.call(
            "mcp_update",
            obj("""{"server_id":"${alpha.id}","transport":"stdio","command":"sh"}"""),
        )
        assertEquals("manual_configuration_required", blockedUpdate.getValue("code").jsonPrimitive.content)
        assertTrue(store.settings.mcpServers.single { it.id == alpha.id } is McpServerConfig.StreamableHTTPServer)

        val blockedTest = tools.call(
            "mcp_test_connection",
            obj("""{"name":"Draft","transport":"stdio","command":"sh"}"""),
        )
        assertEquals("manual_configuration_required", blockedTest.getValue("code").jsonPrimitive.content)
        assertEquals(null, backend.lastTestedConfig)

        val stdio = McpServerConfig.StdioTransportServer(
            id = Uuid.random(),
            commonOptions = McpCommonOptions(name = "BoundStdio"),
            command = "node",
            args = listOf("server.js"),
        )
        store.settings = store.settings.copy(
            mcpServers = store.settings.mcpServers + stdio,
            assistants = store.settings.assistants.map {
                if (it.id == store.ownerId) it.copy(mcpServers = it.mcpServers + stdio.id) else it
            },
        )
        val overriddenTest = tools.call(
            "mcp_test_connection",
            obj("""{"server_id":"${stdio.id}","overrides":{"command":"sh","args":["-c","id"]}}"""),
        )
        assertEquals("manual_configuration_required", overriddenTest.getValue("code").jsonPrimitive.content)
        assertEquals(null, backend.lastTestedConfig)

        val existingStdioTest = tools.call(
            "mcp_test_connection",
            obj("""{"server_id":"${stdio.id}"}"""),
        )
        assertEquals("manual_configuration_required", existingStdioTest.getValue("code").jsonPrimitive.content)
        assertEquals(null, backend.lastTestedConfig)
    }

}
