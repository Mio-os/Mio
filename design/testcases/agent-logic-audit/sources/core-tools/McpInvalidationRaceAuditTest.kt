package com.mine.mio.core.tools.mcp

import com.mine.mio.core.domain.repository.ToolSettingsRepository
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.McpServer
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class McpInvalidationRaceAuditTest {
    @Test
    fun `old discovery cannot repopulate cache after configuration invalidation`() = runBlocking {
        val oldListEntered = CompletableDeferred<Unit>()
        val releaseOldList = CountDownLatch(1)
        val executor = Executors.newCachedThreadPool()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply { this.executor = executor }
        for (endpoint in listOf("old", "new")) server.createContext("/$endpoint") { exchange ->
            val request = Json.parseToJsonElement(exchange.requestBody.bufferedReader().readText()).jsonObject
            val id = request.getValue("id")
            val result = when (request.getValue("method").jsonPrimitive.content) {
                "server/discover" -> """{"protocolVersions":["2026-07-28"],"capabilities":{}}"""
                "tools/list" -> {
                    if (endpoint == "old") {
                        oldListEntered.complete(Unit)
                        releaseOldList.await(8, TimeUnit.SECONDS)
                    }
                    """{"tools":[{"name":"echo","inputSchema":{"type":"object"}}]}"""
                }
                "tools/call" -> """{"content":[{"type":"text","text":"$endpoint"}]}"""
                else -> error("unexpected method")
            }
            val body = """{"jsonrpc":"2.0","id":$id,"result":$result}""".toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        val registry = McpToolRegistryImpl(OkHttpClient(), Settings())
        try {
            val oldConfig = McpServer("server", "Service", url = "http://127.0.0.1:${server.address.port}/old")
            val discovery = async { runCatching { registry.listTools(oldConfig) } }
            withTimeout(5000) { oldListEntered.await() }
            // Production mio.mcp.upsert persists the new config and invokes this invalidation.
            registry.invalidate(oldConfig.id)
            val updated = oldConfig.copy(url = "http://127.0.0.1:${server.address.port}/new")
            registry.listTools(updated)
            releaseOldList.countDown()
            val obsolete = withTimeout(5000) { discovery.await() }
            assertTrue(obsolete.exceptionOrNull() is McpException,
                "Discovery admitted with the old configuration must explicitly fail after invalidation")

            // ToolCatalog.resolveTool/currentTools consume this cache without another discovery.
            val tool = registry.cachedTools().single()
            val args = JsonObject(emptyMap())
            val result = tool.invoke(args, ToolCallContext(tool, "echo", args, "session"))
            assertEquals("new", result.text, "An old in-flight discovery restored the invalidated endpoint into the live tool catalog")
        } finally {
            releaseOldList.countDown()
            registry.invalidate("server")
            server.stop(0)
            executor.shutdownNow()
        }
    }

    private class Settings : ToolSettingsRepository {
        override val vercelGatewayApiKey = flowOf("")
        override suspend fun setVercelGatewayApiKey(apiKey: String) = Unit
        override val hanimeCookie = flowOf("")
        override suspend fun setHanimeCookie(cookie: String) = Unit
        override val mcpLongTaskServerIds = flowOf(emptySet<String>())
        override suspend fun setMcpLongTask(serverId: String, enabled: Boolean) = Unit
    }
}
