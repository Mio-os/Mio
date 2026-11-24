package com.mine.mio.core.tools.mcp

import com.mine.mio.core.domain.repository.ToolSettingsRepository
import com.mine.mio.core.domain.tool.McpOAuthCoordinator
import com.mine.mio.core.domain.tool.McpOAuthResult
import com.mine.mio.core.domain.tool.McpProtocolMode
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.McpTransport
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

// MCP 2026-07-28 无状态核心、自动回退 Streamable HTTP、分页/ttlMs、tasks 扩展与 401 续票回归。
class McpProtocolNegotiationTest {

    private val json = Json { ignoreUnknownKeys = true }
    private val http = OkHttpClient()

    private fun withServer(handler: (HttpExchange) -> Unit, block: suspend (String) -> Unit) = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/mcp") { ex -> handler(ex) }
        server.start()
        try {
            block("http://127.0.0.1:${server.address.port}/mcp")
        } finally {
            server.stop(0)
        }
    }

    private fun respondJson(ex: HttpExchange, status: Int, body: String, headers: Map<String, String> = emptyMap()) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        ex.responseHeaders.add("Content-Type", "application/json")
        headers.forEach { (k, v) -> ex.responseHeaders.add(k, v) }
        ex.sendResponseHeaders(status, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }

    @Test
    fun `2026-07-28 无状态核心免握手发路由头与自描述 _meta 并支持分页和 tasks 轮询`() {
        val seenMethods = CopyOnWriteArrayList<String>()
        val seenHeaders = CopyOnWriteArrayList<Map<String, String>>()
        val taskPolls = AtomicInteger(0)

        withServer({ ex ->
            val raw = ex.requestBody.bufferedReader().readText()
            val req = json.parseToJsonElement(raw).jsonObject
            val id = req["id"]!!.jsonPrimitive.content
            val method = req["method"]!!.jsonPrimitive.content
            seenMethods += method
            seenHeaders += mapOf(
                "version" to (ex.requestHeaders.getFirst(McpJsonRpc.HEADER_PROTOCOL_VERSION) ?: ""),
                "method" to (ex.requestHeaders.getFirst(McpJsonRpc.HEADER_METHOD) ?: ""),
                "name" to (ex.requestHeaders.getFirst(McpJsonRpc.HEADER_NAME) ?: ""),
                "session" to (ex.requestHeaders.getFirst(McpJsonRpc.HEADER_SESSION_ID) ?: ""),
            )
            // 校验每条无状态请求自带 _meta 协议版本与 tasks 能力
            val meta = req["params"]!!.jsonObject["_meta"]!!.jsonObject
            assertEquals(McpJsonRpc.PROTOCOL_STATELESS, meta[McpJsonRpc.META_PROTOCOL_VERSION]!!.jsonPrimitive.content)

            when (method) {
                "server/discover" -> respondJson(
                    ex, 200,
                    """{"jsonrpc":"2.0","id":$id,"result":{"protocolVersions":["2026-07-28"],"serverInfo":{"name":"EdgeMCP"},"capabilities":{"extensions":{"io.modelcontextprotocol/tasks":{}}}}}""",
                )
                "tools/list" -> {
                    val cursor = req["params"]?.jsonObject?.get("cursor")?.jsonPrimitive?.content
                    if (cursor == null) {
                        respondJson(
                            ex, 200,
                            """{"jsonrpc":"2.0","id":$id,"result":{"tools":[{"name":"t1","description":"d1","inputSchema":{"type":"object"}}],"nextCursor":"p2","ttlMs":60000}}""",
                        )
                    } else {
                        respondJson(
                            ex, 200,
                            """{"jsonrpc":"2.0","id":$id,"result":{"tools":[{"name":"t2","description":"d2","inputSchema":{"type":"object"}}],"ttlMs":30000}}""",
                        )
                    }
                }
                "tools/call" -> respondJson(
                    ex, 200,
                    """{"jsonrpc":"2.0","id":$id,"result":{"resultType":"task","taskId":"tk-1","status":"working","pollIntervalMs":500}}""",
                )
                "tasks/get" -> {
                    val n = taskPolls.incrementAndGet()
                    if (n == 1) {
                        respondJson(ex, 200, """{"jsonrpc":"2.0","id":$id,"result":{"taskId":"tk-1","status":"working","pollIntervalMs":500}}""")
                    } else {
                        respondJson(ex, 200, """{"jsonrpc":"2.0","id":$id,"result":{"taskId":"tk-1","status":"completed","result":{"content":[{"type":"text","text":"done-async"}],"isError":false}}}""")
                    }
                }
                else -> respondJson(ex, 404, """{"error":"unknown"}""")
            }
        }) { url ->
            val client = McpClient(http, json, McpServer("s1", "Edge", McpTransport.HTTP, url))
            val snap = client.listTools()
            assertEquals(listOf("t1", "t2"), snap.tools.map { it.name })
            assertEquals(30_000L, snap.ttlMs)
            assertEquals(McpProtocolMode.STATELESS_HTTP, snap.status.mode)
            assertEquals("2026-07-28", snap.status.protocolVersion)
            assertTrue(snap.status.supportsTasks)
            assertFalse("initialize" in seenMethods, "无状态模式不应发 initialize 握手")

            val callRes = client.callTool("t1", buildJsonObject { put("x", 1) })
            assertEquals("done-async", callRes.text)
            assertFalse(callRes.isError)

            val callHeader = seenHeaders[seenMethods.indexOf("tools/call")]
            assertEquals("2026-07-28", callHeader["version"])
            assertEquals("tools/call", callHeader["method"])
            assertEquals("t1", callHeader["name"])
            assertEquals("", callHeader["session"])
        }
    }

    @Test
    fun `旧 Streamable HTTP 自动回退并补发协议头且支持 404 会话重建与 DELETE 销毁`() {
        val methods = CopyOnWriteArrayList<String>()
        val versions = CopyOnWriteArrayList<String?>()
        val deletedSessions = CopyOnWriteArrayList<String?>()
        val sessionGen = AtomicInteger(0)
        val failNextToolCall = AtomicInteger(1)

        withServer({ ex ->
            if (ex.requestMethod == "DELETE") {
                deletedSessions += ex.requestHeaders.getFirst(McpJsonRpc.HEADER_SESSION_ID)
                ex.sendResponseHeaders(204, -1)
                ex.close()
                return@withServer
            }
            val raw = ex.requestBody.bufferedReader().readText()
            val req = json.parseToJsonElement(raw).jsonObject
            val id = req["id"]?.jsonPrimitive?.content
            val method = req["method"]!!.jsonPrimitive.content
            methods += method
            versions += ex.requestHeaders.getFirst(McpJsonRpc.HEADER_PROTOCOL_VERSION)

            when (method) {
                "server/discover" -> respondJson(
                    ex, 200,
                    """{"jsonrpc":"2.0","id":$id,"error":{"code":-32601,"message":"Method not found"}}""",
                )
                "initialize" -> {
                    val sid = "sid-${sessionGen.incrementAndGet()}"
                    respondJson(
                        ex, 200,
                        """{"jsonrpc":"2.0","id":$id,"result":{"protocolVersion":"2025-06-18","serverInfo":{"name":"LegacyStreamable"},"capabilities":{}}}""",
                        headers = mapOf(McpJsonRpc.HEADER_SESSION_ID to sid),
                    )
                }
                "notifications/initialized" -> {
                    ex.sendResponseHeaders(202, -1)
                    ex.close()
                }
                "tools/list" -> respondJson(
                    ex, 200,
                    """{"jsonrpc":"2.0","id":$id,"result":{"tools":[{"name":"echo","description":"e","inputSchema":{"type":"object"}}]}}""",
                )
                "tools/call" -> {
                    if (failNextToolCall.getAndDecrement() > 0) {
                        respondJson(ex, 404, """{"error":"session expired"}""")
                    } else {
                        assertEquals("sid-2", ex.requestHeaders.getFirst(McpJsonRpc.HEADER_SESSION_ID))
                        respondJson(ex, 200, """{"jsonrpc":"2.0","id":$id,"result":{"content":[{"type":"text","text":"recovered"}]}}""")
                    }
                }
                else -> respondJson(ex, 400, """{}""")
            }
        }) { url ->
            val client = McpClient(http, json, McpServer("s2", "Old", McpTransport.HTTP, url))
            val snap = client.listTools()
            assertEquals(McpProtocolMode.STREAMABLE_HTTP, snap.status.mode)
            assertEquals("2025-06-18", snap.status.protocolVersion)
            assertEquals("2025-06-18", versions[methods.indexOf("tools/list")])

            val callRes = client.callTool("echo", JsonObject(emptyMap()))
            assertEquals("recovered", callRes.text)
            assertEquals(2, sessionGen.get(), "404 会话过期应触发第二次 initialize")

            client.close()
            kotlinx.coroutines.delay(150)
            assertEquals(listOf("sid-2"), deletedSessions)
        }
    }

    @Test
    fun `HTTP 401 标记需授权且 OAuth 刷新令牌后自动重试成功`() {
        val oauth = object : McpOAuthCoordinator {
            var token = "stale"
            override val authorizedServerIds = MutableStateFlow(setOf("s3"))
            override val results = MutableSharedFlow<McpOAuthResult>()
            override suspend fun startAuthorization(server: McpServer, wwwAuthenticate: String?) = ""
            override suspend fun handleCallback(uri: String) = false
            override suspend fun validAccessToken(serverId: String) = token
            override suspend fun refreshAccessToken(serverId: String): String {
                token = "fresh"
                return token
            }
            override suspend fun clearToken(serverId: String) = Unit
        }
        val settings = object : ToolSettingsRepository {
            override val vercelGatewayApiKey = MutableStateFlow("")
            override suspend fun setVercelGatewayApiKey(apiKey: String) = Unit
            override val hanimeCookie = MutableStateFlow("")
            override suspend fun setHanimeCookie(cookie: String) = Unit
            override val mcpLongTaskServerIds = MutableStateFlow(emptySet<String>())
            override suspend fun setMcpLongTask(serverId: String, enabled: Boolean) = Unit
        }

        withServer({ ex ->
            val auth = ex.requestHeaders.getFirst("Authorization")
            if (auth != "Bearer fresh") {
                respondJson(
                    ex, 401, """{"error":"unauthorized"}""",
                    headers = mapOf("WWW-Authenticate" to """Bearer resource_metadata="http://example/.well-known/oauth-protected-resource""""),
                )
                return@withServer
            }
            val req = json.parseToJsonElement(ex.requestBody.bufferedReader().readText()).jsonObject
            val id = req["id"]!!.jsonPrimitive.content
            when (req["method"]!!.jsonPrimitive.content) {
                "server/discover" -> respondJson(ex, 200, """{"jsonrpc":"2.0","id":$id,"result":{"protocolVersions":["2026-07-28"]}}""")
                "tools/list" -> respondJson(ex, 200, """{"jsonrpc":"2.0","id":$id,"result":{"tools":[{"name":"secure_op","description":"s","inputSchema":{"type":"object"}}]}}""")
                else -> respondJson(ex, 400, """{}""")
            }
        }) { url ->
            val registry = McpToolRegistryImpl(http, settings, oauth)
            val tools = registry.listTools(McpServer("s3", "Auth", McpTransport.HTTP, url))
            assertEquals(listOf("secure_op"), tools.map { it.definition.name })
            assertNotNull(registry.serverStatuses.value["s3"])
            assertFalse(registry.serverStatuses.value["s3"]!!.authRequired)
            assertNull(registry.serverStatuses.value["s3"]!!.errorMessage)
        }
    }

    @Test
    fun `MCP 正文流式读取期间取消协程应立即中止`() {
        val headersSent = CompletableDeferred<Unit>()
        val releaseServer = CompletableDeferred<Unit>()
        withServer({ ex ->
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, 1024)
            ex.responseBody.write("""{"jsonrpc":"2.0","id":1""".toByteArray())
            ex.responseBody.flush()
            headersSent.complete(Unit)
            runBlocking { runCatching { withTimeout(10_000) { releaseServer.await() } } }
            runCatching { ex.close() }
        }) { url ->
            coroutineScope {
                val client = McpClient(http, json, McpServer("s4", "SlowBody", McpTransport.HTTP, url))
                var caughtCancel = false
                val job = launch(Dispatchers.IO) {
                    try {
                        client.listTools()
                    } catch (_: CancellationException) {
                        caughtCancel = true
                    }
                }
                withTimeout(3_000) { headersSent.await() }
                withTimeout(2_000) { job.cancelAndJoin() }
                releaseServer.complete(Unit)
                assertTrue(caughtCancel, "正文读取期间取消协程应及时中止并抛出 CancellationException")
            }
        }
    }
}
