package com.mine.mio.core.tools.mcp

import com.mine.mio.core.domain.repository.ToolSettingsRepository
import com.mine.mio.core.domain.tool.McpConnectionState
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.McpServer
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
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
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class McpRegistryGenerationTest {
    @Test
    fun `concurrent discovery shares the current client and cache`() = runBlocking {
        Fixture(blockList = true).use { f ->
            val first = async { f.registry.listTools(f.old) }
            withTimeout(5000) { f.oldListEntered.await() }
            val second = async(start = CoroutineStart.UNDISPATCHED) { f.registry.listTools(f.old) }
            f.listRelease.countDown()
            val one = withTimeout(5000) { first.await() }.single()
            val two = withTimeout(5000) { second.await() }.single()
            assertSame(one, two)
            assertEquals(1, f.oldLists.get())
            assertEquals("old", invoke(one))
        }
    }

    @Test
    fun `old successful probe cannot overwrite the new failed diagnostic`() = runBlocking {
        assertProbeGeneration(oldFailure = false, newFailure = true)
    }

    @Test
    fun `old failed probe cannot invalidate a new successful discovery`() = runBlocking {
        assertProbeGeneration(oldFailure = true, newFailure = false)
    }

    private suspend fun assertProbeGeneration(oldFailure: Boolean, newFailure: Boolean) = kotlinx.coroutines.coroutineScope {
        Fixture(blockList = true, oldFailure = oldFailure, newFailure = newFailure).use { f ->
            val oldCheck = async { f.registry.check(f.old) }
            withTimeout(5000) { f.oldListEntered.await() }
            f.registry.invalidate(f.old.id)
            f.registry.check(f.updated)
            f.listRelease.countDown()
            withTimeout(5000) { oldCheck.await() }

            val status = f.registry.serverStatuses.value.getValue(f.old.id)
            assertEquals("new", status.serverName)
            if (newFailure) {
                assertEquals(McpConnectionState.Failed, f.registry.connectionStates.value[f.old.id])
                assertNotNull(status.errorMessage)
                assertTrue(f.registry.cachedTools().isEmpty())
            } else {
                assertEquals(McpConnectionState.Connected, f.registry.connectionStates.value[f.old.id])
                assertNull(status.errorMessage)
                assertEquals("new", invoke(f.registry.cachedTools().single()))
            }
        }
    }

    @Test
    fun `inflight call keeps its endpoint while retired tool cannot start another call`() = runBlocking {
        Fixture(blockCall = true).use { f ->
            val oldTool = f.registry.listTools(f.old).single()
            val admitted = async { invoke(oldTool) }
            withTimeout(5000) { f.oldCallEntered.await() }
            f.registry.invalidate(f.old.id)
            val newTool = f.registry.listTools(f.updated).single()
            val rejected = runCatching { invoke(oldTool) }.exceptionOrNull()
            assertTrue(rejected is McpException)
            assertEquals(1, f.oldCalls.get())
            f.callRelease.countDown()
            assertEquals("old", withTimeout(5000) { admitted.await() })
            assertEquals("new", invoke(newTool))
        }
    }

    private suspend fun invoke(tool: Tool): String {
        val args = JsonObject(emptyMap())
        return tool.invoke(args, ToolCallContext(tool, tool.definition.name, args, "session")).text
    }

    private class Fixture(blockList: Boolean = false, blockCall: Boolean = false,
        private val oldFailure: Boolean = false, private val newFailure: Boolean = false) : AutoCloseable {
        val oldListEntered = CompletableDeferred<Unit>()
        val oldCallEntered = CompletableDeferred<Unit>()
        val listRelease = CountDownLatch(if (blockList) 1 else 0)
        val callRelease = CountDownLatch(if (blockCall) 1 else 0)
        val oldLists = AtomicInteger()
        val oldCalls = AtomicInteger()
        private val executor = Executors.newCachedThreadPool()
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply { this.executor = this@Fixture.executor }
        private val http = OkHttpClient()
        val registry = McpToolRegistryImpl(http, Settings())
        val old = McpServer("server", "Service", url = "http://127.0.0.1:${server.address.port}/old")
        val updated = old.copy(url = "http://127.0.0.1:${server.address.port}/new")

        init {
            for (endpoint in listOf("old", "new")) server.createContext("/$endpoint") { exchange ->
                val request = Json.parseToJsonElement(exchange.requestBody.bufferedReader().readText()).jsonObject
                val id = request.getValue("id")
                var isError = false
                val result = when (request.getValue("method").jsonPrimitive.content) {
                    "server/discover" -> """{"protocolVersions":["2026-07-28"],"serverInfo":{"name":"$endpoint"},"capabilities":{}}"""
                    "tools/list" -> {
                        if (endpoint == "old") {
                            oldLists.incrementAndGet()
                            oldListEntered.complete(Unit)
                            listRelease.await(8, TimeUnit.SECONDS)
                        }
                        isError = if (endpoint == "old") oldFailure else newFailure
                        if (isError) """{"code":-32000,"message":"$endpoint failed"}"""
                        else """{"tools":[{"name":"echo","inputSchema":{"type":"object"}}]}"""
                    }
                    "tools/call" -> {
                        if (endpoint == "old") {
                            oldCalls.incrementAndGet()
                            oldCallEntered.complete(Unit)
                            callRelease.await(8, TimeUnit.SECONDS)
                        }
                        """{"content":[{"type":"text","text":"$endpoint"}]}"""
                    }
                    else -> error("unexpected method")
                }
                val field = if (isError) "error" else "result"
                val body = """{"jsonrpc":"2.0","id":$id,"$field":$result}""".toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            server.start()
        }

        override fun close() {
            listRelease.countDown()
            callRelease.countDown()
            registry.invalidate(old.id)
            server.stop(0)
            executor.shutdownNow()
            http.connectionPool.evictAll()
            http.dispatcher.executorService.shutdownNow()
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
