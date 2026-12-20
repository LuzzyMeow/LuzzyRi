package me.rerere.rikkahub.data.ai.mcp

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import me.rerere.ai.core.InputSchema
import kotlin.uuid.Uuid

internal const val MCP_ARCHIVE_FORMAT = "luzzyri-mcp-archive-v1"

/**
 * 解密失败的敏感值只保留原始密文，不回填为可用的运行时凭据。
 *
 * 这样普通读取不会崩溃，重新保存时也不会覆盖原密文；如果密钥恢复可用，
 * 下次解码仍有机会重新解密。
 */
@Serializable
data class McpSecretFailure(
    val kind: String,
    val key: String,
    val encryptedValue: String,
)

@Serializable
data class McpCommonOptions(
    val enable: Boolean = true,
    val name: String = "",
    val headers: List<Pair<String, String>> = emptyList(),
    val tools: List<McpTool> = emptyList(),
    val oauth: McpOAuthState? = null,
    val connectTimeoutSeconds: Int? = null,
    val readTimeoutSeconds: Int? = null,
    val writeTimeoutSeconds: Int? = null,
    val callTimeoutSeconds: Int? = null,
    val maxReconnectAttempts: Int? = null,
    val reconnectBaseDelayMs: Long? = null,
    val reconnectMaxDelayMs: Long? = null,
    val followRedirects: Boolean? = null,
    val secretFailures: List<McpSecretFailure> = emptyList(),
)

/**
 * OAuth 2.1 授权状态，遵循 MCP 授权规范 (2025-11-25)。
 *
 * 持久化了动态客户端注册结果、授权服务器端点以及令牌，用于对需要
 * OAuth 授权的 MCP Server 注入 `Authorization: Bearer` 请求头并支持刷新。
 */
@Serializable
data class McpOAuthState(
    val enabled: Boolean = false,
    val clientId: String? = null,
    val clientSecret: String? = null,
    val authorizationEndpoint: String? = null,
    val tokenEndpoint: String? = null,
    val registrationEndpoint: String? = null,
    val redirectUri: String? = null,
    val scope: String? = null,
    val accessToken: String? = null,
    val refreshToken: String? = null,
    val expiresAt: Long = 0L, // epoch millis, 0 表示未知/不过期
) {
    val isAuthorized: Boolean get() = !accessToken.isNullOrBlank()

    // 脱敏 toString，避免 client_secret / token 随 config 打印到日志
    override fun toString(): String =
        "McpOAuthState(enabled=$enabled, clientId=$clientId, clientSecret=${clientSecret.masked()}, " +
            "authorizationEndpoint=$authorizationEndpoint, tokenEndpoint=$tokenEndpoint, " +
            "registrationEndpoint=$registrationEndpoint, redirectUri=$redirectUri, scope=$scope, " +
            "accessToken=${accessToken.masked()}, refreshToken=${refreshToken.masked()}, expiresAt=$expiresAt)"

    private fun String?.masked(): String = when {
        this == null -> "null"
        isBlank() -> "***"
        else -> "***(${length})"
    }
}

@Serializable
data class McpTool(
    val enable: Boolean = true,
    val name: String = "",
    val description: String? = null,
    val inputSchema: InputSchema? = null,
    val needsApproval: Boolean = false,
    val rawInputSchema: JsonObject? = null,
    val outputSchema: JsonObject? = null,
)

/**
 * 可恢复删除的私有归档。落盘前由 [McpSecretCodec] 加密敏感字段。
 */
@Serializable
data class McpServerArchive(
    val format: String = MCP_ARCHIVE_FORMAT,
    val archiveId: String,
    val createdAt: Long,
    val server: McpServerConfig,
    val boundAssistantIds: List<Uuid> = emptyList(),
)

@Serializable
sealed class McpServerConfig {
    abstract val id: Uuid
    abstract val commonOptions: McpCommonOptions

    abstract fun clone(
        id: Uuid = this.id,
        commonOptions: McpCommonOptions = this.commonOptions
    ): McpServerConfig

    @Serializable
    @SerialName("sse")
    data class SseTransportServer(
        override val id: Uuid = Uuid.random(),
        override val commonOptions: McpCommonOptions = McpCommonOptions(),
        val url: String = "",
    ) : McpServerConfig() {
        override fun clone(id: Uuid, commonOptions: McpCommonOptions): McpServerConfig {
            return copy(id = id, commonOptions = commonOptions)
        }
    }

    @Serializable
    @SerialName("streamable_http")
    data class StreamableHTTPServer(
        override val id: Uuid = Uuid.random(),
        override val commonOptions: McpCommonOptions = McpCommonOptions(),
        val url: String = "",
    ) : McpServerConfig() {
        override fun clone(id: Uuid, commonOptions: McpCommonOptions): McpServerConfig {
            return copy(id = id, commonOptions = commonOptions)
        }
    }

    /**
     * stdio 传输：由应用启动本地子进程，通过标准输入输出交换 JSON-RPC。
     * 适合本机可执行文件、脚本或已安装的 Node/Python MCP 服务器。
     */
    @Serializable
    @SerialName("stdio")
    data class StdioTransportServer(
        override val id: Uuid = Uuid.random(),
        override val commonOptions: McpCommonOptions = McpCommonOptions(),
        val command: String = "",
        val args: List<String> = emptyList(),
        val env: List<Pair<String, String>> = emptyList(),
        val cwd: String = "",
    ) : McpServerConfig() {
        override fun clone(id: Uuid, commonOptions: McpCommonOptions): McpServerConfig {
            return copy(id = id, commonOptions = commonOptions)
        }
    }
}

/** MCP Server 的连接地址（作为 OAuth 的 canonical resource 标识）。 */
val McpServerConfig.serverUrl: String
    get() = when (this) {
        is McpServerConfig.SseTransportServer -> url
        is McpServerConfig.StreamableHTTPServer -> url
        is McpServerConfig.StdioTransportServer -> ""
    }
