package com.mine.minechat.core.tools.mcp

import com.mine.minechat.core.domain.repository.ToolSettingsRepository
import com.mine.minechat.core.domain.tool.McpOAuthCoordinator
import com.mine.minechat.core.domain.tool.McpOAuthResult
import com.mine.minechat.core.model.McpServer
import com.mine.minechat.core.model.McpTransport
import com.mine.minechat.core.model.ToolAccess
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.net.InetSocketAddress
import java.net.URI
import java.net.URLDecoder
import java.util.Base64

// MCP 多模态/结构化结果解析、annotations 映射与 OAuth 2.1 PKCE 发现/动态注册/换票回归。
class McpResultParserAndOAuthTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `解析多模态内容块图像落盘并保留 structuredContent 与 annotations`(@TempDir tempDir: File) {
        val toolsRaw = json.parseToJsonElement(
            """[
              {"name":"read_doc","description":"read","inputSchema":{"type":"object"},"annotations":{"readOnlyHint":true}},
              {"name":"wipe_db","description":"wipe","inputSchema":{"type":"object"},"annotations":{"destructiveHint":true}}
            ]""",
        ).jsonArray
        val defs = McpResultParser.parseToolDefinitions("srv", toolsRaw)
        assertEquals(ToolAccess.READ, defs[0].access)
        assertEquals(ToolAccess.CHANGE, defs[1].access)

        val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
        val b64 = Base64.getEncoder().encodeToString(pngBytes)
        val resultJson = json.parseToJsonElement(
            """{
              "isError": false,
              "content": [
                {"type":"text","text":"hello"},
                {"type":"image","mimeType":"image/png","data":"$b64"},
                {"type":"audio","mimeType":"audio/wav","data":"AQID"},
                {"type":"resource_link","name":"spec","uri":"https://mcp.dev/spec","mimeType":"text/markdown"},
                {"type":"resource","resource":{"uri":"file:///a.txt","text":"inline-body"}}
              ],
              "structuredContent": {"count": 42}
            }""",
        ).jsonObject

        val parsed = McpResultParser.parseToolResult(resultJson, tempDir)
        assertEquals(1, parsed.images.size)
        assertEquals(parsed.images, parsed.modelImages)
        assertTrue(parsed.images.single().startsWith("file://"))
        assertTrue(parsed.text.contains("hello"))
        assertTrue(parsed.text.contains("[audio: audio/wav, 3 bytes]"))
        assertTrue(parsed.text.contains("https://mcp.dev/spec"))
        assertTrue(parsed.text.contains("inline-body"))
        assertTrue(parsed.text.contains("42"))
    }

    @Test
    fun `OAuth 2_1 发现动态注册 PKCE 与回调换票全链跑通`() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val base = "http://127.0.0.1:${server.address.port}"
        server.createContext("/.well-known/oauth-protected-resource") { ex ->
            val body = """{"resource":"$base/mcp","authorization_servers":["$base"],"scopes_supported":["mcp:tools"]}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/.well-known/oauth-authorization-server") { ex ->
            val body = """{"authorization_endpoint":"$base/authorize","token_endpoint":"$base/token","registration_endpoint":"$base/register"}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/register") { ex ->
            val body = """{"client_id":"dyn-client-1"}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(201, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/token") { ex ->
            val form = ex.requestBody.bufferedReader().readText()
            assertTrue(form.contains("grant_type=authorization_code"))
            assertTrue(form.contains("code_verifier="))
            val body = """{"access_token":"tok-abc","refresh_token":"ref-xyz","expires_in":3600}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val tokenFlow = MutableStateFlow<Map<String, String>>(emptyMap())
            val settings = object : ToolSettingsRepository {
                override val vercelGatewayApiKey = MutableStateFlow("")
                override suspend fun setVercelGatewayApiKey(apiKey: String) = Unit
                override val hanimeCookie = MutableStateFlow("")
                override suspend fun setHanimeCookie(cookie: String) = Unit
                override val mcpLongTaskServerIds = MutableStateFlow(emptySet<String>())
                override suspend fun setMcpLongTask(serverId: String, enabled: Boolean) = Unit
                override val mcpOAuthTokens = tokenFlow
                override suspend fun setMcpOAuthToken(serverId: String, tokenJson: String?) {
                    tokenFlow.value = if (tokenJson.isNullOrBlank()) tokenFlow.value - serverId
                    else tokenFlow.value + (serverId to tokenJson)
                }
            }
            val coordScope = CoroutineScope(SupervisorJob())
            val coordinator = McpOAuthCoordinatorImpl(OkHttpClient(), settings, coordScope)
            val mcp = McpServer("srv-1", "OAuthSrv", McpTransport.HTTP, "$base/mcp")
            val authUrl = coordinator.startAuthorization(mcp)
            val query = URI.create(authUrl).rawQuery.split('&').associate {
                val i = it.indexOf('=')
                URLDecoder.decode(it.substring(0, i), "UTF-8") to URLDecoder.decode(it.substring(i + 1), "UTF-8")
            }
            assertEquals("dyn-client-1", query["client_id"])
            assertEquals("S256", query["code_challenge_method"])
            assertEquals(McpOAuthCoordinator.REDIRECT_URI, query["redirect_uri"])

            val resultEvent = async(start = CoroutineStart.UNDISPATCHED) {
                withTimeout(5_000) { coordinator.results.first() }
            }
            val handled = coordinator.handleCallback("${McpOAuthCoordinator.REDIRECT_URI}?code=code-123&state=${query["state"]}")
            assertTrue(handled)
            assertEquals("tok-abc", coordinator.validAccessToken("srv-1"))
            val res = resultEvent.await()
            assertTrue(res is McpOAuthResult.Success && res.serverId == "srv-1")
            coordScope.cancel()
        } finally {
            server.stop(0)
        }
    }
}
