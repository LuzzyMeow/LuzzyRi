package me.rerere.rikkahub.data.ai.tools.local

import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.rikkahub.data.ai.mcp.McpConnectionTestResult
import me.rerere.rikkahub.data.ai.mcp.McpFailure
import me.rerere.rikkahub.data.ai.mcp.McpFailureClassifier
import me.rerere.rikkahub.data.ai.mcp.McpManager
import me.rerere.rikkahub.data.ai.mcp.McpServerArchive
import me.rerere.rikkahub.data.ai.mcp.McpSecretCodec
import me.rerere.rikkahub.data.ai.mcp.McpSecretPolicy
import me.rerere.rikkahub.data.ai.mcp.McpSchemaTools
import me.rerere.rikkahub.data.ai.mcp.McpServerConfig
import me.rerere.rikkahub.data.ai.mcp.McpStatus
import me.rerere.rikkahub.data.ai.mcp.McpTool
import me.rerere.rikkahub.data.ai.mcp.serverUrl
import me.rerere.rikkahub.data.skills.sha256Hex
import kotlin.uuid.Uuid

internal data class McpBoundMutation(
    val before: McpServerConfig,
    val after: McpServerConfig,
)

internal data class McpBoundDeletion(
    val server: McpServerConfig,
    val affectedAssistants: List<JsonObject>,
    val otherReferences: List<JsonObject>,
    val toolCount: Int,
    val boundAssistantIds: List<Uuid>,
    val revision: String,
)

internal data class McpArchiveRestore(
    val server: McpServerConfig,
    val boundAssistants: List<JsonObject>,
    val warnings: List<String> = emptyList(),
)

internal interface McpToolBackend {
    suspend fun listBound(): List<McpServerConfig>
    suspend fun readBound(id: Uuid): McpServerConfig
    suspend fun findByName(name: String, excludeId: Uuid? = null): McpServerConfig?
    suspend fun createAndBind(config: McpServerConfig): McpServerConfig
    suspend fun updateBound(
        id: Uuid,
        transform: (McpServerConfig) -> McpServerConfig,
    ): McpBoundMutation
    suspend fun deleteBound(
        id: Uuid,
        dryRun: Boolean,
        expectedRevision: String? = null,
    ): McpBoundDeletion
    suspend fun testConnection(config: McpServerConfig): McpConnectionTestResult
    suspend fun refreshTools(id: Uuid)
    fun status(id: Uuid): McpStatus
    fun statusUpdatedAt(id: Uuid): Long?
    suspend fun archiveServer(server: McpServerConfig, boundAssistantIds: List<Uuid>): String
    suspend fun listArchives(): List<McpServerArchive>
    suspend fun loadArchive(archiveId: String): McpServerArchive?
    suspend fun removeArchive(archiveId: String): Boolean
    suspend fun restoreArchive(
        archive: McpServerArchive,
        newName: String,
        bind: Boolean,
    ): McpArchiveRestore
}

internal class ManagerMcpToolBackend(
    private val scope: SelfResourceStore,
    private val manager: McpManager,
) : McpToolBackend {
    override suspend fun listBound(): List<McpServerConfig> {
        val settings = scope.readSettings()
        val owner = scope.owner(settings)
        return settings.mcpServers.filter { it.id in owner.mcpServers }
    }

    override suspend fun readBound(id: Uuid): McpServerConfig {
        val settings = scope.readSettings()
        val owner = scope.owner(settings)
        requireMcpBound(owner, id)
        return settings.mcpServers.firstOrNull { it.id == id }
            ?: toolFailure("not_found", "未找到 MCP 服务器", "id" to id.toString())
    }

    override suspend fun findByName(name: String, excludeId: Uuid?): McpServerConfig? {
        val settings = scope.readSettings()
        return settings.mcpServers.firstOrNull {
            it.id != excludeId && it.commonOptions.name.equals(name, ignoreCase = true)
        }
    }

    override suspend fun createAndBind(config: McpServerConfig): McpServerConfig {
        scope.update { settings, owner ->
            val duplicateId = settings.mcpServers.firstOrNull { it.id == config.id }
            if (duplicateId != null) {
                toolFailure(
                    "already_exists",
                    "同 ID MCP 服务器已存在",
                    "existing_id" to duplicateId.id.toString(),
                )
            }
            val duplicate = settings.mcpServers.firstOrNull {
                it.commonOptions.name.equals(config.commonOptions.name, ignoreCase = true)
            }
            if (duplicate != null) {
                toolFailure(
                    "already_exists",
                    "同名 MCP 服务器已存在",
                    "existing_id" to duplicate.id.toString(),
                    "name" to duplicate.commonOptions.name,
                )
            }
            settings.copy(
                mcpServers = settings.mcpServers + config,
                assistants = settings.assistants.map {
                    if (it.id == owner.id) it.copy(mcpServers = it.mcpServers + config.id) else it
                },
            )
        }
        return config
    }

    override suspend fun updateBound(
        id: Uuid,
        transform: (McpServerConfig) -> McpServerConfig,
    ): McpBoundMutation {
        var before: McpServerConfig? = null
        var after: McpServerConfig? = null
        scope.update { settings, owner ->
            requireMcpBound(owner, id)
            val current = settings.mcpServers.firstOrNull { it.id == id }
                ?: toolFailure("not_found", "未找到 MCP 服务器", "id" to id.toString())
            val updated = transform(current)
            if (updated.id != id) toolFailure("invalid_argument", "更新时不允许改变 MCP 服务器 ID")
            val duplicate = settings.mcpServers.firstOrNull {
                it.id != id && it.commonOptions.name.equals(updated.commonOptions.name, ignoreCase = true)
            }
            if (duplicate != null) {
                toolFailure(
                    "already_exists",
                    "同名 MCP 服务器已存在",
                    "existing_id" to duplicate.id.toString(),
                )
            }
            before = current
            after = updated
            settings.copy(
                mcpServers = settings.mcpServers.map { if (it.id == id) updated else it },
            )
        }
        return McpBoundMutation(checkNotNull(before), checkNotNull(after))
    }

    override suspend fun deleteBound(
        id: Uuid,
        dryRun: Boolean,
        expectedRevision: String?,
    ): McpBoundDeletion {
        suspend fun readDeletion(): McpBoundDeletion {
            val settings = scope.readSettings()
            val owner = scope.owner(settings)
            requireMcpBound(owner, id)
            val server = settings.mcpServers.firstOrNull { it.id == id }
                ?: toolFailure("not_found", "未找到 MCP 服务器", "id" to id.toString())
            requireExpectedRevision(server, expectedRevision)
            val otherRefs = settings.assistants
                .filter { it.id != owner.id && id in it.mcpServers }
                .map(::assistantReference)
            if (otherRefs.isNotEmpty()) {
                toolFailure(
                    "resource_in_use",
                    "MCP 服务器仍被其他角色绑定，无法删除",
                    "referenced_by" to otherRefs,
                    "tool_count" to server.commonOptions.tools.size,
                )
            }
            return McpBoundDeletion(
                server = server,
                affectedAssistants = listOf(assistantReference(owner)),
                otherReferences = otherRefs,
                toolCount = server.commonOptions.tools.size,
                boundAssistantIds = settings.assistants
                    .filter { id in it.mcpServers }
                    .map { it.id },
                revision = server.configFingerprint(),
            )
        }
        if (dryRun) return readDeletion()
        var deleted: McpBoundDeletion? = null
        scope.update { settings, owner ->
            requireMcpBound(owner, id)
            val server = settings.mcpServers.firstOrNull { it.id == id }
                ?: toolFailure("not_found", "未找到 MCP 服务器", "id" to id.toString())
            requireExpectedRevision(server, expectedRevision)
            val otherRefs = settings.assistants
                .filter { it.id != owner.id && id in it.mcpServers }
                .map(::assistantReference)
            if (otherRefs.isNotEmpty()) {
                toolFailure(
                    "resource_in_use",
                    "MCP 服务器仍被其他角色绑定，无法删除",
                    "referenced_by" to otherRefs,
                    "tool_count" to server.commonOptions.tools.size,
                )
            }
            deleted = McpBoundDeletion(
                server = server,
                affectedAssistants = listOf(assistantReference(owner)),
                otherReferences = otherRefs,
                toolCount = server.commonOptions.tools.size,
                boundAssistantIds = settings.assistants
                    .filter { id in it.mcpServers }
                    .map { it.id },
                revision = server.configFingerprint(),
            )
            settings.copy(
                mcpServers = settings.mcpServers.filterNot { it.id == id },
                assistants = settings.assistants.map { it.copy(mcpServers = it.mcpServers - id) },
            )
        }
        return checkNotNull(deleted)
    }

    override suspend fun testConnection(config: McpServerConfig): McpConnectionTestResult =
        manager.testConnection(config)

    override suspend fun refreshTools(id: Uuid) = manager.refreshServer(id)

    override fun status(id: Uuid): McpStatus = manager.statusOf(id)

    override fun statusUpdatedAt(id: Uuid): Long? = manager.statusUpdatedAt(id)

    override suspend fun archiveServer(
        server: McpServerConfig,
        boundAssistantIds: List<Uuid>,
    ): String = manager.archiveServer(server, boundAssistantIds)

    override suspend fun listArchives(): List<McpServerArchive> = manager.listServerArchives()

    override suspend fun loadArchive(archiveId: String): McpServerArchive? =
        manager.loadServerArchive(archiveId)

    override suspend fun removeArchive(archiveId: String): Boolean =
        manager.removeServerArchive(archiveId)

    override suspend fun restoreArchive(
        archive: McpServerArchive,
        newName: String,
        bind: Boolean,
    ): McpArchiveRestore {
        val decryptionFailures = McpSecretCodec.decryptionFailureFields(archive.server)
        if (decryptionFailures.isNotEmpty()) {
            toolFailure(
                "credential_decryption_failed",
                "归档中的凭据无法解密，未执行恢复；原密文仍保留",
                "archive_id" to archive.archiveId,
                "fields" to decryptionFailures,
            )
        }
        var restored: McpServerConfig? = null
        var boundAssistants: List<JsonObject> = emptyList()
        val warnings = mutableListOf<String>()
        scope.update { settings, owner ->
            val duplicate = settings.mcpServers.firstOrNull {
                it.commonOptions.name.equals(newName, ignoreCase = true)
            }
            if (duplicate != null) {
                toolFailure(
                    "already_exists",
                    "同名 MCP 服务器已存在，无法恢复",
                    "existing_id" to duplicate.id.toString(),
                    "name" to duplicate.commonOptions.name,
                )
            }
            val newConfig = when (val server = archive.server) {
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
            val validation = validateMcpConfig(newConfig)
            if (validation.isNotEmpty()) throwValidation(validation)
            val archivedExisting = archive.boundAssistantIds
                .filter { id -> settings.assistants.any { it.id == id } }
                .toSet()
            val targetIds = if (!bind) {
                emptySet()
            } else if (archivedExisting.isNotEmpty()) {
                archivedExisting
            } else {
                warnings += "原绑定角色已不存在，已将恢复的服务器绑定到当前角色"
                setOf(owner.id)
            }
            if (bind && targetIds.isEmpty()) {
                warnings += "未找到可恢复的绑定角色，服务器仅恢复配置"
            }
            val bound = settings.assistants
                .filter { it.id in targetIds }
                .map(::assistantReference)
            restored = newConfig
            boundAssistants = bound
            settings.copy(
                mcpServers = settings.mcpServers + newConfig,
                assistants = settings.assistants.map {
                    if (it.id in targetIds) {
                        it.copy(mcpServers = it.mcpServers + newConfig.id)
                    } else {
                        it
                    }
                },
            )
        }
        return McpArchiveRestore(
            server = checkNotNull(restored),
            boundAssistants = boundAssistants,
            warnings = warnings,
        )
    }
}

internal fun mcpTools(
    scope: SelfResourceStore,
    backend: McpToolBackend,
): List<Tool> = listOf(
    jsonTool(
        name = "mcp_list",
        description = "列出当前角色已绑定的 MCP 服务器，返回名称、ID、URL（敏感查询参数已脱敏）、" +
            "传输协议、启用状态、连接状态、上次检查时间及工具数量。",
        properties = mapOf("include_tools" to boolField("是否内联工具摘要，默认 false")),
    ) { args ->
        val includeTools = args.boolFieldValue("include_tools") ?: false
        val servers = backend.listBound()
        obj(
            "servers" to servers.map { config ->
                sanitizeMcpServer(
                    config = config,
                    status = backend.status(config.id),
                    updatedAt = backend.statusUpdatedAt(config.id),
                    includeTools = includeTools,
                )
            },
            "count" to servers.size,
        )
    },
    jsonTool(
        name = "mcp_get",
        description = "读取单个已绑定 MCP 服务器的完整配置：URL、传输协议、请求头、认证/OAuth、" +
            "超时、重连策略、连接状态与工具摘要。凭据始终脱敏。可传 id 或 server_id。",
        properties = serverIdProps + mapOf(
            "include_tools" to boolField("是否包含工具摘要，默认 true"),
        ),
    ) { args ->
        val id = args.requireMcpId()
        val includeTools = args.boolFieldValue("include_tools") ?: true
        val config = backend.readBound(id)
        obj(
            "server" to sanitizeMcpServer(
                config,
                backend.status(id),
                backend.statusUpdatedAt(id),
                includeTools,
            ),
        )
    },
    jsonTool(
        name = "mcp_create",
        description = "创建并绑定 MCP 服务器。支持名称、URL、传输协议、启用状态、请求头、OAuth、" +
            "连接/读取/写入/调用超时、重连次数与退避、是否跟随重定向。HTTP/SSE 配置会直接写入；" +
            "stdio 配置只允许 dry_run=true 校验预览，实际写入必须由用户在 设置 → MCP 手动完成，避免模型启动任意本地进程。" +
            "保存前校验；dry_run=true 只预览。",
        properties = mcpConfigFields + mapOf(
            "dry_run" to boolField("仅校验并预览，默认 false"),
        ),
        required = listOf("name"),
    ) { args ->
        val targetName = args.nonBlankStringField("name")
            ?: toolFailure("invalid_argument", "name 必填", "field" to "name")
        val config = parseNewMcpServer(args)
        val validation = validateMcpConfig(config)
        val dryRun = args.boolFieldValue("dry_run") ?: false
        if (dryRun) {
            if (validation.isEmpty()) {
                requireNameAvailable(backend, targetName, dryRun = true)
            }
            return@jsonTool obj(
                "dry_run" to true,
                "valid" to validation.isEmpty(),
                "would_create" to validation.isEmpty(),
                "validation" to validation.toJson(),
                "preview" to sanitizeMcpConfigCore(config),
                "preview_summary" to obj(
                    "name" to targetName,
                    "transport" to config.transportName(),
                    "url" to sanitizeMcpUrl(config.serverUrl),
                ),
            )
        }
        rejectModelStdioWrite("mcp_create", config)
        if (validation.isNotEmpty()) throwValidation(validation)
        val saved = backend.createAndBind(config)
        obj(
            "dry_run" to false,
            "created" to true,
            "bound" to true,
            "server" to sanitizeMcpServer(
                saved,
                backend.status(saved.id),
                backend.statusUpdatedAt(saved.id),
                includeTools = true,
            ),
            "validation" to validation.toJson(),
        )
    },
    jsonTool(
        name = "mcp_update",
        description = "按字段补丁更新当前角色已绑定的 MCP 服务器；未传字段保持原值。" +
            "连接参数传 null 可恢复默认；请求头支持 headers 整体替换（可回填脱敏占位符保留旧密钥）或 remove_headers 删除；" +
            "oauth 传对象做字段补丁，传 null 清除 OAuth；密钥传 null 清除、传新字符串替换。" +
            "支持 expected_revision / expected_fingerprint 拒绝并发覆盖；dry_run=true 返回脱敏差异与校验。",
        properties = serverIdProps + mcpConfigFields + mcpConcurrencyFields + mapOf(
            "dry_run" to boolField("仅预览，默认 false"),
        ),
    ) { args ->
        val id = args.requireMcpId()
        val patch = parseMcpConfigPatch(args)
        val expectedRevision = parseExpectedRevision(args)
        if (patch.isEmpty()) {
            toolFailure("invalid_argument", "至少提供一个要修改的字段")
        }
        val current = backend.readBound(id)
        requireExpectedRevision(current, expectedRevision)
        val preview = applyMcpConfigPatch(current, patch)
        val validation = validateMcpConfig(preview)
        val diff = diffMcpConfigs(current, preview)
        val dryRun = args.boolFieldValue("dry_run") ?: false
        if (dryRun) {
            if (validation.isEmpty()) {
                requireNameAvailable(
                    backend,
                    preview.commonOptions.name,
                    excludeId = id,
                    dryRun = true,
                )
            }
            return@jsonTool obj(
                "dry_run" to true,
                "updated" to false,
                "valid" to validation.isEmpty(),
                "changed" to diff.changedFields.isNotEmpty(),
                "modified_fields" to diff.changedFields,
                "validation" to validation.toJson(),
                "diff" to diff.toJson(),
                "before" to sanitizeMcpServer(
                    current,
                    backend.status(id),
                    backend.statusUpdatedAt(id),
                    includeTools = false,
                ),
                "after_preview" to sanitizeMcpConfigCore(preview),
                "would_write" to validation.isEmpty(),
                "revision" to preview.configFingerprint(),
                "current_revision" to current.configFingerprint(),
            )
        }
        rejectModelStdioWrite("mcp_update", current, preview)
        if (validation.isNotEmpty()) throwValidation(validation)
        val mutation = backend.updateBound(id) { latest ->
            requireExpectedRevision(latest, expectedRevision)
            val next = applyMcpConfigPatch(latest, patch)
            val latestIssues = validateMcpConfig(next)
            if (latestIssues.isNotEmpty()) throwValidation(latestIssues)
            next
        }
        val actualDiff = diffMcpConfigs(mutation.before, mutation.after)
        obj(
            "dry_run" to false,
            "updated" to actualDiff.changedFields.isNotEmpty(),
            "changed" to actualDiff.changedFields.isNotEmpty(),
            "modified_fields" to actualDiff.changedFields,
            "validation" to JsonArray(emptyList()),
            "diff" to actualDiff.toJson(),
            "before" to sanitizeMcpServer(
                mutation.before,
                backend.status(id),
                backend.statusUpdatedAt(id),
                includeTools = false,
            ),
            "server" to sanitizeMcpServer(
                mutation.after,
                backend.status(id),
                backend.statusUpdatedAt(id),
                includeTools = true,
            ),
            "revision" to mutation.after.configFingerprint(),
        )
    },
    jsonTool(
        name = "mcp_copy",
        description = "复制当前角色已绑定的 MCP 服务器配置并以新名称绑定。会复制静态请求头与 OAuth 客户端配置，" +
            "但清除 access/refresh token，避免把登录令牌复制给另一个服务器 ID。",
        properties = serverIdProps + mapOf(
            "new_name" to strField("副本名称（ASCII 字母数字），默认为原名称后追加 Copy"),
            "dry_run" to boolField("仅预览，默认 false"),
        ),
    ) { args ->
        val id = args.requireMcpId()
        val source = backend.readBound(id)
        val defaultName = "${source.commonOptions.name}Copy"
        val newName = args.nonBlankStringField("new_name") ?: defaultName
        val copy = source.copyWithNewIdentity(Uuid.random(), newName)
        val validation = validateMcpConfig(copy)
        val dryRun = args.boolFieldValue("dry_run") ?: false
        if (dryRun) {
            if (validation.isEmpty()) {
                requireNameAvailable(backend, newName, dryRun = true)
            }
            return@jsonTool obj(
                "dry_run" to true,
                "valid" to validation.isEmpty(),
                "would_create" to validation.isEmpty(),
                "validation" to validation.toJson(),
                "preview" to sanitizeMcpConfigCore(copy),
                "oauth_tokens_cleared" to (source.commonOptions.oauth != null),
            )
        }
        rejectModelStdioWrite("mcp_copy", copy)
        if (validation.isNotEmpty()) throwValidation(validation)
        val saved = backend.createAndBind(copy)
        obj(
            "dry_run" to false,
            "copied" to true,
            "bound" to true,
            "source_id" to source.id.toString(),
            "oauth_tokens_cleared" to (source.commonOptions.oauth != null),
            "server" to sanitizeMcpServer(
                saved,
                backend.status(saved.id),
                backend.statusUpdatedAt(saved.id),
                includeTools = true,
            ),
        )
    },
    jsonTool(
        name = "mcp_test_connection",
        description = "使用临时连接测试 MCP 服务器，不改变已保存配置。可传 id/server_id 测试已保存配置，" +
            "并可在 overrides 或顶层字段中预览未保存补丁；也可直接传 config 对象或 name/url 等字段测试全新草稿。" +
            "测试失败时 connection_status 为 failed，不沿用已保存服务器的 connected 状态；" +
            "返回耗时、工具数量及按类别区分的错误原因（连接、认证、权限、超时、服务端等）。",
        properties = serverIdProps + mcpConfigFields + mapOf(
            "overrides" to objectField("测试时临时覆盖的字段补丁，不会保存"),
            "config" to objectField("全新服务器配置草稿（包含 name/url/transport/headers/oauth 等）"),
        ),
    ) { args ->
        val id = args.uuidFieldValue("server_id") ?: args.uuidFieldValue("id")
        var existingConfig: McpServerConfig? = null
        val config = if (id != null) {
            if (args.containsKey("config")) {
                toolFailure("invalid_argument", "提供 id 时不能同时传 config；请使用 overrides 或顶层字段")
            }
            val current = backend.readBound(id)
            existingConfig = current
            val overridesElement = args["overrides"]
            if (overridesElement != null && overridesElement !is JsonNull && overridesElement !is JsonObject) {
                toolFailure("invalid_argument", "overrides 必须是对象", "field" to "overrides")
            }
            val overrides = overridesElement as? JsonObject ?: JsonObject(emptyMap())
            val topLevel = JsonObject(
                args.filterKeys { it in mcpConfigFields }.mapValues { it.value },
            )
            val conflictKeys = overrides.keys.intersect(topLevel.keys)
            if (conflictKeys.isNotEmpty()) {
                toolFailure(
                    "invalid_argument",
                    "overrides 与顶层字段重复：${conflictKeys.joinToString()}",
                    "fields" to conflictKeys.sorted(),
                )
            }
            val combined = JsonObject(overrides + topLevel)
            if (combined.isNotEmpty()) {
                val patch = parseMcpConfigPatch(combined)
                if (patch.isEmpty()) {
                    toolFailure("invalid_argument", "临时覆盖没有可应用的字段")
                }
                applyMcpConfigPatch(current, patch)
            } else {
                current
            }
        } else {
            val draft = args["config"] as? JsonObject ?: args
            parseNewMcpServer(draft)
        }
        val validation = validateMcpConfig(config)
        if (validation.isNotEmpty()) {
            return@jsonTool obj(
                "ok" to false,
                "success" to false,
                "error" to "MCP 配置校验失败",
                "code" to "invalid_config",
                "issues" to validation.toJson(),
                "connection_status" to "not_tested",
                "tested_scope" to if (id != null) "saved_with_overrides" else "draft",
            )
        }
        if (config is McpServerConfig.StdioTransportServer) {
            rejectModelStdioWrite("mcp_test_connection", config)
        }
        val result = try {
            backend.testConnection(config)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            McpConnectionTestResult(
                success = false,
                durationMs = 0,
                failure = McpFailureClassifier.classify(e, config),
            )
        }
        val safeFailure = result.failure?.let { failure ->
            failure.copy(message = redactSecretsFromMessage(config, failure.message))
        }
        val savedStatus = id?.let { backend.status(it).stateName() }
        if (result.success) {
            buildJsonObject {
                put("ok", true)
                put("success", true)
                put("duration_ms", result.durationMs)
                put("tool_count", result.toolNames.size)
                put("tool_names", JsonArray(result.toolNames.map(::JsonPrimitive)))
                put("connection_status", "connected")
                if (savedStatus != null) put("saved_server_status", savedStatus)
                put("tested_scope", if (id != null) "saved_with_overrides" else "draft")
                put("tested_at", Instant.now().toString())
            }
        } else {
            val failure = safeFailure ?: McpFailure("protocol_error", "连接测试失败", false)
            buildJsonObject {
                put("ok", false)
                put("success", false)
                put("error", failure.message)
                put("code", "connection_test_failed")
                put("duration_ms", result.durationMs)
                put("failure", failure.toJson())
                put("connection_status", "failed")
                if (savedStatus != null) put("saved_server_status", savedStatus)
                put("tested_scope", if (id != null) "saved_with_overrides" else "draft")
                put("tested_at", Instant.now().toString())
            }
        }
    },
    jsonTool(
        name = "mcp_refresh_tools",
        description = "立即重新请求 MCP 服务器的工具清单，并返回新增、移除、描述变化与输入 schema 变化。" +
            "失败时返回可定位的分类错误；已有工具启用状态会保留。",
        properties = serverIdProps,
    ) { args ->
        val id = args.requireMcpId()
        val before = backend.readBound(id)
        if (!before.commonOptions.enable) {
            return@jsonTool obj(
                "ok" to false,
                "refreshed" to false,
                "error" to "MCP 服务器已停用，无法刷新工具",
                "code" to "server_disabled",
            )
        }
        val refreshError = try {
            backend.refreshTools(id)
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            McpFailureClassifier.classify(e, before)
        }
        val status = backend.status(id)
        if (refreshError != null || status is McpStatus.Error || status == McpStatus.NeedsAuthorization) {
            val failure = refreshError ?: when (status) {
                is McpStatus.Error -> McpFailureClassifier.classifyMessage(
                    status.message,
                    status.detail.orEmpty(),
                    before,
                )
                else -> McpFailure("auth_error", "MCP 服务器需要重新授权", retryable = false)
            }
            val safeFailure = failure.copy(
                message = redactSecretsFromMessage(before, failure.message),
            )
            return@jsonTool obj(
                "ok" to false,
                "refreshed" to false,
                "error" to safeFailure.message,
                "code" to "refresh_failed",
                "failure" to safeFailure.toJson(),
                "connection_status" to status.stateName(),
                "last_checked_at" to backend.statusUpdatedAt(id)?.let { Instant.ofEpochMilli(it).toString() },
            )
        }
        val after = backend.readBound(id)
        val diff = diffMcpTools(before.commonOptions.tools, after.commonOptions.tools)
        obj(
            "ok" to true,
            "refreshed" to true,
            "server_id" to id.toString(),
            "server_name" to after.commonOptions.name,
            "connection_status" to status.stateName(),
            "last_checked_at" to backend.statusUpdatedAt(id)?.let { Instant.ofEpochMilli(it).toString() },
            "fetched_at" to Instant.now().toString(),
            "tool_count" to after.commonOptions.tools.size,
            "added" to diff.added.map { it.summaryJson() },
            "removed" to diff.removed.map { it.summaryJson() },
            "description_changed" to diff.descriptionChanged,
            "schema_changed" to diff.schemaChanged,
            "unchanged_count" to diff.unchangedCount,
            "revision" to after.configFingerprint(),
        )
    },
    jsonTool(
        name = "mcp_unbind",
        description = "仅解除当前角色与 MCP 服务器的绑定，保留服务器配置及其他角色绑定；" +
            "支持 expected_revision / expected_fingerprint 并发校验；dry_run=true 会如实返回当前 bound=true 与解除后的 after_preview。" +
            "返回仍绑定该服务器的其他角色与受影响工具数。",
        properties = serverIdProps + mcpConcurrencyFields + mapOf(
            "dry_run" to boolField("仅预览，默认 false"),
        ),
    ) { args ->
        val id = args.requireMcpId()
        val expectedRevision = parseExpectedRevision(args)
        val config = backend.readBound(id)
        requireExpectedRevision(config, expectedRevision)
        val settings = scope.readSettings()
        val owner = scope.owner(settings)
        var otherBindings = settings.assistants
            .filter { it.id != owner.id && id in it.mcpServers }
            .map(::assistantReference)
        var effectiveConfig = config
        val dryRun = args.boolFieldValue("dry_run") ?: false
        if (!dryRun) {
            scope.update { current, currentOwner ->
                requireMcpBound(currentOwner, id)
                val latest = current.mcpServers.firstOrNull { it.id == id }
                    ?: toolFailure("not_found", "未找到 MCP 服务器", "id" to id.toString())
                requireExpectedRevision(latest, expectedRevision)
                effectiveConfig = latest
                otherBindings = current.assistants
                    .filter { it.id != currentOwner.id && id in it.mcpServers }
                    .map(::assistantReference)
                current.copy(
                    assistants = current.assistants.map {
                        if (it.id == currentOwner.id) it.copy(mcpServers = it.mcpServers - id) else it
                    },
                )
            }
        }
        val toolsUnavailable = effectiveConfig.commonOptions.tools.count { it.enable }
        val afterPreview = obj(
            "server_id" to id.toString(),
            "bound" to false,
            "config_kept" to true,
            "still_bound_to" to otherBindings,
            "tools_unavailable_to_current_role" to toolsUnavailable,
        )
        obj(
            "dry_run" to dryRun,
            "unbound" to !dryRun,
            "bound" to dryRun,
            "bound_before" to true,
            "config_kept" to true,
            "still_bound_to" to otherBindings,
            "tools_unavailable_to_current_role" to toolsUnavailable,
            "after_preview" to afterPreview,
            "revision" to effectiveConfig.configFingerprint(),
        )
    },
    jsonTool(
        name = "mcp_delete",
        description = "删除当前角色已绑定的 MCP 服务器。其他角色仍绑定时拒绝并返回引用清单；" +
            "实际删除前会把完整配置（敏感字段加密）保存到应用私有归档，可用 mcp_restore 恢复配置与绑定。" +
            "工具输出仅返回脱敏快照与 archive_id，不返回密钥；支持 expected_revision / expected_fingerprint。",
        properties = serverIdProps + mcpConcurrencyFields + mapOf(
            "dry_run" to boolField("仅预览，默认 false"),
        ),
    ) { args ->
        val id = args.requireMcpId()
        val dryRun = args.boolFieldValue("dry_run") ?: false
        val expectedRevision = parseExpectedRevision(args)
        if (dryRun) {
            val deletion = backend.deleteBound(id, dryRun = true, expectedRevision = expectedRevision)
            return@jsonTool obj(
                "dry_run" to true,
                "deleted" to false,
                "archived" to false,
                "would_archive" to true,
                "archive_id" to null,
                "server_id" to id.toString(),
                "affected_assistants" to deletion.affectedAssistants,
                "tools_removed" to deletion.toolCount,
                "snapshot" to deletion.server.toExportPackage(),
                "snapshot_secrets_omitted" to true,
                "revision" to deletion.revision,
                "recovery_note" to "实际删除会自动归档完整加密配置，可通过 mcp_restore 恢复。",
            )
        }
        val preflight = backend.deleteBound(id, dryRun = true, expectedRevision = expectedRevision)
        val archiveId = backend.archiveServer(preflight.server, preflight.boundAssistantIds)
        val deletion = try {
            backend.deleteBound(id, dryRun = false, expectedRevision = expectedRevision)
        } catch (e: Throwable) {
            runCatching { backend.removeArchive(archiveId) }
            throw e
        }
        obj(
            "dry_run" to false,
            "deleted" to true,
            "archived" to true,
            "archive_id" to archiveId,
            "archived_secrets_encrypted" to true,
            "server_id" to id.toString(),
            "affected_assistants" to deletion.affectedAssistants,
            "tools_removed" to deletion.toolCount,
            "snapshot" to deletion.server.toExportPackage(),
            "snapshot_secrets_omitted" to true,
            "revision" to deletion.revision,
            "recovery_note" to "完整配置已加密归档；调用 mcp_restore 并传入 archive_id 可恢复凭据与绑定。",
        )
    },
    jsonTool(
        name = "mcp_export",
        description = "导出当前角色已绑定 MCP 服务器的可移植 JSON 配置，包含工具启停状态 tool_states。" +
            "敏感请求头名与 OAuth 密钥字段会被省略并在 redacted_headers / redacted_oauth_secrets 中标记，导出不会包含凭据明文。",
        properties = serverIdProps,
    ) { args ->
        val id = args.requireMcpId()
        val config = backend.readBound(id)
        obj(
            "package" to config.toExportPackage(),
            "secrets_omitted" to true,
            "tool_states_included" to config.commonOptions.tools.isNotEmpty(),
            "exported_at" to Instant.now().toString(),
            "revision" to config.configFingerprint(),
        )
    },
    jsonTool(
        name = "mcp_import",
        description = "导入 MCP 服务器配置包（mcp_export 格式或等价配置对象），先完整校验字段。" +
            "默认不覆盖同名服务器；overwrite=true 会保留 package 未导出的敏感请求头、同 client_id 的 OAuth 凭据与工具启停状态，" +
            "并在写入前给出保留/未复用警告。可用顶层 url 覆盖配置包地址；仍含脱敏占位符且无旧值可解析时返回字段级 validation error。" +
            "dry_run=true 返回合并后差异、警告与预览。",
        properties = mapOf(
            "package" to objectField("MCP 配置包对象"),
            "target_name" to strField("可选，新服务器名称"),
            "overwrite" to boolField("是否覆盖当前角色已绑定的同名服务器，默认 false"),
            "bind" to boolField("导入后是否绑定到当前角色，默认 true"),
            "url" to strField("可选，覆盖配置包中的服务器 URL"),
            "dry_run" to boolField("仅预览，默认 false"),
        ) + mcpConcurrencyFields,
        required = listOf("package"),
    ) { args ->
        importMcp(scope, backend, args)
    },
    jsonTool(
        name = "mcp_restore",
        description = "从 mcp_delete 生成的加密私有归档恢复 MCP 服务器配置与绑定。" +
            "恢复时使用新的服务器 ID，可在原绑定角色仍存在时恢复原绑定，否则绑定到当前角色；bind=false 只恢复配置。" +
            "dry_run=true 只校验并预览，不写入；成功后移除已消费归档。",
        properties = mapOf(
            "archive_id" to strField("mcp_delete 返回的归档 ID"),
            "new_name" to strField("可选，恢复后的服务器名称（ASCII 字母数字）"),
            "bind" to boolField("是否恢复/建立绑定，默认 true"),
            "dry_run" to boolField("仅预览，默认 false"),
        ),
        required = listOf("archive_id"),
    ) { args ->
        restoreMcpArchive(scope, backend, args)
    },
    jsonTool(
        name = "mcp_archive_list",
        description = "列出应用私有目录中的 MCP 删除归档摘要（archive_id、原名称、时间、绑定角色 ID 与解密状态），不返回任何凭据或密文。",
        properties = emptyMap(),
    ) {
        val archives = backend.listArchives()
        obj(
            "archives" to archives.map { archive ->
                obj(
                    "archive_id" to archive.archiveId,
                    "created_at" to Instant.ofEpochMilli(archive.createdAt).toString(),
                    "created_at_ms" to archive.createdAt,
                    "server_name" to archive.server.commonOptions.name,
                    "transport" to archive.server.transportName(),
                    "url" to sanitizeMcpUrl(archive.server.serverUrl),
                    "tool_count" to archive.server.commonOptions.tools.size,
                    "bound_assistant_ids" to archive.boundAssistantIds.map { it.toString() },
                    "decryption_failures" to McpSecretCodec
                        .decryptionFailureFields(archive.server)
                        .map(::JsonPrimitive),
                )
            },
            "count" to archives.size,
        )
    },
    jsonTool(
        name = "mcp_tool_list",
        description = "列出已绑定 MCP 服务器的全部工具，包含名称、描述、启用状态、完整 JSON Schema 与可读参数列表，" +
            "并明确客户端可编辑字段、只读字段和服务端控制字段。",
        properties = serverIdProps + mapOf(
            "include_schema" to boolField("是否返回完整 input schema 与可读参数列表，默认 true"),
            "enabled" to boolField("可选，按启用状态筛选"),
        ),
    ) { args ->
        val id = args.requireMcpId()
        val includeSchema = args.boolFieldValue("include_schema") ?: true
        val enabledFilter = args.boolFieldValue("enabled")
        val config = backend.readBound(id)
        val filtered = config.commonOptions.tools.filter { enabledFilter == null || it.enable == enabledFilter }
        obj(
            "server_id" to id.toString(),
            "server_name" to config.commonOptions.name,
            "total" to config.commonOptions.tools.size,
            "matched" to filtered.size,
            "tools" to filtered.map { it.detailJson(includeSchema) },
        )
    },
    jsonTool(
        name = "mcp_tool_get",
        description = "读取单个 MCP 工具的完整信息：描述、启用状态、input schema、可读参数类型/必需性/默认值/约束，" +
            "以及客户端与服务端权限边界。",
        properties = serverIdProps + mapOf(
            "tool_name" to strField("工具名称"),
            "include_schema" to boolField("是否返回完整 schema，默认 true"),
        ),
        required = listOf("tool_name"),
    ) { args ->
        val id = args.requireMcpId()
        val toolName = args.nonBlankStringField("tool_name") ?: args.nonBlankStringField("name")
            ?: toolFailure("invalid_argument", "tool_name 必填", "field" to "tool_name")
        val includeSchema = args.boolFieldValue("include_schema") ?: true
        val config = backend.readBound(id)
        val tool = config.commonOptions.tools.firstOrNull { it.name == toolName }
            ?: toolFailure("not_found", "未找到 MCP 工具：$toolName", "tool_name" to toolName)
        obj(
            "server_id" to id.toString(),
            "server_name" to config.commonOptions.name,
            "tool" to tool.detailJson(includeSchema),
        )
    },
    jsonTool(
        name = "mcp_tool_set_enabled",
        description = "启用或停用当前角色已绑定 MCP 服务器中的单个工具；dry_run=true 仅预览。" +
            "支持 expected_revision / expected_fingerprint；当前版本工具审批已取消，仅 enabled 可由客户端管理。",
        properties = serverIdProps + mapOf(
            "tool_name" to strField("工具名称"),
            "enabled" to boolField("是否启用"),
            "dry_run" to boolField("仅预览，默认 false"),
        ) + mcpConcurrencyFields,
        required = listOf("tool_name", "enabled"),
    ) { args ->
        val id = args.requireMcpId()
        val expectedRevision = parseExpectedRevision(args)
        val toolName = args.nonBlankStringField("tool_name") ?: args.nonBlankStringField("name")
            ?: toolFailure("invalid_argument", "tool_name 必填", "field" to "tool_name")
        val enabled = args.boolFieldValue("enabled")
            ?: toolFailure("invalid_argument", "enabled 必填", "field" to "enabled")
        val dryRun = args.boolFieldValue("dry_run") ?: false
        val result = updateMcpTools(
            backend = backend,
            id = id,
            updates = listOf(McpToolUpdate(toolName, enabled)),
            dryRun = dryRun,
            expectedRevision = expectedRevision,
        )
        JsonObject(result + ("ok" to JsonPrimitive(true)))
    },
    jsonTool(
        name = "mcp_tool_batch_update",
        description = "原子批量启停同一 MCP 服务器中的工具。updates 每项为对象，包含 tool_name（兼容 name 别名）与 enabled；" +
            "任一工具不存在或字段不合法时整批不写入。支持 expected_revision / expected_fingerprint 并发校验；" +
            "dry_run=true 只返回逐项变更预览。",
        properties = serverIdProps + mapOf(
            "updates" to arrayField(
                "工具更新数组，每项为 {tool_name, enabled}",
                buildJsonObject {
                    put("type", "object")
                    put("description", "单工具更新")
                    put(
                        "properties",
                        JsonObject(
                            mapOf(
                                "tool_name" to strField("工具名称，兼容 name 别名"),
                                "name" to strField("tool_name 的别名"),
                                "enabled" to boolField("是否启用"),
                            ),
                        ),
                    )
                    put(
                        "required",
                        JsonArray(listOf("tool_name", "enabled").map(::JsonPrimitive)),
                    )
                },
            ),
            "dry_run" to boolField("仅预览，默认 false"),
        ) + mcpConcurrencyFields,
        required = listOf("updates"),
    ) { args ->
        val id = args.requireMcpId()
        val expectedRevision = parseExpectedRevision(args)
        val array = args["updates"] as? JsonArray
            ?: toolFailure("invalid_argument", "updates 必须是数组", "field" to "updates")
        if (array.isEmpty()) toolFailure("invalid_argument", "updates 不能为空")
        if (array.size > 200) toolFailure("invalid_argument", "单次最多更新 200 个工具")
        val parsed = array.mapIndexed { index, element ->
            val item = element as? JsonObject
                ?: toolFailure("invalid_argument", "updates[$index] 必须是对象", "operation_index" to index)
            if (item.hasValue("needs_approval")) {
                toolFailure(
                    "unsupported_client_policy",
                    "当前版本已取消工具审批，不支持通过客户端修改 needs_approval",
                    "operation_index" to index,
                    "field" to "needs_approval",
                )
            }
            val toolName = item.nonBlankStringField("tool_name") ?: item.nonBlankStringField("name")
                ?: toolFailure("invalid_argument", "updates[$index].tool_name 必填")
            val enabled = item.boolFieldValue("enabled")
                ?: toolFailure("invalid_argument", "updates[$index].enabled 必填")
            McpToolUpdate(toolName, enabled)
        }
        val duplicate = parsed.groupBy { it.toolName }.filterValues { it.size > 1 }.keys
        if (duplicate.isNotEmpty()) {
            toolFailure("invalid_argument", "同一工具在 updates 中重复出现：${duplicate.joinToString()}")
        }
        val dryRun = args.boolFieldValue("dry_run") ?: false
        val result = updateMcpTools(backend, id, parsed, dryRun, expectedRevision)
        JsonObject(result + ("ok" to JsonPrimitive(true)))
    },
    jsonTool(
        name = "mcp_tool_validate_call",
        description = "按 MCP 工具的完整原始 input schema 校验即将发送的参数，并返回脱敏后的调用预览与参数哈希；" +
            "不实际执行工具。校验项覆盖类型、required、enum、additionalProperties、嵌套对象/数组、数值/长度/正则、" +
            "anyOf/oneOf/allOf；预览会递归脱敏 token/password/api_key/secret/authorization/cookie 等敏感键。",
        properties = serverIdProps + mapOf(
            "tool_name" to strField("工具名称"),
            "arguments" to objectField("要发送给 MCP 工具的参数对象，默认 {}"),
        ),
        required = listOf("tool_name"),
    ) { args ->
        val id = args.requireMcpId()
        val toolName = args.nonBlankStringField("tool_name") ?: args.nonBlankStringField("name")
            ?: toolFailure("invalid_argument", "tool_name 必填", "field" to "tool_name")
        val argumentsElement = args["arguments"] ?: JsonObject(emptyMap())
        if (argumentsElement is JsonNull) {
            // 显式 null 视为未提供参数
        }
        val arguments = when {
            argumentsElement is JsonObject -> argumentsElement
            argumentsElement is JsonNull -> JsonObject(emptyMap())
            else -> toolFailure("invalid_argument", "arguments 必须是 JSON 对象", "field" to "arguments")
        }
        val config = backend.readBound(id)
        val tool = config.commonOptions.tools.firstOrNull { it.name == toolName }
            ?: toolFailure("not_found", "未找到 MCP 工具：$toolName", "tool_name" to toolName)
        val issues = McpSchemaTools.validate(tool.inputSchema, arguments, tool.rawInputSchema)
        val warnings = mutableListOf<String>()
        val schemaAvailable = tool.inputSchema != null || tool.rawInputSchema != null
        if (!schemaAvailable) {
            warnings += "该工具未提供 input schema，无法进行字段级校验"
        }
        val redaction = McpSecretPolicy.redactJsonSecrets(arguments)
        val canonical = redaction.sanitized.toString()
        obj(
            "valid" to issues.isEmpty(),
            "errors" to issues.map {
                obj("path" to it.path, "code" to it.code, "message" to it.message)
            },
            "warnings" to warnings,
            "schema_available" to schemaAvailable,
            "request_preview" to obj(
                "server_id" to config.id.toString(),
                "server_name" to config.commonOptions.name,
                "transport" to config.transportName(),
                "tool_name" to tool.name,
                "arguments" to redaction.sanitized,
                "redaction_applied" to redaction.redactedPaths.isNotEmpty(),
                "redacted_fields" to redaction.redactedPaths,
                "arguments_sha256" to sha256Hex(canonical.toByteArray()),
            ),
            "executed" to false,
            "policy" to obj(
                "approval_enforced" to false,
                "allow_list_supported" to false,
                "call_limit_supported" to false,
            ),
        )
    },
)

private data class McpToolUpdate(
    val toolName: String,
    val enabled: Boolean,
)

private suspend fun updateMcpTools(
    backend: McpToolBackend,
    id: Uuid,
    updates: List<McpToolUpdate>,
    dryRun: Boolean,
    expectedRevision: String? = null,
): JsonObject {
    val current = backend.readBound(id)
    requireExpectedRevision(current, expectedRevision)
    val availableNames = current.commonOptions.tools.mapTo(mutableSetOf()) { it.name }
    val missing = updates.map { it.toolName }.filterNot { it in availableNames }
    if (missing.isNotEmpty()) {
        toolFailure(
            "not_found",
            "部分 MCP 工具不存在：${missing.joinToString()}",
            "missing_tools" to missing,
            "available_tools" to current.commonOptions.tools.map { it.name },
        )
    }
    fun applyTo(config: McpServerConfig): Pair<McpServerConfig, List<JsonObject>> {
        val updatesByName = updates.associateBy { it.toolName }
        val results = config.commonOptions.tools.mapNotNull { tool ->
            val patch = updatesByName[tool.name] ?: return@mapNotNull null
            if (tool.enable == patch.enabled) null else obj(
                "tool_name" to tool.name,
                "before_enabled" to tool.enable,
                "after_enabled" to patch.enabled,
                "changed" to true,
                "modified_fields" to listOf("enabled"),
            )
        }
        val updated = config.clone(
            commonOptions = config.commonOptions.copy(
                tools = config.commonOptions.tools.map { tool ->
                    val patch = updatesByName[tool.name]
                    if (patch == null) tool else tool.copy(enable = patch.enabled)
                },
            ),
        )
        return updated to results
    }
    if (dryRun) {
        val (updated, changes) = applyTo(current)
        return obj(
            "dry_run" to true,
            "updated" to false,
            "changed" to (updated != current),
            "changed_count" to changes.size,
            "atomic" to true,
            "operations" to updates.map { patch ->
                val existing = current.commonOptions.tools.first { it.name == patch.toolName }
                obj(
                    "tool_name" to patch.toolName,
                    "before_enabled" to existing.enable,
                    "after_enabled" to patch.enabled,
                    "changed" to (existing.enable != patch.enabled),
                    "modified_fields" to if (existing.enable != patch.enabled) listOf("enabled") else emptyList<String>(),
                )
            },
            "tools" to updated.commonOptions.tools.filter { it.name in updates.map { update -> update.toolName } }
                .map { it.detailJson(includeSchema = false) },
            "would_write" to (updated != current),
            "revision" to updated.configFingerprint(),
            "current_revision" to current.configFingerprint(),
        )
    }
    var operationResults: List<JsonObject> = emptyList()
    val mutation = backend.updateBound(id) { config ->
        requireExpectedRevision(config, expectedRevision)
        val (updated, changes) = applyTo(config)
        operationResults = updates.map { patch ->
            val before = config.commonOptions.tools.first { it.name == patch.toolName }
            obj(
                "tool_name" to patch.toolName,
                "before_enabled" to before.enable,
                "after_enabled" to patch.enabled,
                "changed" to (before.enable != patch.enabled),
                "modified_fields" to if (before.enable != patch.enabled) listOf("enabled") else emptyList<String>(),
            )
        }
        updated
    }
    return obj(
        "dry_run" to false,
        "updated" to (mutation.before != mutation.after),
        "changed" to (mutation.before != mutation.after),
        "changed_count" to operationResults.count { it["changed"]?.toString() == "true" },
        "atomic" to true,
        "operations" to operationResults,
        "tools" to mutation.after.commonOptions.tools
            .filter { it.name in updates.map { update -> update.toolName }.toSet() }
            .map { it.detailJson(includeSchema = false) },
        "server" to sanitizeMcpServer(
            mutation.after,
            backend.status(id),
            backend.statusUpdatedAt(id),
            includeTools = false,
        ),
        "revision" to mutation.after.configFingerprint(),
    )
}

private suspend fun importMcp(
    scope: SelfResourceStore,
    backend: McpToolBackend,
    args: JsonObject,
): JsonObject {
    val packageObject = args["package"] as? JsonObject
        ?: toolFailure("invalid_argument", "package 必须是对象", "field" to "package")
    val format = packageObject.stringField("format")
    if (format != null && format != MCP_PACKAGE_FORMAT) {
        toolFailure("invalid_argument", "不支持的 MCP 配置包格式：$format", "field" to "package.format")
    }
    val parsed = parseNewMcpServer(packageObject, allowPlaceholder = true)
    val targetName = args.nonBlankStringField("target_name")
        ?: parsed.commonOptions.name.trim()
    if (targetName.isBlank()) toolFailure("invalid_argument", "目标服务器名称不能为空")
    val parsedWithName = if (targetName == parsed.commonOptions.name) parsed else parsed.clone(
        commonOptions = parsed.commonOptions.copy(name = targetName),
    )
    val dryRun = args.boolFieldValue("dry_run") ?: false
    val overwrite = args.boolFieldValue("overwrite") ?: false
    val bind = args.boolFieldValue("bind") ?: true
    val urlOverride = args.nonBlankStringField("url")
    val expectedRevision = parseExpectedRevision(args)
    val existingByName = backend.findByName(targetName)
    val existing = if (existingByName != null && overwrite) existingByName else null
    if (existingByName != null && !overwrite) {
        toolFailure(
            "already_exists",
            "同名 MCP 服务器已存在；如需覆盖请传 overwrite=true",
            "existing_id" to existingByName.id.toString(),
            "name" to existingByName.commonOptions.name,
        )
    }
    if (existingByName != null && overwrite) {
        val settings = scope.readSettings()
        val owner = scope.owner(settings)
        if (existingByName.id !in owner.mcpServers) {
            toolFailure(
                "already_exists",
                "同名 MCP 服务器已存在，但未绑定到当前角色，无法覆盖",
                "existing_id" to existingByName.id.toString(),
                "name" to existingByName.commonOptions.name,
            )
        }
        val refs = settings.assistants
            .filter { it.id != owner.id && existingByName.id in it.mcpServers }
            .map(::assistantReference)
        if (refs.isNotEmpty()) {
            toolFailure(
                "resource_in_use",
                "待覆盖的 MCP 服务器仍被其他角色绑定",
                "referenced_by" to refs,
            )
        }
        requireExpectedRevision(existingByName, expectedRevision)
    }
    val previewMerge = mergeImportedMcpConfig(
        current = existing,
        imported = parsedWithName,
        packageObject = packageObject,
        urlOverride = urlOverride,
    )
    val candidate = previewMerge.config
    val validation = validateMcpConfig(candidate)
    val warnings = buildList {
        addAll(previewMerge.warnings)
        if (!bind) {
            add(
                if (existing == null) {
                    "bind=false：服务器将导入但不绑定到当前角色"
                } else {
                    "bind=false：覆盖导入保留当前绑定状态，不额外解绑"
                },
            )
        }
    }
    val diff = existing?.let { diffMcpConfigs(it, candidate) }
    if (dryRun) {
        return obj(
            "dry_run" to true,
            "imported" to false,
            "valid" to validation.isEmpty(),
            "would_import" to validation.isEmpty(),
            "would_overwrite" to (existing != null),
            "validation" to validation.toJson(),
            "diff" to diff?.toJson(),
            "preview" to sanitizeMcpConfigCore(candidate),
            "warnings" to warnings,
            "url_overridden" to previewMerge.urlOverridden,
            "preserved_headers" to previewMerge.preservedHeaders,
            "preserved_oauth_secrets" to previewMerge.preservedOAuthSecrets,
            "restored_tool_states" to previewMerge.restoredToolStates,
            "secrets_omitted_in_package" to (packageObject.boolFieldValue("secrets_omitted") ?: false),
            "existing_id" to existing?.id?.toString(),
        )
    }
    if (candidate is McpServerConfig.StdioTransportServer ||
        existing is McpServerConfig.StdioTransportServer
    ) {
        rejectModelStdioWrite("mcp_import", existing ?: candidate, candidate)
    }
    if (validation.isNotEmpty()) throwValidation(validation)
    val actualWarnings: List<String>
    val actualDiff: McpConfigDiff?
    val saved: McpServerConfig
    if (existing != null) {
        var latestMerge: McpImportMerge? = null
        val mutation = backend.updateBound(existing.id) { current ->
            requireExpectedRevision(current, expectedRevision)
            val merged = mergeImportedMcpConfig(
                current = current,
                imported = parsedWithName,
                packageObject = packageObject,
                urlOverride = urlOverride,
            )
            val latestIssues = validateMcpConfig(merged.config)
            if (latestIssues.isNotEmpty()) throwValidation(latestIssues)
            latestMerge = merged
            merged.config
        }
        saved = mutation.after
        actualDiff = diffMcpConfigs(mutation.before, mutation.after)
        actualWarnings = buildList {
            addAll(latestMerge?.warnings.orEmpty())
            if (!bind) add("bind=false：覆盖导入保留当前绑定状态，不额外解绑")
        }
    } else {
        saved = backend.createAndBind(candidate)
        if (!bind) {
            scope.update { settings, owner ->
                settings.copy(
                    assistants = settings.assistants.map {
                        if (it.id == owner.id) it.copy(mcpServers = it.mcpServers - saved.id) else it
                    },
                )
            }
        }
        actualDiff = diff
        actualWarnings = warnings
    }
    val actualBound = saved.id in scope.owner(scope.readSettings()).mcpServers
    return obj(
        "dry_run" to false,
        "imported" to true,
        "overwrote" to (existing != null),
        "bound" to actualBound,
        "validation" to validation.toJson(),
        "diff" to actualDiff?.toJson(),
        "warnings" to actualWarnings,
        "url_overridden" to previewMerge.urlOverridden,
        "preserved_headers" to previewMerge.preservedHeaders,
        "preserved_oauth_secrets" to previewMerge.preservedOAuthSecrets,
        "restored_tool_states" to previewMerge.restoredToolStates,
        "server" to sanitizeMcpServer(
            saved,
            backend.status(saved.id),
            backend.statusUpdatedAt(saved.id),
            includeTools = true,
        ),
        "revision" to saved.configFingerprint(),
    )
}

private suspend fun restoreMcpArchive(
    scope: SelfResourceStore,
    backend: McpToolBackend,
    args: JsonObject,
): JsonObject {
    val archiveId = args.nonBlankStringField("archive_id")
        ?: toolFailure("invalid_argument", "archive_id 必填", "field" to "archive_id")
    val archive = backend.loadArchive(archiveId)
        ?: toolFailure("not_found", "未找到 MCP 删除归档", "archive_id" to archiveId)
    val decryptionFailures = McpSecretCodec.decryptionFailureFields(archive.server)
    if (decryptionFailures.isNotEmpty()) {
        toolFailure(
            "credential_decryption_failed",
            "归档中的凭据无法解密，未执行恢复；原密文仍保留",
            "archive_id" to archiveId,
            "fields" to decryptionFailures,
        )
    }
    val newName = args.nonBlankStringField("new_name") ?: archive.server.commonOptions.name
    val candidate = archive.server.clone(
        commonOptions = archive.server.commonOptions.copy(name = newName),
    )
    val validation = validateMcpConfig(candidate)
    val dryRun = args.boolFieldValue("dry_run") ?: false
    val bind = args.boolFieldValue("bind") ?: true
    val conflict = backend.findByName(newName)
    if (conflict != null) {
        toolFailure(
            "already_exists",
            "同名 MCP 服务器已存在，无法恢复；可传 new_name 指定新名称",
            "dry_run" to dryRun,
            "existing_id" to conflict.id.toString(),
            "name" to conflict.commonOptions.name,
        )
    }
    if (dryRun) {
        val settings = scope.readSettings()
        val owner = scope.owner(settings)
        val archivedBoundIds = archive.boundAssistantIds.filter { id ->
            settings.assistants.any { it.id == id }
        }
        val targetAssistants = when {
            !bind -> emptyList()
            archivedBoundIds.isNotEmpty() -> settings.assistants.filter { it.id in archivedBoundIds }
            else -> listOf(owner)
        }
        return obj(
            "dry_run" to true,
            "restored" to false,
            "valid" to validation.isEmpty(),
            "would_restore" to validation.isEmpty(),
            "archive_id" to archiveId,
            "validation" to validation.toJson(),
            "preview" to sanitizeMcpConfigCore(candidate),
            "id_reassigned_on_restore" to true,
            "would_bind_to" to targetAssistants.map(::assistantReference),
            "warnings" to buildList {
                if (archivedBoundIds.isEmpty() && bind) {
                    add("原绑定角色已不存在，恢复后将绑定到当前角色")
                }
            },
        )
    }
    if (candidate is McpServerConfig.StdioTransportServer) {
        rejectModelStdioWrite("mcp_restore", candidate)
    }
    if (validation.isNotEmpty()) throwValidation(validation)
    val restored = backend.restoreArchive(archive, newName, bind)
    val archiveRemoved = runCatching { backend.removeArchive(archiveId) }.getOrDefault(false)
    val actualBound = restored.server.id in scope.owner(scope.readSettings()).mcpServers
    return obj(
        "dry_run" to false,
        "restored" to true,
        "archive_id" to archiveId,
        "archive_removed" to archiveRemoved,
        "server" to sanitizeMcpServer(
            restored.server,
            backend.status(restored.server.id),
            backend.statusUpdatedAt(restored.server.id),
            includeTools = true,
        ),
        "bound" to actualBound,
        "bound_assistants" to restored.boundAssistants,
        "warnings" to restored.warnings,
        "revision" to restored.server.configFingerprint(),
    )
}

private suspend fun requireNameAvailable(
    backend: McpToolBackend,
    name: String,
    excludeId: Uuid? = null,
    dryRun: Boolean = false,
) {
    val existing = backend.findByName(name, excludeId) ?: return
    toolFailure(
        "already_exists",
        "同名 MCP 服务器已存在",
        "dry_run" to dryRun,
        "existing_id" to existing.id.toString(),
        "name" to existing.commonOptions.name,
    )
}

private data class McpToolDiff(
    val added: List<McpTool>,
    val removed: List<McpTool>,
    val descriptionChanged: List<JsonObject>,
    val schemaChanged: List<JsonObject>,
    val unchangedCount: Int,
)

private fun diffMcpTools(before: List<McpTool>, after: List<McpTool>): McpToolDiff {
    val beforeByName = before.associateBy { it.name }
    val afterByName = after.associateBy { it.name }
    val added = after.filter { it.name !in beforeByName }
    val removed = before.filter { it.name !in afterByName }
    val descriptionChanged = mutableListOf<JsonObject>()
    val schemaChanged = mutableListOf<JsonObject>()
    var unchanged = 0
    after.forEach { newTool ->
        val oldTool = beforeByName[newTool.name] ?: return@forEach
        var changed = false
        if (oldTool.description != newTool.description) {
            changed = true
            descriptionChanged += obj(
                "name" to newTool.name,
                "before" to oldTool.description,
                "after" to newTool.description,
            )
        }
        val oldSchema = McpSchemaTools.run {
            oldTool.inputSchema.toJsonElement(oldTool.rawInputSchema)
        }
        val newSchema = McpSchemaTools.run {
            newTool.inputSchema.toJsonElement(newTool.rawInputSchema)
        }
        if (oldSchema != newSchema || oldTool.outputSchema != newTool.outputSchema) {
            changed = true
            schemaChanged += obj(
                "name" to newTool.name,
                "before" to oldSchema,
                "after" to newSchema,
                "output_schema_before" to oldTool.outputSchema,
                "output_schema_after" to newTool.outputSchema,
            )
        }
        if (!changed) unchanged++
    }
    return McpToolDiff(added, removed, descriptionChanged, schemaChanged, unchanged)
}

private fun List<McpConfigIssue>.toJson(): JsonArray = JsonArray(
    map { issue ->
        obj(
            "field" to issue.field,
            "code" to issue.code,
            "message" to issue.message,
        )
    },
)

private fun throwValidation(issues: List<McpConfigIssue>): Nothing {
    toolFailure(
        "validation_failed",
        issues.firstOrNull()?.message ?: "MCP 配置校验失败",
        "issues" to issues.map {
            obj("field" to it.field, "code" to it.code, "message" to it.message)
        },
    )
}

private fun McpConfigDiff.toJson(): JsonObject = obj(
    "changed_fields" to changedFields,
    "changes" to changes,
    "secret_fields_changed" to secretFieldsChanged,
)

private fun McpFailure.toJson(): JsonObject = obj(
    "category" to category,
    "message" to message,
    "retryable" to retryable,
)

private fun JsonObject.requireMcpId(): Uuid =
    uuidFieldValue("server_id")
        ?: uuidFieldValue("id")
        ?: toolFailure(
            "invalid_argument",
            "必须提供 server_id 或 id",
            "field" to "server_id",
        )

private fun rejectModelStdioWrite(
    operation: String,
    vararg configs: McpServerConfig,
) {
    if (configs.none { it is McpServerConfig.StdioTransportServer }) return
    toolFailure(
        "manual_configuration_required",
        "出于安全考虑，模型不能通过 $operation 创建、修改、复制、导入、恢复或试连 stdio MCP 服务器。" +
            "stdio 会启动本机进程，只能由用户在 设置 → MCP 中手动配置 command/args/env/cwd；" +
            "模型可用 dry_run=true 预览配置；已保存的 stdio 服务器请用户在设置页测试连接。",
        "operation" to operation,
        "required_action" to "user_manual_setup",
    )
}

private val serverIdProps: Map<String, JsonObject> = mapOf(
    "server_id" to strField("MCP 服务器 UUID（也兼容旧参数 id）"),
    "id" to strField("旧参数别名，等同于 server_id"),
)

private val mcpConfigFields: Map<String, JsonObject> = mapOf(
    "name" to strField("服务器名称（ASCII 字母数字）"),
    "url" to strField("MCP 服务器地址（http/https）；transport 为 streamable_http/sse 时必填"),
    "transport" to strField("传输协议", enumValues = listOf("streamable_http", "sse", "stdio")),
    "command" to strField("stdio 可执行命令；模型仅可 dry_run 预览，实际保存需用户在设置页配置"),
    "args" to arrayField("stdio 命令参数数组", strField("参数")),
    "env" to anyField("stdio 环境变量对象 {Name: Value} 或 [{name,value}]；敏感值脱敏"),
    "cwd" to strField("stdio 工作目录"),
    "enabled" to boolField("是否启用"),
    "headers" to anyField("请求头对象 {Name: Value} 或 [{name,value}]；脱敏值 •••••••• 可保留旧敏感值"),
    "remove_headers" to arrayField("按名称移除的请求头"),
    "oauth" to anyField("OAuth 配置对象（字段补丁）或 null"),
    "clear_oauth_secrets" to boolField("清除 OAuth 的 client_secret/access_token/refresh_token"),
    "connect_timeout_seconds" to intField("连接超时秒数，1-3600；null 恢复默认", minimum = 1, maximum = 3600),
    "read_timeout_seconds" to intField("读取超时秒数，1-3600；null 恢复默认", minimum = 1, maximum = 3600),
    "write_timeout_seconds" to intField("写入超时秒数，1-3600；null 恢复默认", minimum = 1, maximum = 3600),
    "call_timeout_seconds" to intField("单次工具调用超时秒数，1-3600；null 恢复默认", minimum = 1, maximum = 3600),
    "max_reconnect_attempts" to intField("最大重连次数，0-20；null 恢复默认", minimum = 0, maximum = 20),
    "reconnect_base_delay_ms" to intField("重连基础退避毫秒，100-600000", minimum = 100, maximum = 600_000),
    "reconnect_max_delay_ms" to intField("重连最大退避毫秒，100-600000", minimum = 100, maximum = 600_000),
    "follow_redirects" to boolField("是否跟随 HTTP 重定向；null 恢复默认"),
)

private val mcpConcurrencyFields: Map<String, JsonObject> = mapOf(
    "expected_revision" to strField("读取配置时返回的 revision/fingerprint；不一致返回 conflict"),
    "expected_fingerprint" to strField("expected_revision 的别名"),
)
