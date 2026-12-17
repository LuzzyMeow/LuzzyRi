package me.rerere.rikkahub.data.ai.mcp

import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.rikkahub.data.ai.tools.local.isSensitiveHeader as toolSensitiveHeader
import me.rerere.rikkahub.data.ai.tools.local.sanitizeMcpConfigCore
import me.rerere.rikkahub.data.ai.tools.local.validateMcpConfig
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McpSecurityTest {
    private object CodecProtector : McpSecretProtector {
        override fun protect(plaintext: String): String =
            Base64.getUrlEncoder().withoutPadding()
                .encodeToString(plaintext.toByteArray(Charsets.UTF_8))

        override fun unprotect(ciphertext: String): String =
            String(Base64.getUrlDecoder().decode(ciphertext), Charsets.UTF_8)
    }

    private object FailingProtector : McpSecretProtector {
        override fun protect(plaintext: String): String = CodecProtector.protect(plaintext)
        override fun unprotect(ciphertext: String): String = error("keystore key is unavailable")
    }

    private object FailOnProtectProtector : McpSecretProtector {
        override fun protect(plaintext: String): String = error("existing ciphertext must not be re-encrypted")
        override fun unprotect(ciphertext: String): String = error("must not decrypt during save")
    }

    private fun server(
        name: String = "demo",
        url: String = "https://example.com/mcp",
        headers: List<Pair<String, String>> = emptyList(),
        oauth: McpOAuthState? = null,
    ): McpServerConfig = McpServerConfig.StreamableHTTPServer(
        commonOptions = McpCommonOptions(
            name = name,
            headers = headers,
            oauth = oauth,
        ),
        url = url,
    )

    @Test
    fun `sensitive header predicate covers provider api key variants and is shared with tools`() {
        val sensitive = listOf(
            "X-Goog-Api-Key",
            "X-OpenAI-Api-Key",
            "X-API-Key",
            "api_key",
            "Authorization",
            "Proxy-Authorization",
            "Cookie",
            "Set-Cookie",
            "X-Session-Token",
            "X-Client-Secret",
            "X-Password",
            "X-Goog-Credential",
            "X-Amz-Signature",
        )
        val safe = listOf("Accept", "Content-Type", "X-Request-Id", "X-RateLimit-Remaining")
        sensitive.forEach { name ->
            assertTrue(name, McpSecretPolicy.isSensitiveHeader(name))
            assertTrue(name, toolSensitiveHeader(name))
        }
        safe.forEach { name ->
            assertFalse(name, McpSecretPolicy.isSensitiveHeader(name))
            assertFalse(name, toolSensitiveHeader(name))
        }
    }

    @Test
    fun `storage codec encrypts headers oauth and sensitive url query values`() {
        val original = server(
            url = "https://example.com/mcp?token=url-secret-alpha&mode=1#frag",
            headers = listOf(
                "X-Goog-Api-Key" to "header-secret-alpha",
                "X-OpenAI-Api-Key" to "Bearer openai-secret-alpha",
                "X-Trace" to "trace-public",
            ),
            oauth = McpOAuthState(
                enabled = true,
                clientId = "client-id",
                clientSecret = "oauth-secret-alpha",
                accessToken = "access-secret-alpha",
                refreshToken = "refresh-secret-alpha",
            ),
        )

        val encoded = McpSecretCodec.encodeForStorage(listOf(original), CodecProtector).single()
        val serialized = JsonInstant.encodeToString(listOf(encoded))
        listOf(
            "header-secret-alpha",
            "openai-secret-alpha",
            "url-secret-alpha",
            "oauth-secret-alpha",
            "access-secret-alpha",
            "refresh-secret-alpha",
        ).forEach { secret ->
            assertFalse("plaintext leaked: $secret", serialized.contains(secret))
        }
        assertTrue(encoded.commonOptions.headers.first { it.first == "X-Trace" }.second == "trace-public")
        assertTrue(encoded.commonOptions.headers.first { it.first == "X-Goog-Api-Key" }.second.startsWith("enc:"))
        assertTrue(encoded.commonOptions.oauth?.accessToken?.startsWith("enc:") == true)
        assertTrue(encoded.serverUrl.contains("token=enc:"))
        assertTrue(encoded.serverUrl.endsWith("#frag"))

        val decoded = McpSecretCodec.decodeForStorage(listOf(encoded), CodecProtector).single()
        assertEquals(original.commonOptions.headers, decoded.commonOptions.headers)
        assertEquals(original.commonOptions.oauth, decoded.commonOptions.oauth)
        assertEquals(original.serverUrl, decoded.serverUrl)
        assertTrue(decoded.commonOptions.secretFailures.isEmpty())
    }

    @Test
    fun `decrypt failure preserves original ciphertext and exposes explicit failure metadata`() {
        val original = server(
            url = "https://example.com/mcp?token=url-secret-fail#frag",
            headers = listOf("X-Goog-Api-Key" to "header-secret-fail"),
            oauth = McpOAuthState(
                enabled = true,
                clientId = "client-id",
                accessToken = "access-secret-fail",
            ),
        )
        val encoded = McpSecretCodec.encodeForStorage(listOf(original), CodecProtector).single()
        val originalCiphertexts = buildList {
            add(encoded.commonOptions.headers.first { it.first == "X-Goog-Api-Key" }.second)
            add(checkNotNull(encoded.commonOptions.oauth?.accessToken))
            add(encoded.serverUrl.substringAfter("token=").substringBefore("#"))
        }

        val decoded = McpSecretCodec.decodeForStorage(listOf(encoded), FailingProtector).single()
        assertTrue(decoded.commonOptions.headers.none { it.first == "X-Goog-Api-Key" })
        assertNull(decoded.commonOptions.oauth?.accessToken)
        assertFalse(decoded.serverUrl.contains("url-secret-fail"))
        assertTrue(decoded.serverUrl.endsWith("#frag"))

        val failures = McpSecretCodec.decryptionFailureFields(decoded)
        assertEquals(
            listOf(
                "headers.X-Goog-Api-Key",
                "oauth.access_token",
                "url.token",
            ).toSet(),
            failures.toSet(),
        )
        assertEquals(
            originalCiphertexts.toSet(),
            decoded.commonOptions.secretFailures.map { it.encryptedValue }.toSet(),
        )

        val savedAgain = McpSecretCodec.encodeForStorage(listOf(decoded), FailOnProtectProtector).single()
        assertEquals(
            decoded.commonOptions.secretFailures,
            savedAgain.commonOptions.secretFailures,
        )
        assertTrue(savedAgain.commonOptions.headers.none { it.first == "X-Goog-Api-Key" })

        val sanitized = sanitizeMcpConfigCore(decoded).toString()
        assertFalse(sanitized.contains("header-secret-fail"))
        assertFalse(sanitized.contains("access-secret-fail"))
        assertFalse(sanitized.contains("url-secret-fail"))
        assertFalse(sanitized.contains("enc:"))
        assertTrue(sanitizeMcpConfigCore(decoded)["decryption_failures"]!!.jsonArray.isNotEmpty())

        val runtime = McpSecretCodec.runtimeSafeConfig(decoded)
        assertFalse(runtime.serverUrl.contains("enc:"))
        assertFalse(runtime.serverUrl.contains("••••••••"))
    }

    @Test
    fun `url sanitation keeps fragment after query and never returns plaintext fallback`() {
        assertEquals(
            "https://example.com/mcp?token=$MCP_MASKED_SECRET&mode=1#frag",
            McpSecretPolicy.sanitizeUrl("https://example.com/mcp?token=abc&mode=1#frag"),
        )
        assertEquals(
            "https://example.com/mcp#frag",
            McpSecretPolicy.sanitizeUrl("https://example.com/mcp#frag"),
        )
        val malformedEncoding = "https://example.com/mcp?token=secret-alpha&bad=%E0%A4%A#frag"
        val sanitized = McpSecretPolicy.sanitizeUrl(malformedEncoding)
        assertFalse(sanitized.contains("secret-alpha"))
        assertTrue(sanitized.endsWith("#frag"))
        assertTrue(sanitized.startsWith("https://example.com/mcp?token=$MCP_MASKED_SECRET"))

        val placeholderMerge = McpSecretPolicy.replaceMaskedQueryValues(
            url = "https://example.com/mcp?token=$MCP_MASKED_SECRET#frag",
            currentUrl = "https://example.com/mcp?token=current-secret#frag",
        )
        assertEquals("https://example.com/mcp?token=current-secret#frag", placeholderMerge.url)
        assertEquals(listOf("token"), placeholderMerge.resolvedKeys)
        assertTrue(placeholderMerge.unresolvedKeys.isEmpty())

        val unresolved = McpSecretPolicy.replaceMaskedQueryValues(
            url = "https://new.example.com/mcp?token=$MCP_MASKED_SECRET#frag",
            currentUrl = null,
        )
        assertTrue(McpSecretPolicy.hasUrlPlaceholder(unresolved.url))
        assertEquals(listOf("token"), unresolved.unresolvedKeys)
    }

    @Test
    fun `redaction covers short secrets oauth values and sensitive url query values`() {
        val config = server(
            url = "https://example.com/mcp?api_key=ab&token=cd#frag",
            headers = listOf(
                "X-Goog-Api-Key" to "z9",
                "X-OpenAI-Api-Key" to "Bearer q7",
                "Authorization" to "Bearer k3",
            ),
            oauth = McpOAuthState(
                enabled = true,
                clientSecret = "m5",
                accessToken = "n6",
                refreshToken = "p8",
            ),
        )
        val raw = "HTTP 401 from z9 q7 k3 m5 n6 p8 ab cd at ?api_key=ab&token=cd"
        val redacted = McpSecretPolicy.redactConfigSecrets(config, raw)
        listOf("z9", "q7", "k3", "m5", "n6", "p8", " ab ", " cd ").forEach { secret ->
            assertFalse("secret leaked: $secret -> $redacted", redacted.contains(secret))
        }
        assertTrue(redacted.contains(MCP_MASKED_SECRET))

        val authFailure = McpFailureClassifier.classifyMessage(raw, config = config)
        assertEquals("auth_error", authFailure.category)
        assertFalse(authFailure.message.contains("z9"))

        val permissionFailure = McpFailureClassifier.classifyMessage("HTTP 403 Forbidden", config = config)
        assertEquals("permission_error", permissionFailure.category)
    }

    @Test
    fun `validate call redaction masks nested credentials and keeps normal numbers`() {
        val input = Json.parseToJsonElement(
            """
            {
              "query": "ok",
              "max_tokens": 128,
              "options": {
                "password": "pw-secret",
                "api_key": "key-secret",
                "nested": [
                  {"Authorization": "Bearer auth-secret"},
                  {"Cookie": "sid=cookie-secret"}
                ]
              },
              "token": "token-secret"
            }
            """.trimIndent(),
        )
        val redaction = McpSecretPolicy.redactJsonSecrets(input)
        val rendered = redaction.sanitized.toString()
        listOf("pw-secret", "key-secret", "auth-secret", "cookie-secret", "token-secret").forEach {
            assertFalse("secret leaked: $it", rendered.contains(it))
        }
        assertTrue(rendered.contains("\"max_tokens\":128"))
        assertTrue(redaction.redactedPaths.contains("$.options.password"))
        assertTrue(redaction.redactedPaths.contains("$.options.api_key"))
        assertTrue(redaction.redactedPaths.contains("$.options.nested[0].Authorization"))
        assertTrue(redaction.redactedPaths.contains("$.options.nested[1].Cookie"))
        assertTrue(redaction.redactedPaths.contains("$.token"))
    }

    @Test
    fun `oauth endpoints require https except loopback while server url stays http compatible`() {
        val insecureOAuth = server(
            oauth = McpOAuthState(
                enabled = true,
                authorizationEndpoint = "http://auth.example.com/authorize",
                tokenEndpoint = "https://auth.example.com/token",
                registrationEndpoint = "http://registration.example.com/register",
                redirectUri = "http://localhost:8765/callback",
            ),
        )
        val issues = validateMcpConfig(insecureOAuth)
        assertTrue(issues.any { it.field == "oauth.authorization_endpoint" })
        assertTrue(issues.any { it.field == "oauth.registration_endpoint" })
        assertFalse(issues.any { it.field == "oauth.token_endpoint" })
        assertFalse(issues.any { it.field == "oauth.redirect_uri" })

        val loopbackOAuth = server(
            url = "http://192.168.1.20:3000/mcp",
            oauth = McpOAuthState(
                enabled = true,
                authorizationEndpoint = "http://127.0.0.1:9000/authorize",
                tokenEndpoint = "https://auth.example.com/token",
                redirectUri = "http://[::1]:8765/callback",
            ),
        )
        assertTrue(validateMcpConfig(loopbackOAuth).isEmpty())
    }

    @Test
    fun `server names must be ascii alphanumeric to match chat tool names`() {
        assertTrue(validateMcpConfig(server(name = "Alpha1")).isEmpty())
        listOf("我的MCP", "my-mcp", "my mcp", "mcp_server").forEach { name ->
            val issues = validateMcpConfig(server(name = name))
            assertTrue(name, issues.any { it.field == "name" && it.code == "invalid_chars" })
        }
    }
}
