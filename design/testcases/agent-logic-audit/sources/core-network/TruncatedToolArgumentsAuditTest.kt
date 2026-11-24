package com.mine.mio.core.network.chat

import com.mine.mio.core.model.ChatStreamEvent
import com.mine.mio.core.model.ChatStreamRequest
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.network.debug.NetworkDebugInterceptor
import com.mine.mio.core.network.debug.NetworkLogStore
import com.mine.mio.core.network.http.HttpClients
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Audit: partial wire arguments must not become a valid empty-argument tool call. */
class TruncatedToolArgumentsAuditTest {
    @Test
    fun `EOF during tool arguments cannot authorize an empty object call`() = runBlocking {
        val events = collect(partialCall())
        assertTrue(events.none { it is ChatStreamEvent.ToolCalls },
            "Truncated arguments must not be emitted for execution: $events")
        assertTrue(events.any { it is ChatStreamEvent.Failed }, "Truncation must remain observable: $events")
    }

    @Test
    fun `length stop during tool arguments cannot authorize an empty object call`() = runBlocking {
        val events = collect(partialCall() +
            "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"length\"}]}\n\n")
        assertTrue(events.none { it is ChatStreamEvent.ToolCalls },
            "An output limit must not turn malformed arguments into a callable empty object: $events")
    }

    private fun partialCall(): String {
        val item = buildJsonObject {
            put("index", 0)
            put("id", "call-partial")
            put("type", "function")
            put("function", buildJsonObject {
                put("name", "workenv_shell")
                put("arguments", "{\"command\":\"printf")
            })
        }
        val frame = buildJsonObject {
            put("choices", JsonArray(listOf(buildJsonObject {
                put("delta", buildJsonObject { put("tool_calls", JsonArray(listOf(item))) })
                put("index", JsonPrimitive(0))
            })))
        }
        return "data: $frame\n\n"
    }

    private suspend fun collect(body: String): List<ChatStreamEvent> {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.requestBody.use { it.readBytes() }
            val bytes = body.toByteArray()
            exchange.responseHeaders.set("Content-Type", "text/event-stream")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
            exchange.close()
        }
        server.start()
        try {
            val repo = ChatStreamRepositoryImpl(HttpClients(NetworkDebugInterceptor(NetworkLogStore())))
            return repo.stream(ChatStreamRequest(
                messages = listOf(PromptMessage("user", listOf("run a command"))),
                modelId = "audit-model",
                provider = Provider(id = "audit", name = "loopback", type = ProviderType.OpenAI,
                    baseUrl = "http://127.0.0.1:${server.address.port}"),
            )).toList()
        } finally {
            server.stop(0)
        }
    }
}
