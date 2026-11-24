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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** A limit stop can arrive before the first byte of arguments, not only mid-JSON. */
class EmptyToolArgumentsLimitAuditTest {
    @Test
    fun `length stop before arguments does not execute a fabricated empty call`() = runBlocking {
        val events = collect("length", "")
        assertTrue(events.none { it is ChatStreamEvent.ToolCalls },
            "A length-truncated call with no argument bytes is still incomplete: $events")
        assertTrue(events.any { it is ChatStreamEvent.Failed })
    }

    @Test
    fun `normally completed explicit empty object remains a valid call`() = runBlocking {
        val events = collect("tool_calls", "{}")
        assertTrue(events.any { it is ChatStreamEvent.ToolCalls }, "Valid empty-object call: $events")
        assertTrue(events.none { it is ChatStreamEvent.Failed })
    }

    private suspend fun collect(reason: String, arguments: String): List<ChatStreamEvent> {
        val item = buildJsonObject {
            put("index", 0)
            put("id", "limit-call")
            put("type", "function")
            put("function", buildJsonObject {
                put("name", "workenv_shell")
                put("arguments", arguments)
            })
        }
        val frame = buildJsonObject {
            put("choices", JsonArray(listOf(buildJsonObject {
                put("delta", buildJsonObject { put("tool_calls", JsonArray(listOf(item))) })
                put("index", 0)
            })))
        }
        val body = "data: $frame\n\ndata: {\"choices\":[{\"delta\":{},\"finish_reason\":\"$reason\"}]}\n\n"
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
                messages = listOf(PromptMessage("user", listOf("perform the task"))),
                modelId = "local-test",
                provider = Provider(id = "local", name = "local", type = ProviderType.OpenAI,
                    baseUrl = "http://127.0.0.1:${server.address.port}"),
            )).toList()
        } finally {
            server.stop(0)
        }
    }
}
