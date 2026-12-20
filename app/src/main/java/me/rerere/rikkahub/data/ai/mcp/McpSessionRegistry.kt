package me.rerere.rikkahub.data.ai.mcp

import android.util.Log
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.util.StringValues
import io.modelcontextprotocol.kotlin.sdk.client.Client
import io.modelcontextprotocol.kotlin.sdk.client.SseClientTransport
import io.modelcontextprotocol.kotlin.sdk.client.StdioClientTransport
import io.modelcontextprotocol.kotlin.sdk.client.StreamableHttpClientTransport
import io.modelcontextprotocol.kotlin.sdk.shared.AbstractTransport
import io.modelcontextprotocol.kotlin.sdk.shared.RequestOptions
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequest
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequestParams
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.Tool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.io.asSink
import kotlinx.io.asSource
import kotlinx.io.buffered
import kotlinx.serialization.json.JsonObject
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.datastore.SettingsStore
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.io.File
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

private const val TAG = "McpSessionRegistry"
private const val MAX_RECONNECT_ATTEMPTS = 5
private const val BASE_RECONNECT_DELAY_MS = 1000L
private const val MAX_RECONNECT_DELAY_MS = 30000L

/** 单个 MCP Server 的全部运行时状态。 */
private class McpSession(initialConfig: McpServerConfig) {
    @Volatile
    var config: McpServerConfig = initialConfig

    @Volatile
    var client: Client? = null

    @Volatile
    var connectedConfig: McpServerConfig? = null

    val lifecycleMutex = Mutex()
    var reconnectJob: Job? = null
    var reconnectAttempt: Int = 0
}

private sealed interface ConnectResult {
    data object Success : ConnectResult
    data object Stale : ConnectResult
    data object NeedsAuthorization : ConnectResult
    data object Failed : ConnectResult
}

internal class McpClientUnavailableException(message: String) : IllegalStateException(message)

internal class McpStatusStore(
    private val configLookup: (Uuid) -> McpServerConfig? = { null },
) {
    private val _status = MutableStateFlow<Map<Uuid, McpStatus>>(emptyMap())
    val status: StateFlow<Map<Uuid, McpStatus>> = _status.asStateFlow()
    private val _lastUpdated = MutableStateFlow<Map<Uuid, Long>>(emptyMap())
    val lastUpdated: StateFlow<Map<Uuid, Long>> = _lastUpdated.asStateFlow()

    fun get(configId: Uuid): Flow<McpStatus> =
        status.map { it[configId] ?: McpStatus.Idle }.distinctUntilChanged()

    fun update(configId: Uuid, status: McpStatus) {
        val safeStatus = sanitizeStatus(status, configLookup(configId))
        _status.update { current -> current + (configId to safeStatus) }
        _lastUpdated.update { current -> current + (configId to System.currentTimeMillis()) }
    }

    fun remove(configId: Uuid) {
        _status.update { current -> current - configId }
        _lastUpdated.update { current -> current - configId }
    }

    private fun sanitizeStatus(status: McpStatus, config: McpServerConfig?): McpStatus =
        if (status is McpStatus.Error) {
            status.copy(
                message = McpSecretPolicy.redactConfigSecrets(config, status.message),
                detail = status.detail?.let { McpSecretPolicy.redactConfigSecrets(config, it) },
            )
        } else {
            status
        }
}

/**
 * MCP 连接运行时注册表。
 *
 * 每个 serverId 对应一个 [McpSession]，该 Session 的连接、同步、关闭和重连通过同一把 Mutex 串行执行。
 * Client 只有在 connect 与首次工具同步都成功后才对外可见。
 */
internal class McpSessionRegistry(
    private val settingsStore: SettingsStore,
    private val appScope: AppScope,
    private val httpClientFor: (McpServerConfig) -> HttpClient,
    private val oauthCoordinator: McpOAuthCoordinator,
    private val statusStore: McpStatusStore,
) {
    private val sessions = ConcurrentHashMap<Uuid, McpSession>()
    private val clientTransports = ConcurrentHashMap<Client, AbstractTransport>()
    private val stdioProcesses = ConcurrentHashMap<AbstractTransport, Process>()

    fun getClient(configId: Uuid): Client? = sessions[configId]?.client

    fun getStatus(configId: Uuid): Flow<McpStatus> = statusStore.get(configId)

    fun reconcile(configs: List<McpServerConfig>) {
        val activeConfigs = configs
            .filter { it.commonOptions.enable && it.commonOptions.name.isNotBlank() }
            .associateBy { it.id }

        (sessions.keys - activeConfigs.keys).forEach { configId ->
            val detached = sessions.remove(configId) ?: return@forEach
            oauthCoordinator.forget(configId)
            statusStore.remove(configId)
            appScope.launch { closeSession(detached) }
        }

        activeConfigs.values.forEach { newConfig ->
            val existing = sessions[newConfig.id]
            if (existing == null) {
                val session = McpSession(newConfig)
                if (sessions.putIfAbsent(newConfig.id, session) == null) {
                    appScope.launch { addClient(newConfig) }
                }
                return@forEach
            }

            val mustReconnect = !hasSameConnectionParameters(existing.config, newConfig)
            existing.config = newConfig
            if (mustReconnect) {
                appScope.launch { addClient(newConfig) }
            }
        }
    }

    suspend fun callTool(serverId: Uuid, toolName: String, args: JsonObject): CallToolResult {
        val session = sessions[serverId]
            ?: throw McpClientUnavailableException("No MCP session for server $serverId")
        val freshConfig = oauthCoordinator.ensureFreshToken(session.config)
        if (!hasSameConnectionParameters(session.connectedConfig, freshConfig)) {
            session.config = freshConfig
            addClient(freshConfig)
        }

        val sdkClient = session.client
            ?: throw McpClientUnavailableException("MCP client $serverId is not connected")
        val config = session.connectedConfig ?: session.config
        Log.i(TAG, "Calling tool $toolName on $serverId (${config.commonOptions.name})")
        return try {
            sdkClient.callTool(
                request = CallToolRequest(
                    params = CallToolRequestParams(name = toolName, arguments = args),
                ),
                options = RequestOptions(
                    timeout = (config.commonOptions.callTimeoutSeconds ?: 120)
                        .coerceIn(1, 3600)
                        .seconds,
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (oauthCoordinator.needsAuthorization(McpSecretCodec.runtimeSafeConfig(config), e)) {
                statusStore.update(config.id, McpStatus.NeedsAuthorization)
            }
            throw e
        }
    }

    suspend fun addClient(configInput: McpServerConfig) {
        // SettingsStore 是配置真源。旧任务排队后可能晚于新配置执行，不能再写回旧快照。
        val desiredConfig = settingsStore.settingsFlow.value.mcpServers.find { it.id == configInput.id }
        if (desiredConfig == null) {
            removeClient(configInput)
            return
        }
        if (!desiredConfig.commonOptions.enable || desiredConfig.commonOptions.name.isBlank()) {
            removeClient(desiredConfig)
            return
        }

        val session = sessions.computeIfAbsent(desiredConfig.id) { McpSession(desiredConfig) }
        session.config = desiredConfig
        connectSession(
            session = session,
            requestedConfig = desiredConfig,
            cancelPendingReconnect = true,
            forceReconnect = false,
        )
    }

    suspend fun removeClient(config: McpServerConfig) {
        val session = sessions.remove(config.id)
        oauthCoordinator.forget(config.id)
        if (session != null) closeSession(session)
        statusStore.remove(config.id)
    }

    suspend fun syncAll() {
        sessions.values.toList().forEach { session -> syncSession(session) }
    }

    /** 立即重新向指定服务器请求工具清单；未连接时会尝试建立连接。 */
    suspend fun refreshServer(configId: Uuid) {
        val config = settingsStore.settingsFlow.value.mcpServers.find { it.id == configId }
            ?: throw McpClientUnavailableException("MCP server $configId not found")
        if (!config.commonOptions.enable) {
            throw IllegalArgumentException("MCP server is disabled")
        }
        val session = sessions[configId]
        if (session == null || session.client == null) {
            addClient(config)
        } else {
            syncSession(session)
        }
    }

    /**
     * 使用临时连接测试配置，不修改已保存设置或连接状态。
     * 成功后返回服务器工具名列表，失败返回分类结果。
     */
    suspend fun testConnection(input: McpServerConfig): McpConnectionTestResult = withContext(Dispatchers.IO) {
        val started = System.nanoTime()
        var sdkClient: Client? = null
        var transport: AbstractTransport? = null
        val connectTimeout = (input.commonOptions.connectTimeoutSeconds ?: 20).coerceIn(1, 3600)
        val timeoutSeconds = (connectTimeout + 30).coerceAtMost(3900).toLong()
        try {
            val toolNames = withTimeout(timeoutSeconds.seconds) {
                val client = createSdkClient(input)
                sdkClient = client
                val createdTransport = createTransport(input)
                transport = createdTransport
                clientTransports[client] = createdTransport
                client.connect(createdTransport)
                client.listTools().tools.map { it.name }
            }
            McpConnectionTestResult(
                success = true,
                durationMs = (System.nanoTime() - started) / 1_000_000,
                toolNames = toolNames,
            )
        } catch (e: TimeoutCancellationException) {
            McpConnectionTestResult(
                success = false,
                durationMs = (System.nanoTime() - started) / 1_000_000,
                failure = McpFailure("timeout", "连接测试超过 ${timeoutSeconds} 秒", retryable = true),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            McpConnectionTestResult(
                success = false,
                durationMs = (System.nanoTime() - started) / 1_000_000,
                failure = McpFailureClassifier.classify(e, input),
            )
        } finally {
            if (sdkClient != null) {
                runCatching { closeClient(sdkClient!!, input) }
                    .onFailure {
                        val safeMessage = McpSecretPolicy.redactConfigSecrets(
                            input,
                            it.message?.takeIf { message -> message.isNotBlank() }
                                ?: it.javaClass.simpleName,
                        )
                        Log.w(TAG, "Failed to close MCP test client for ${input.commonOptions.name}: $safeMessage")
                    }
            } else {
                destroyStdioProcess(transport)
            }
        }
    }

    private suspend fun connectSession(
        session: McpSession,
        requestedConfig: McpServerConfig,
        cancelPendingReconnect: Boolean,
        forceReconnect: Boolean,
    ): ConnectResult = withContext(Dispatchers.IO) {
        session.lifecycleMutex.withLock {
            if (sessions[requestedConfig.id] !== session) return@withLock ConnectResult.Stale
            if (!hasSameConnectionParameters(session.config, requestedConfig)) {
                return@withLock ConnectResult.Stale
            }

            if (cancelPendingReconnect) {
                session.reconnectJob?.cancel()
                session.reconnectJob = null
                session.reconnectAttempt = 0
            }

            val config = oauthCoordinator.ensureFreshToken(session.config)
            session.config = config
            if (!forceReconnect &&
                session.client != null &&
                hasSameConnectionParameters(session.connectedConfig, config)
            ) {
                return@withLock ConnectResult.Success
            }

            statusStore.update(config.id, McpStatus.Connecting)
            val oldClient = session.client
            session.client = null
            session.connectedConfig = null
            oldClient?.let { closeClient(it, config) }

            var sdkClient: Client? = null
            var transport: AbstractTransport? = null
            try {
                val createdClient = createSdkClient(config)
                sdkClient = createdClient
                val createdTransport = createTransport(config)
                transport = createdTransport
                clientTransports[createdClient] = createdTransport
                installTransportCallbacks(config, createdClient, createdTransport)

                createdClient.connect(createdTransport)
                val syncedConfig = syncTools(session, createdClient, config)
                if (sessions[config.id] !== session ||
                    !hasSameConnectionParameters(config, syncedConfig)
                ) {
                    closeClient(createdClient, config)
                    return@withLock ConnectResult.Stale
                }

                session.config = syncedConfig
                session.connectedConfig = syncedConfig
                session.client = createdClient
                session.reconnectAttempt = 0
                statusStore.update(config.id, McpStatus.Connected)
                Log.i(TAG, "Connected MCP server ${config.id} (${config.commonOptions.name})")
                ConnectResult.Success
            } catch (e: CancellationException) {
                cleanupFailedConnection(sdkClient, transport, config)
                throw e
            } catch (e: Throwable) {
                cleanupFailedConnection(sdkClient, transport, config)
                val safeMessage = McpSecretPolicy.redactConfigSecrets(
                    config,
                    e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName,
                )
                Log.e(TAG, "Failed to connect MCP server ${config.id}: $safeMessage")
                if (oauthCoordinator.needsAuthorization(McpSecretCodec.runtimeSafeConfig(config), e)) {
                    statusStore.update(config.id, McpStatus.NeedsAuthorization)
                    ConnectResult.NeedsAuthorization
                } else {
                    statusStore.update(
                        config.id,
                        McpStatus.Error.from(
                            e,
                            redact = { McpSecretPolicy.redactConfigSecrets(config, it) },
                        ),
                    )
                    ConnectResult.Failed
                }
            }
        }
    }

    private suspend fun cleanupFailedConnection(
        client: Client?,
        transport: AbstractTransport?,
        config: McpServerConfig,
    ) {
        if (client != null) {
            closeClient(client, config)
        } else {
            destroyStdioProcess(transport)
        }
    }

    private suspend fun syncSession(session: McpSession) {
        val config = session.config
        if (session.client == null) {
            addClient(config)
            return
        }

        var reconnectConfig: McpServerConfig? = null
        withContext(Dispatchers.IO) {
            session.lifecycleMutex.withLock {
                val sdkClient = session.client ?: return@withLock
                val connectedConfig = session.connectedConfig ?: return@withLock
                statusStore.update(config.id, McpStatus.Connecting)
                try {
                    val syncedConfig = syncTools(session, sdkClient, session.config)
                    session.config = syncedConfig
                    if (hasSameConnectionParameters(connectedConfig, syncedConfig)) {
                        session.connectedConfig = syncedConfig
                        statusStore.update(config.id, McpStatus.Connected)
                    } else {
                        reconnectConfig = syncedConfig
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (oauthCoordinator.needsAuthorization(McpSecretCodec.runtimeSafeConfig(config), e)) {
                        statusStore.update(config.id, McpStatus.NeedsAuthorization)
                    } else {
                        statusStore.update(
                            config.id,
                            McpStatus.Error.from(
                                e,
                                redact = { McpSecretPolicy.redactConfigSecrets(config, it) },
                            ),
                        )
                    }
                }
            }
        }
        reconnectConfig?.let { addClient(it) }
    }

    private suspend fun syncTools(
        session: McpSession,
        sdkClient: Client,
        connectionConfig: McpServerConfig,
    ): McpServerConfig {
        val serverTools = sdkClient.listTools().tools
        Log.i(TAG, "Synced ${serverTools.size} tools from ${connectionConfig.id}")
        var updatedConfig = connectionConfig
        settingsStore.update { old ->
            old.copy(
                mcpServers = old.mcpServers.map { storedConfig ->
                    if (storedConfig.id != connectionConfig.id) return@map storedConfig
                    val tools = mergeTools(storedConfig.commonOptions.tools, serverTools)
                    storedConfig.clone(commonOptions = storedConfig.commonOptions.copy(tools = tools))
                        .also { updatedConfig = it }
                }
            )
        }
        session.config = updatedConfig
        return updatedConfig
    }

    private fun installTransportCallbacks(
        config: McpServerConfig,
        sdkClient: Client,
        transport: AbstractTransport,
    ) {
        transport.onClose {
            Log.i(TAG, "Transport closed for ${config.id} (${config.commonOptions.name})")
            requestReconnect(config.id, sdkClient)
        }
        transport.onError { error ->
            val safeMessage = McpSecretPolicy.redactConfigSecrets(
                config,
                error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName,
            )
            Log.e(TAG, "Transport error for ${config.id}: $safeMessage")
            if (!isSseStreamGiveUpError(error)) requestReconnect(config.id, sdkClient)
        }
    }

    /** 合并重复的 onError/onClose 通知，并保证每个 Session 最多只有一个重连任务。 */
    private fun requestReconnect(
        configId: Uuid,
        sourceClient: Client?,
        retryAfterFailure: Boolean = false,
    ) {
        appScope.launch {
            val session = sessions[configId] ?: return@launch
            session.lifecycleMutex.withLock {
                if (sessions[configId] !== session) return@withLock
                if (sourceClient != null && session.client !== sourceClient) return@withLock
                if (!retryAfterFailure && statusStore.status.value[configId] != McpStatus.Connected) {
                    return@withLock
                }
                if (session.reconnectJob?.isActive == true) return@withLock

                val attempt = session.reconnectAttempt + 1
                val maxAttempts = session.config.commonOptions.maxReconnectAttempts
                    ?.coerceIn(0, 20)
                    ?: MAX_RECONNECT_ATTEMPTS
                if (attempt > maxAttempts) {
                    val failedClient = session.client
                    session.client = null
                    session.connectedConfig = null
                    failedClient?.let { closeClient(it, session.config) }
                    statusStore.update(configId, McpStatus.Error("连接断开，已达最大重连次数"))
                    return@withLock
                }

                session.reconnectAttempt = attempt
                statusStore.update(configId, McpStatus.Reconnecting(attempt, maxAttempts))
                session.reconnectJob = appScope.launch {
                    reconnectAfterDelay(session, calculateBackoffDelay(attempt, session.config))
                }
            }
        }
    }

    private suspend fun reconnectAfterDelay(session: McpSession, delayMs: Long) {
        val runningJob = currentCoroutineContext().job
        var retry = false
        try {
            delay(delayMs)
            val latestConfig = settingsStore.settingsFlow.value.mcpServers.find {
                it.id == session.config.id &&
                    it.commonOptions.enable &&
                    it.commonOptions.name.isNotBlank()
            } ?: return
            session.config = latestConfig
            retry = connectSession(
                session = session,
                requestedConfig = latestConfig,
                cancelPendingReconnect = false,
                forceReconnect = true,
            ) == ConnectResult.Failed
        } catch (e: CancellationException) {
            throw e
        } finally {
            withContext(NonCancellable) {
                session.lifecycleMutex.withLock {
                    if (session.reconnectJob === runningJob) session.reconnectJob = null
                }
            }
        }

        if (retry) requestReconnect(session.config.id, sourceClient = null, retryAfterFailure = true)
    }

    private suspend fun closeSession(session: McpSession) = withContext(Dispatchers.IO) {
        session.lifecycleMutex.withLock {
            session.reconnectJob?.cancel()
            session.reconnectJob = null
            session.reconnectAttempt = 0
            val sdkClient = session.client
            session.client = null
            session.connectedConfig = null
            sdkClient?.let { closeClient(it, session.config) }
        }
    }

    private suspend fun closeClient(client: Client, config: McpServerConfig) {
        val transport = clientTransports.remove(client)
        runCatching { client.close() }
            .onFailure {
                val safeMessage = McpSecretPolicy.redactConfigSecrets(
                    config,
                    it.message?.takeIf { message -> message.isNotBlank() } ?: it.javaClass.simpleName,
                )
                Log.w(TAG, "Failed to close MCP client ${config.commonOptions.name}: $safeMessage")
            }
        destroyStdioProcess(transport)
    }

    private fun createSdkClient(config: McpServerConfig): Client = Client(
        clientInfo = Implementation(name = config.commonOptions.name, version = "1.0")
    )

    private fun createTransport(config: McpServerConfig): AbstractTransport = when (
        val safeConfig = McpSecretCodec.runtimeSafeConfig(config)
    ) {
        is McpServerConfig.SseTransportServer -> SseClientTransport(
            urlString = safeConfig.url,
            client = httpClientFor(safeConfig),
            requestBuilder = { appendResolvedHeaders(safeConfig) },
        )

        is McpServerConfig.StreamableHTTPServer -> StreamableHttpClientTransport(
            url = safeConfig.url,
            client = httpClientFor(safeConfig),
            requestBuilder = { appendResolvedHeaders(safeConfig) },
        )

        is McpServerConfig.StdioTransportServer -> createStdioTransport(safeConfig)
    }

    private fun createStdioTransport(config: McpServerConfig.StdioTransportServer): AbstractTransport {
        val command = config.command.trim()
        require(command.isNotEmpty()) {
            "stdio MCP server ${config.commonOptions.name.ifBlank { config.id.toString() }} has no command"
        }
        val builder = ProcessBuilder(listOf(command) + config.args)
        config.cwd.trim().takeIf { it.isNotEmpty() }?.let { builder.directory(File(it)) }
        config.env.forEach { (name, value) ->
            if (name.isNotBlank()) builder.environment()[name] = value
        }
        builder.redirectErrorStream(false)
        var process: Process? = null
        return try {
            val started = builder.start()
            process = started
            val transport = StdioClientTransport(
                started.inputStream.asSource().buffered(),
                started.outputStream.asSink().buffered(),
                started.errorStream.asSource().buffered(),
            )
            stdioProcesses[transport] = started
            transport
        } catch (error: Throwable) {
            process?.let { destroyProcess(it) }
            throw error
        }
    }

    private fun destroyStdioProcess(transport: AbstractTransport?) {
        val process = transport?.let { stdioProcesses.remove(it) } ?: return
        destroyProcess(process)
    }

    private fun destroyProcess(process: Process) {
        runCatching { process.destroy() }
        runCatching {
            if (!process.waitFor(500, TimeUnit.MILLISECONDS)) process.destroyForcibly()
        }
    }

    private fun HttpRequestBuilder.appendResolvedHeaders(config: McpServerConfig) {
        headers.appendAll(StringValues.build {
            config.resolvedHeaders().forEach { (name, value) -> append(name, value) }
        })
    }

    private fun calculateBackoffDelay(attempt: Int, config: McpServerConfig): Long {
        val baseDelay = (config.commonOptions.reconnectBaseDelayMs ?: BASE_RECONNECT_DELAY_MS)
            .coerceIn(100L, 600_000L)
        val maxDelay = (config.commonOptions.reconnectMaxDelayMs ?: MAX_RECONNECT_DELAY_MS)
            .coerceIn(baseDelay, 600_000L)
        val exponentialDelay = baseDelay * (1L shl (attempt - 1).coerceAtMost(10))
        return exponentialDelay.coerceAtMost(maxDelay)
    }

    private fun isSseStreamGiveUpError(error: Throwable): Boolean {
        val message = generateSequence(error) { it.cause }
            .mapNotNull { it.message }
            .joinToString(" ")
        return message.contains("Maximum reconnection attempts exceeded", ignoreCase = true)
    }
}

/** 只包含会影响实际连接的字段；工具开关和 Schema 变化不会触发重连。 */
internal data class McpConnectionKey(
    val transportType: String,
    val serverUrl: String,
    val clientName: String,
    val headers: List<Pair<String, String>>,
    val policy: McpPolicyKey,
    val command: String = "",
    val args: List<String> = emptyList(),
    val env: List<Pair<String, String>> = emptyList(),
    val cwd: String = "",
)

internal data class McpPolicyKey(
    val connectTimeoutSeconds: Int?,
    val readTimeoutSeconds: Int?,
    val writeTimeoutSeconds: Int?,
    val callTimeoutSeconds: Int?,
    val maxReconnectAttempts: Int?,
    val reconnectBaseDelayMs: Long?,
    val reconnectMaxDelayMs: Long?,
    val followRedirects: Boolean?,
)

internal fun McpServerConfig.connectionKey(): McpConnectionKey = McpConnectionKey(
    transportType = when (this) {
        is McpServerConfig.SseTransportServer -> "sse"
        is McpServerConfig.StreamableHTTPServer -> "streamable_http"
        is McpServerConfig.StdioTransportServer -> "stdio"
    },
    serverUrl = serverUrl,
    clientName = commonOptions.name,
    headers = resolvedHeaders(),
    policy = McpPolicyKey(
        connectTimeoutSeconds = commonOptions.connectTimeoutSeconds,
        readTimeoutSeconds = commonOptions.readTimeoutSeconds,
        writeTimeoutSeconds = commonOptions.writeTimeoutSeconds,
        callTimeoutSeconds = commonOptions.callTimeoutSeconds,
        maxReconnectAttempts = commonOptions.maxReconnectAttempts,
        reconnectBaseDelayMs = commonOptions.reconnectBaseDelayMs,
        reconnectMaxDelayMs = commonOptions.reconnectMaxDelayMs,
        followRedirects = commonOptions.followRedirects,
    ),
    command = (this as? McpServerConfig.StdioTransportServer)?.command.orEmpty(),
    args = (this as? McpServerConfig.StdioTransportServer)?.args.orEmpty(),
    env = (this as? McpServerConfig.StdioTransportServer)?.env
        ?.sortedWith(compareBy({ it.first }, { it.second }))
        .orEmpty(),
    cwd = (this as? McpServerConfig.StdioTransportServer)?.cwd.orEmpty(),
)

private fun hasSameConnectionParameters(
    left: McpServerConfig?,
    right: McpServerConfig?,
): Boolean = left != null && right != null && left.connectionKey() == right.connectionKey()

private fun McpServerConfig.resolvedHeaders(): List<Pair<String, String>> {
    // 设置页“添加请求头”后未填写会留下空名称，OkHttp 会直接抛出 "name is empty"
    val base = commonOptions.headers.filter {
        it.first.isNotBlank() && !McpSecretPolicy.isEncryptedValue(it.second)
    }
    val token = commonOptions.oauth?.takeIf { it.enabled }?.accessToken
    val hasAuthorization = base.any { it.first.equals("Authorization", ignoreCase = true) }
    return if (!token.isNullOrBlank() && !hasAuthorization) {
        base + ("Authorization" to "Bearer $token")
    } else {
        base
    }
}

internal fun mergeTools(storedTools: List<McpTool>, serverTools: List<Tool>): List<McpTool> {
    val toolsByName = storedTools.associateBy { it.name }
    return serverTools.map { serverTool ->
        val rawInputSchema = serverTool.toRawInputSchema()
        val outputSchema = serverTool.toRawOutputSchema()
        toolsByName[serverTool.name]?.copy(
            description = serverTool.description,
            inputSchema = serverTool.inputSchema.toSchema(),
            rawInputSchema = rawInputSchema,
            outputSchema = outputSchema,
        ) ?: McpTool(
            name = serverTool.name,
            description = serverTool.description,
            enable = true,
            inputSchema = serverTool.inputSchema.toSchema(),
            rawInputSchema = rawInputSchema,
            outputSchema = outputSchema,
        )
    }
}
