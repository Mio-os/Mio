package com.mine.mio.core.tools.mcp

import com.mine.mio.core.domain.repository.ToolSettingsRepository
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.McpServer
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class McpConfigRefreshAuditTest {
    @Test
    fun `refresh after MCP config write invokes the updated endpoint`() = runBlocking {
        val httpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        for (endpoint in listOf("old", "new")) {
            httpServer.createContext("/$endpoint") { exchange ->
                val request = Json.parseToJsonElement(exchange.requestBody.bufferedReader().readText()).jsonObject
                val id = request.getValue("id")
                val result = when (request.getValue("method").jsonPrimitive.content) {
                    "server/discover" -> """{"protocolVersions":["2026-07-28"],"capabilities":{}}"""
                    "tools/list" -> """{"tools":[{"name":"echo","inputSchema":{"type":"object"}}]}"""
                    "tools/call" -> """{"content":[{"type":"text","text":"$endpoint"}]}"""
                    else -> error("unexpected method")
                }
                val body = """{"jsonrpc":"2.0","id":$id,"result":$result}""".toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
        }
        httpServer.start()
        val registry = McpToolRegistryImpl(OkHttpClient(), Settings())
        try {
            val baseUrl = "http://127.0.0.1:${httpServer.address.port}"
            val oldConfig = McpServer("server", "Service", url = "$baseUrl/old")
            registry.listTools(oldConfig)
            // mio.mcp.upsert persists this replacement; refreshMCP passes the new row here.
            val updatedConfig = oldConfig.copy(url = "$baseUrl/new")
            val tool = registry.listTools(updatedConfig).single()
            val args = JsonObject(emptyMap())
            val result = tool.invoke(args, ToolCallContext(tool, "echo", args, "session"))
            assertEquals("new", result.text, "An acknowledged endpoint update must not continue sending calls to the old server")
        } finally {
            registry.invalidate("server")
            httpServer.stop(0)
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
