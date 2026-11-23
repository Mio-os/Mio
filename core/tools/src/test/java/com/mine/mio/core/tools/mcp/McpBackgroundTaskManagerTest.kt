package com.mine.mio.core.tools.mcp

import com.mine.mio.core.domain.tool.AgentEvent
import com.mine.mio.core.domain.tool.BackgroundResultSink
import com.mine.mio.core.domain.tool.JobKind
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.RunContext
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolSource
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class McpBackgroundTaskManagerTest {

    private class FakeMcpSession(
        private val onGet: suspend () -> JsonObject,
    ) : McpSession {
        override val protocolVersion: String = McpJsonRpc.PROTOCOL_STATELESS
        override val mode = com.mine.mio.core.domain.tool.McpProtocolMode.STATELESS_HTTP
        val cancelledTasks = CopyOnWriteArrayList<String>()
        override suspend fun request(method: String, params: JsonObject?, callTimeoutMs: Long, targetName: String?): JsonElement {
            return when (method) {
                "tasks/get" -> onGet()
                "tasks/cancel" -> {
                    cancelledTasks += params?.get("taskId")?.str().orEmpty()
                    buildJsonObject { put("status", "cancelled") }
                }
                else -> error("unexpected method: $method")
            }
        }
        override suspend fun notify(method: String, params: JsonObject?, callTimeoutMs: Long) = Unit
        override fun close() = Unit
    }

    private fun dummyCall(silent: Boolean = false): ToolCallContext {
        val dummyTool = object : com.mine.mio.core.domain.tool.Tool {
            override val definition = ToolDefinition("remote_job", "desc", JsonObject(emptyMap()), ToolSource.MCP, "mcp:s1")
            override suspend fun invoke(arguments: JsonObject, call: ToolCallContext) = error("unused")
        }
        return ToolCallContext(dummyTool, "remote_job", JsonObject(emptyMap()), "session-1", context = RunContext(silentBackgroundJobs = silent))
    }

    @Test
    fun `后台 MCP 任务完成后更新快照并投递带正文的 AgentEvent`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val events = CopyOnWriteArrayList<AgentEvent>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val manager = McpBackgroundTaskManager(
                sink = BackgroundResultSink { events += it },
                scope = scope,
            )
            val session = FakeMcpSession {
                gate.await()
                buildJsonObject {
                    put("status", "completed")
                    put("result", buildJsonObject {
                        put("content", buildJsonArray {
                            add(buildJsonObject { put("type", "text"); put("text", "报告正文已完成") })
                        })
                    })
                }
            }
            val initial = buildJsonObject {
                put("resultType", "task")
                put("taskId", "t-100")
                put("status", "working")
                put("pollIntervalMs", 500)
            }
            val jobId = manager.start("demo", "remote_job", session, "t-100", initial, 30_000L, null, dummyCall(), notify = true)
            assertEquals("running", manager.jobs.value.single { it.id == jobId }.state)
            assertEquals(JobKind.MCP, manager.jobs.value.single { it.id == jobId }.kind)

            gate.complete(Unit)
            repeat(40) {
                if (events.isNotEmpty()) return@repeat
                delay(50)
            }
            assertEquals(1, events.size)
            val event = events.single()
            assertEquals(jobId, event.jobId)
            assertEquals("session-1", event.sessionId)
            assertEquals(AgentEvent.Kind.FINISHED, event.kind)
            assertTrue(event.notify)
            assertTrue("报告正文已完成" in event.text)
            assertEquals("报告正文已完成", manager.readOutput(jobId))
            assertEquals("finished", manager.jobs.value.single { it.id == jobId }.state)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `手动取消后台 MCP 任务不投递回流事件`() = runBlocking {
        val never = CompletableDeferred<Unit>()
        val events = CopyOnWriteArrayList<AgentEvent>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val manager = McpBackgroundTaskManager(BackgroundResultSink { events += it }, scope)
            val session = FakeMcpSession {
                never.await()
                buildJsonObject { put("status", "working") }
            }
            val initial = buildJsonObject {
                put("resultType", "task")
                put("taskId", "t-cancel")
                put("status", "working")
                put("pollIntervalMs", 500)
            }
            val jobId = manager.start("demo", "remote_job", session, "t-cancel", initial, 30_000L, null, dummyCall(), notify = true)
            delay(50)
            manager.cancel(jobId)
            delay(200)

            assertEquals("cancelled", manager.jobs.value.single { it.id == jobId }.state)
            assertTrue(events.isEmpty())
            assertTrue("t-cancel" in session.cancelledTasks)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `支持 tasks 的 McpTool 仅在未占键时注入可选 background 和 notify`() {
        val raw = ToolDefinition(
            name = "deep_research",
            description = "desc",
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject { put("query", buildJsonObject { put("type", "string") }) })
            },
            source = ToolSource.MCP,
            group = "mcp:s1",
        )
        val client = McpClient(okhttp3.OkHttpClient(), kotlinx.serialization.json.Json, McpServer(id = "s1", name = "demo", url = "https://mcp.test"))
        val foregroundOnly = McpTool(client, raw, supportsBackgroundTask = false)
        assertFalse("background" in foregroundOnly.definition.inputSchema["properties"]!!.obj()!!)

        val withBg = McpTool(client, raw, supportsBackgroundTask = true)
        val props = withBg.definition.inputSchema["properties"]!!.obj()!!
        assertTrue("background" in props && "notify" in props)
    }
}
