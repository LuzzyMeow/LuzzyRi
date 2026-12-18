package me.rerere.rikkahub.data.ai.mcp

import android.content.Context
import androidx.core.net.toUri
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.sse.SSE
import io.ktor.serialization.kotlinx.json.json
import io.modelcontextprotocol.kotlin.sdk.client.Client
import io.modelcontextprotocol.kotlin.sdk.types.ImageContent
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.agent.TOOL_MEDIA_TRANSIENT_METADATA
import me.rerere.ai.ui.UIMessagePart
import me.rerere.oauth.CustomTabsOAuthAuthorizationLauncher
import me.rerere.oauth.OAuthHttpClient
import me.rerere.oauth.OAuthLoopbackCallbackServer
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.files.saveUploadFromBytes
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.utils.JsonInstant
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.io.encoding.Base64
import kotlin.uuid.Uuid

/**
 * MCP 子系统的公共入口。
 *
 * 这里仅协调配置、OAuth、连接注册表与 UI 内容转换；单个服务器的连接状态机由
 * [McpSessionRegistry] 管理，OAuth 协议细节由 [McpOAuthCoordinator] 管理。
 */
class McpManager(
    private val settingsStore: SettingsStore,
    private val appScope: AppScope,
    private val filesManager: FilesManager,
) {
    private companion object {
        const val ARCHIVE_FOLDER = "mcp_archives"
        const val MAX_MCP_IMAGE_COUNT = 16
        const val MAX_MCP_IMAGE_BYTES = 20L * 1024 * 1024
        const val MAX_MCP_IMAGE_TOTAL_BYTES = 32L * 1024 * 1024
    }

    private val archiveMutex = Mutex()
    private val okHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.MINUTES)
        .writeTimeout(120, TimeUnit.SECONDS)
        .followSslRedirects(true)
        .followRedirects(true)
        .build()

    private fun buildHttpClient(client: OkHttpClient): HttpClient = HttpClient(OkHttp) {
        engine {
            preconfigured = client
        }
        install(ContentNegotiation) {
            json(Json {
                prettyPrint = true
                isLenient = true
            })
        }
        install(SSE)
    }

    private val httpClient = buildHttpClient(okHttpClient)
    private val policyHttpClients = ConcurrentHashMap<McpHttpPolicy, HttpClient>()

    private fun httpClientFor(config: McpServerConfig): HttpClient {
        val policy = config.httpPolicy()
        if (policy.connectTimeoutSeconds == null &&
            policy.readTimeoutSeconds == null &&
            policy.writeTimeoutSeconds == null &&
            policy.followRedirects == null
        ) {
            return httpClient
        }
        return policyHttpClients.computeIfAbsent(policy) { key ->
            val customClient = okHttpClient.newBuilder().apply {
                key.connectTimeoutSeconds?.let { connectTimeout(it.coerceIn(1, 3600).toLong(), TimeUnit.SECONDS) }
                key.readTimeoutSeconds?.let { readTimeout(it.coerceIn(1, 3600).toLong(), TimeUnit.SECONDS) }
                key.writeTimeoutSeconds?.let { writeTimeout(it.coerceIn(1, 3600).toLong(), TimeUnit.SECONDS) }
                key.followRedirects?.let {
                    followRedirects(it)
                    followSslRedirects(it)
                }
            }.build()
            buildHttpClient(customClient)
        }
    }

    private val statusStore = McpStatusStore { configId ->
        settingsStore.settingsFlow.value.mcpServers.firstOrNull { it.id == configId }
    }
    private val oauthCallbackServer = OAuthLoopbackCallbackServer(
        port = MCP_OAUTH_CALLBACK_PORT,
        callbackPath = MCP_OAUTH_CALLBACK_PATH,
    )
    private val oauthCoordinator = McpOAuthCoordinator(
        settingsStore = settingsStore,
        appScope = appScope,
        oauthClient = OAuthHttpClient(okHttpClient),
        discoveryClient = McpOAuthDiscoveryClient(okHttpClient),
        callbackServer = oauthCallbackServer,
        authorizationLauncher = CustomTabsOAuthAuthorizationLauncher,
        updateStatus = statusStore::update,
    )
    private val sessionRegistry = McpSessionRegistry(
        settingsStore = settingsStore,
        appScope = appScope,
        httpClientFor = ::httpClientFor,
        oauthCoordinator = oauthCoordinator,
        statusStore = statusStore,
    )

    init {
        appScope.launch {
            settingsStore.settingsFlow
                .map { settings -> settings.mcpServers }
                .distinctUntilChanged()
                .collect(sessionRegistry::reconcile)
        }
    }

    val syncingStatus: StateFlow<Map<Uuid, McpStatus>>
        get() = statusStore.status

    fun statusOf(configId: Uuid): McpStatus = statusStore.status.value[configId] ?: McpStatus.Idle

    fun statusUpdatedAt(configId: Uuid): Long? = statusStore.lastUpdated.value[configId]

    fun getClient(config: McpServerConfig): Client? = sessionRegistry.getClient(config.id)

    fun getStatus(config: McpServerConfig): Flow<McpStatus> = sessionRegistry.getStatus(config.id)

    fun getAllAvailableTools(assistant: Assistant): List<Triple<Uuid, String, McpTool>> {
        val settings = settingsStore.settingsFlow.value
        return settings.mcpServers
            .filter { it.commonOptions.enable && it.id in assistant.mcpServers }
            .flatMap { server ->
                server.commonOptions.tools
                    .filter { tool -> tool.enable }
                    .map { tool -> Triple(server.id, server.commonOptions.name, tool) }
            }
    }

    suspend fun callTool(serverId: Uuid, toolName: String, args: JsonObject): List<UIMessagePart> {
        val result = try {
            sessionRegistry.callTool(serverId, toolName, args)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            val config = settingsStore.settingsFlow.value.mcpServers.firstOrNull { it.id == serverId }
            val message = McpSecretPolicy.redactConfigSecrets(
                config = config,
                message = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.name,
            )
            return listOf(UIMessagePart.Text("Failed to execute MCP tool: $message"))
        }
        var keptImages = 0
        var savedImageBytes = 0L
        var skippedImages = 0
        var oversizedImages = 0
        var invalidImages = 0
        val parts = result.content.mapNotNull { content ->
            when (content) {
                is TextContent -> UIMessagePart.Text(content.text)
                is ImageContent -> {
                    val estimatedBytes = content.data.length.toLong() * 3L / 4L
                    if (estimatedBytes > MAX_MCP_IMAGE_BYTES) {
                        oversizedImages++
                        null
                    } else if (keptImages >= MAX_MCP_IMAGE_COUNT ||
                        savedImageBytes + estimatedBytes > MAX_MCP_IMAGE_TOTAL_BYTES
                    ) {
                        skippedImages++
                        null
                    } else {
                        when (val converted = convertImageContentToFilePart(content)) {
                            is UIMessagePart.Image -> {
                                keptImages++
                                savedImageBytes += estimatedBytes
                                converted
                            }
                            else -> {
                                invalidImages++
                                converted
                            }
                        }
                    }
                }
                else -> UIMessagePart.Text(JsonInstant.encodeToString(content))
            }
        }
        if (skippedImages == 0 && oversizedImages == 0 && invalidImages == 0) return parts
        val reasons = buildList {
            if (skippedImages > 0) add("$skippedImages skipped by count/size budget")
            if (oversizedImages > 0) add("$oversizedImages exceed the $MAX_MCP_IMAGE_BYTES byte image limit")
            if (invalidImages > 0) add("$invalidImages could not be decoded")
        }.joinToString("; ")
        return parts + UIMessagePart.Text(
            "[MCP output truncated: $reasons; " +
                "only $MAX_MCP_IMAGE_COUNT images and $MAX_MCP_IMAGE_TOTAL_BYTES bytes are returned.]"
        )
    }

    suspend fun addClient(config: McpServerConfig) = sessionRegistry.addClient(config)

    suspend fun removeClient(config: McpServerConfig) = sessionRegistry.removeClient(config)

    suspend fun syncAll() = sessionRegistry.syncAll()

    suspend fun refreshServer(configId: Uuid) = sessionRegistry.refreshServer(configId)

    internal suspend fun testConnection(config: McpServerConfig): McpConnectionTestResult =
        sessionRegistry.testConnection(config)

    internal suspend fun archiveServer(
        server: McpServerConfig,
        boundAssistantIds: List<Uuid>,
    ): String = archiveMutex.withLock {
        val archiveId = "mcp-${Uuid.random()}"
        val protectedServer = McpSecretCodec.encodeForStorage(listOf(server)).single()
        val record = McpServerArchive(
            archiveId = archiveId,
            createdAt = System.currentTimeMillis(),
            server = protectedServer,
            boundAssistantIds = boundAssistantIds.distinct(),
        )
        filesManager.saveManagedText(
            folder = ARCHIVE_FOLDER,
            text = JsonInstant.encodeToString(record),
            displayName = "$archiveId.json",
            mimeType = "application/json",
        )
        archiveId
    }

    internal suspend fun listServerArchives(): List<McpServerArchive> = archiveMutex.withLock {
        readArchiveRecords().map { record ->
            record.copy(
                server = McpSecretCodec.decodeForStorage(listOf(record.server)).single(),
            )
        }
    }

    internal suspend fun loadServerArchive(archiveId: String): McpServerArchive? =
        archiveMutex.withLock {
            readArchiveRecords()
                .firstOrNull { it.archiveId == archiveId }
                ?.let { record ->
                    record.copy(
                        server = McpSecretCodec.decodeForStorage(listOf(record.server)).single(),
                    )
                }
        }

    internal suspend fun removeServerArchive(archiveId: String): Boolean = archiveMutex.withLock {
        val entity = filesManager.list(ARCHIVE_FOLDER).firstOrNull { candidate ->
            runCatching {
                val record = JsonInstant.decodeFromString<McpServerArchive>(
                    filesManager.getFile(candidate).readText(),
                )
                record.archiveId == archiveId
            }.getOrDefault(false)
        } ?: return@withLock false
        filesManager.delete(entity.id, deleteFromDisk = true)
    }

    private suspend fun readArchiveRecords(): List<McpServerArchive> {
        val entities = filesManager.list(ARCHIVE_FOLDER)
        return withContext(Dispatchers.IO) {
            entities.mapNotNull { entity ->
                runCatching {
                    JsonInstant.decodeFromString<McpServerArchive>(
                        filesManager.getFile(entity).readText(),
                    )
                }.getOrNull()
                    ?.takeIf { it.format == MCP_ARCHIVE_FORMAT }
            }
        }
    }

    fun startAuthorization(config: McpServerConfig, context: Context) {
        oauthCoordinator.startAuthorization(config, context)
    }

    fun cancelAuthorization(config: McpServerConfig) {
        oauthCoordinator.cancelAuthorization(config.id)
    }

    suspend fun clearAuthorization(config: McpServerConfig) {
        val freshConfig = oauthCoordinator.clearAuthorization(config)
        sessionRegistry.addClient(freshConfig)
    }

    private suspend fun convertImageContentToFilePart(image: ImageContent): UIMessagePart {
        val encodedLimit = MAX_MCP_IMAGE_BYTES * 4L / 3L + 4L
        if (image.data.length.toLong() > encodedLimit) {
            return UIMessagePart.Text(
                "[MCP image omitted: base64 payload exceeds the $MAX_MCP_IMAGE_BYTES byte image limit.]"
            )
        }
        val bytes = runCatching { Base64.decode(image.data) }.getOrElse { error ->
            return UIMessagePart.Text(
                "[MCP image omitted: invalid base64 payload (${error.message ?: error.javaClass.simpleName}).]"
            )
        }
        if (bytes.size.toLong() > MAX_MCP_IMAGE_BYTES) {
            return UIMessagePart.Text(
                "[MCP image omitted: ${bytes.size} bytes exceeds the $MAX_MCP_IMAGE_BYTES byte image limit.]"
            )
        }
        val extension = android.webkit.MimeTypeMap.getSingleton()
            .getExtensionFromMimeType(image.mimeType) ?: "bin"
        val entity = filesManager.saveUploadFromBytes(
            bytes = bytes,
            displayName = "mcp_image.$extension",
            mimeType = image.mimeType,
        )
        return UIMessagePart.Image(
            url = filesManager.getFile(entity).toUri().toString(),
            metadata = buildJsonObject { put(TOOL_MEDIA_TRANSIENT_METADATA, true) },
        )
    }
}
