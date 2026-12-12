package com.mine.mio.core.server

import com.mine.mio.core.domain.observability.FlowTelemetryHub
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.model.observability.FlowModules
import com.mine.mio.core.model.observability.FlowPhase
import com.mine.mio.core.model.observability.FlowPorts
import com.mine.mio.core.model.observability.FlowSignal
import com.mine.mio.core.model.observability.FlowSnapshot
import com.mine.mio.core.server.api.ServerCapabilities
import com.mine.mio.core.server.api.ServerProtocol
import java.lang.reflect.Proxy
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request

class FlowRoutesTest {

    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    @Test
    fun flowSnapshotAndLiveSseDeliverInitialStateFilterBySessionAndCleanUp() = runBlocking {
        val flowHub = FlowTelemetryHub(throttleMs = 0L)
        val services = MioServerServices(
            providers = noopProxy(),
            models = noopProxy(),
            assistants = noopProxy(),
            sessions = noopProxy(),
            messages = noopProxy(),
            config = noopProxy(),
            selection = noopProxy(),
            flowTelemetry = flowHub,
        )
        val server = MioHttpServer(
            config = ServerConfig(
                host = "127.0.0.1",
                port = 0,
                token = "flow-tok",
                capabilities = setOf(ServerCapabilities.CORE_CHAT, ServerCapabilities.OBSERVABILITY_FLOW),
            ),
            services = services,
        ).start()

        try {
            val port = server.actualPort()
            val base = "http://127.0.0.1:$port${ServerProtocol.API_PREFIX}"

            // 1. 提前打开一条活跃流，验证中途接入即可见
            val preFlow = flowHub.begin(
                from = FlowModules.PROMPT,
                to = FlowModules.LLM,
                label = "模型推理中",
                sessionId = "s-live",
                runId = "run-1",
            )

            // 2. REST /flow/snapshot 验证
            val snapReq = Request.Builder()
                .url("$base/flow/snapshot?sessionId=s-live")
                .header("Authorization", "Bearer flow-tok")
                .get()
                .build()
            val snapBody = http.newCall(snapReq).execute().use { resp ->
                assertEquals(200, resp.code)
                resp.body.string()
            }
            val restSnap = ServerProtocol.json.decodeFromString(FlowSnapshot.serializer(), snapBody)
            assertEquals(1, restSnap.topologyVersion)
            assertEquals(1, restSnap.activeFlows.size)
            assertEquals(preFlow.flowId, restSnap.activeFlows[0].flowId)

            // 3. 独立 SSE /flow/stream 验证：首帧快照 + 实时信号 + 过滤其他会话 + 断连后订阅数归零
            val sseCall = http.newCall(
                Request.Builder()
                    .url("$base/flow/stream?sessionId=s-live")
                    .header("Authorization", "Bearer flow-tok")
                    .header("Accept", "text/event-stream")
                    .get()
                    .build(),
            )
            val received = async(Dispatchers.IO) {
                val events = mutableListOf<Pair<String, String>>()
                sseCall.execute().use { resp ->
                    assertEquals(200, resp.code)
                    val src = resp.body.source()
                    var curEvent = ""
                    val data = StringBuilder()
                    while (events.size < 4) {
                        val line = src.readUtf8Line() ?: break
                        when {
                            line.startsWith("event:") -> curEvent = line.substringAfter("event:").trim()
                            line.startsWith("data:") -> {
                                if (data.isNotEmpty()) data.append('\n')
                                data.append(line.substringAfter("data:").trimStart())
                            }
                            line.isEmpty() && data.isNotEmpty() -> {
                                if (curEvent == "flow_snapshot" || curEvent == "flow_signal") {
                                    events += curEvent to data.toString()
                                }
                                data.setLength(0)
                                curEvent = ""
                            }
                        }
                    }
                }
                events
            }

            // 等待订阅者连接建立
            var waited = 0
            while (!flowHub.hasSubscribers() && waited < 40) {
                delay(25)
                waited++
            }
            assertTrue(flowHub.hasSubscribers(), "SSE client must increment flow subscriber count")

            // 其他会话事件应被过滤
            flowHub.emitInstant(
                from = FlowModules.CLIENT,
                to = FlowModules.INBOX,
                label = "无关会话",
                sessionId = "s-other",
            )

            // 本会话发出流式推送与闭合（含端口针脚）
            val streamHandle = flowHub.begin(
                from = FlowModules.LLM,
                to = FlowModules.CLIENT,
                label = "推送回复",
                sessionId = "s-live",
                fromPort = FlowPorts.LLM_REPLY,
                toPort = FlowPorts.CLIENT_REPLY,
                subTarget = "text_stream",
            )
            streamHandle.pulse(label = "48.0 tok/s", bytes = 256, count = 20)
            streamHandle.finish(FlowPhase.OK, label = "推送完成", bytes = 512)
            preFlow.finish(FlowPhase.OK)

            val frames = received.await()
            assertEquals("flow_snapshot", frames[0].first)
            val sseSnap = ServerProtocol.json.decodeFromString(FlowSnapshot.serializer(), frames[0].second)
            assertEquals(1, sseSnap.activeFlows.size)

            val liveSignals = frames.drop(1).map { (ev, raw) ->
                assertEquals("flow_signal", ev)
                ServerProtocol.json.decodeFromString(FlowSignal.serializer(), raw)
            }
            assertEquals(listOf(FlowPhase.START, FlowPhase.STREAM, FlowPhase.OK), liveSignals.map { it.phase })
            assertTrue(
                liveSignals.all {
                    it.sessionId == "s-live" &&
                        it.from == FlowModules.LLM &&
                        it.to == FlowModules.CLIENT &&
                        it.fromPort == FlowPorts.LLM_REPLY &&
                        it.toPort == FlowPorts.CLIENT_REPLY
                },
            )

            // Ktor CIO 在下一次写帧时感知客户端 TCP FIN/RST，发一条探测信号确认断连后订阅计数即刻归零
            var releaseWaited = 0
            while (flowHub.activeSubscribers > 0 && releaseWaited < 40) {
                flowHub.emitInstant(
                    from = FlowModules.CLIENT,
                    to = FlowModules.INBOX,
                    label = "disconnect-probe",
                    sessionId = "s-live",
                )
                delay(25)
                releaseWaited++
            }
            assertEquals(0, flowHub.activeSubscribers)
        } finally {
            server.stop()
        }
    }

    private inline fun <reified T : Any> noopProxy(): T = Proxy.newProxyInstance(
        T::class.java.classLoader,
        arrayOf(T::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "toString" -> "NoopProxy(${T::class.simpleName})"
            "hashCode" -> 0
            "equals" -> false
            else -> null
        }
    } as T
}
