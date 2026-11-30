package com.mine.mio.core.tools.mcp

import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.repository.ToolSettingsRepository
import com.mine.mio.core.domain.tool.McpConnectionState
import com.mine.mio.core.domain.tool.McpOAuthCoordinator
import com.mine.mio.core.domain.tool.McpOAuthResult
import com.mine.mio.core.domain.tool.McpServerStatus
import com.mine.mio.core.domain.tool.McpToolRegistry
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.McpTransport
import com.mine.mio.core.model.ToolAccess
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.tools.ToolCatalogImpl
import com.mine.mio.core.tools.util.executeCancellable
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
    fun `解析多模态内容块图像落盘并保留 structuredContent 与 annotations`(@TempDir tempDir: File) = runBlocking {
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
    fun `注入 MediaRepository 时 MCP 返回图片持久入图库且不写缓存文件`(@TempDir tempDir: File) = runBlocking {
        val imported = mutableListOf<Pair<String, ByteArray>>()
        val media = object : com.mine.mio.core.domain.repository.MediaRepository {
            override val settings = MutableStateFlow(com.mine.mio.core.domain.repository.MediaSettings())
            override suspend fun importImage(image: com.mine.mio.core.domain.attachment.ImageBytes, name: String): String {
                val out = java.io.ByteArrayOutputStream().also { image.writeTo(it) }.toByteArray()
                imported += name to out
                return "${com.mine.mio.core.domain.repository.LibraryImageReferencePrefix}mcp-persisted-1"
            }
            override suspend fun connectR2(endpoint: String, bucket: String, accessKey: String, secret: String) = Unit
            override suspend fun testConnection() = Unit
            override suspend fun setCloudOutput(enabled: Boolean) = Unit
            override suspend fun usesImageUrls(provider: com.mine.mio.core.model.Provider, modelKey: String, wireId: String) = false
            override suspend fun setImageUrls(provider: com.mine.mio.core.model.Provider, modelKey: String, wireId: String, enabled: Boolean) = Unit
            override suspend fun outboundImageUrl(reference: String) = error("unused")
            override suspend fun storeGeneratedImage(image: com.mine.mio.core.domain.attachment.ImageBytes, description: String) = error("unused")
            override fun images() = kotlinx.coroutines.flow.flowOf(emptyList<com.mine.mio.core.domain.repository.MediaImageEntry>())
            override suspend fun imageInfo(reference: String) = error("unused")
            override fun imageLink(reference: String) = kotlinx.coroutines.flow.flowOf(null)
            override suspend fun refreshImageLink(reference: String) = error("unused")
            override suspend fun previewUrl(reference: String) = reference
            override suspend fun localCopy(reference: String) = null
            override suspend fun saveLocal(reference: String) = error("unused")
            override suspend fun restoreOriginal(reference: String, image: com.mine.mio.core.domain.attachment.ImageBytes) = error("unused")
            override fun observeImageStorage() = kotlinx.coroutines.flow.flowOf(com.mine.mio.core.domain.repository.GalleryImageStorage(0, 0))
            override suspend fun exportBase64(reference: String, destination: java.io.OutputStream) = Unit
        }

        val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A)
        val b64 = Base64.getEncoder().encodeToString(pngBytes)
        val resultJson = json.parseToJsonElement(
            """{"isError": false, "content": [{"type":"image","mimeType":"image/png","data":"$b64"}]}""",
        ).jsonObject

        val parsed = McpResultParser.parseToolResult(resultJson, tempDir, media)
        val expectedRef = "${com.mine.mio.core.domain.repository.LibraryImageReferencePrefix}mcp-persisted-1"
        assertEquals(listOf(expectedRef), parsed.images)
        assertEquals(listOf(expectedRef), parsed.modelImages)
        assertEquals(1, imported.size)
        assertEquals("mcp.png", imported.single().first)
        assertTrue(tempDir.listFiles().orEmpty().isEmpty(), "已持久入图库时不再写 cacheDir/mcp-images 临时文件")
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

            // 续票时携带 resource 参数
            var refreshedForm = ""
            server.removeContext("/token")
            server.createContext("/token") { ex ->
                refreshedForm = ex.requestBody.bufferedReader().readText()
                val body = """{"access_token":"tok-refreshed","expires_in":3600}""".toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            assertEquals("tok-refreshed", coordinator.refreshAccessToken("srv-1"))
            assertTrue(refreshedForm.contains("grant_type=refresh_token"))
            assertTrue(refreshedForm.contains("resource="))
            coordScope.cancel()
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `refreshMCP 隔离单台 401 故障不阻断其他正常 MCP 服务器`() = runBlocking {
        val goodTool = object : Tool {
            override val definition = ToolDefinition("ok_tool", "ok", JsonObject(emptyMap()), ToolSource.MCP, group = "srv-ok")
            override suspend fun invoke(arguments: JsonObject, call: ToolCallContext) = ToolResultContent("ok")
        }
        val cached = mutableListOf<Tool>()
        val registry = object : McpToolRegistry {
            override val connectionStates: StateFlow<Map<String, McpConnectionState>> = MutableStateFlow(emptyMap())
            override val serverStatuses: StateFlow<Map<String, McpServerStatus>> = MutableStateFlow(emptyMap())
            override suspend fun listTools(server: McpServer): List<Tool> {
                if (server.id == "srv-401") throw McpException(401, "HTTP 401: Unauthorized", httpStatus = 401)
                cached += goodTool
                return listOf(goodTool)
            }
            override fun cachedTools() = cached.toList()
            override fun cachedToolCounts() = emptyMap<String, Int>()
            override suspend fun check(server: McpServer) = Unit
            override fun invalidate(serverId: String) = Unit
        }
        val repo = object : McpServerRepository {
            override val servers = MutableStateFlow(
                listOf(
                    McpServer("srv-401", "Broken", enabled = true),
                    McpServer("srv-ok", "Healthy", enabled = true),
                ),
            )
            override suspend fun getById(id: String) = servers.value.firstOrNull { it.id == id }
            override suspend fun upsert(server: McpServer) = error("unused")
            override suspend fun delete(id: String) = error("unused")
        }
        val catalog = ToolCatalogImpl(emptyList(), registry, repo)
        catalog.refreshMCP(listOf("srv-401", "srv-ok"))
        assertEquals(listOf("ok_tool"), catalog.all().map { it.definition.name })
    }

    @Test
    fun `executeCancellable 正常返回响应头后不取消活连接，可完整读出慢速正文`() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/slow") { ex ->
            ex.responseHeaders.add("Content-Type", "text/plain")
            ex.sendResponseHeaders(200, 0)
            ex.responseBody.use { out ->
                out.write("part-1-".toByteArray()); out.flush(); Thread.sleep(120)
                out.write("part-2".toByteArray()); out.flush()
            }
        }
        server.start()
        try {
            val req = okhttp3.Request.Builder().url("http://127.0.0.1:${server.address.port}/slow").build()
            val body = OkHttpClient().newCall(req).executeCancellable().use { it.body.string() }
            assertEquals("part-1-part-2", body)
        } finally { server.stop(0) }
    }

    @Test
    fun `MCP 轮询遇 401 续票后继续原 taskId 不重复创建任务`() = runBlocking {
        val createdTasks = mutableListOf<String>()
        var token = "tok-old"; var refreshes = 0; var getCalls = 0
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/mcp") { ex ->
            val auth = ex.requestHeaders.getFirst("Authorization")
            val reqJson = Json.parseToJsonElement(ex.requestBody.bufferedReader().readText()).jsonObject
            val id = reqJson["id"]?.jsonPrimitive?.content ?: "1"
            fun reply(code: Int, payload: String) {
                val bytes = payload.toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(code, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
            when (reqJson["method"]?.jsonPrimitive?.content.orEmpty()) {
                "server/discover" -> reply(200, """{"jsonrpc":"2.0","id":$id,"result":{"protocolVersions":["2026-07-28"],"capabilities":{"tasks":{}}}}""")
                "tools/call" -> {
                    val tid = "task-${createdTasks.size + 1}"; createdTasks += tid
                    reply(200, """{"jsonrpc":"2.0","id":$id,"result":{"resultType":"task","taskId":"$tid","status":"working","pollIntervalMs":50}}""")
                }
                "tasks/get" -> {
                    getCalls++
                    if (auth != "Bearer tok-new") reply(401, """{"error":"expired"}""")
                    else reply(200, """{"jsonrpc":"2.0","id":$id,"result":{"status":"completed","result":{"content":[{"type":"text","text":"done-once"}]}}}""")
                }
                else -> reply(404, "{}")
            }
        }
        server.start()
        try {
            val oauth = object : McpOAuthCoordinator by McpOAuthCoordinator.Noop {
                override suspend fun validAccessToken(serverId: String) = token
                override suspend fun refreshAccessToken(serverId: String): String { refreshes++; token = "tok-new"; return token }
            }
            val client = McpClient(OkHttpClient(), Json { ignoreUnknownKeys = true },
                McpServer("s1", "srv", url = "http://127.0.0.1:${server.address.port}/mcp", enabled = true), oauth = oauth)
            assertEquals("done-once", client.callTool("create_job", JsonObject(emptyMap())).text)
            assertEquals(listOf("task-1"), createdTasks, "401 续票后只能续查原任务，不得重复 tools/call")
            assertEquals(1, refreshes); assertTrue(getCalls >= 2)
        } finally { server.stop(0) }
    }
}
