package com.mine.mio.core.server.routes

import com.mine.mio.core.model.observability.FlowStreamEvent
import com.mine.mio.core.server.MioServerServices
import com.mine.mio.core.server.api.ServerEvent
import com.mine.mio.core.server.api.ServerEventEnvelope
import com.mine.mio.core.server.api.ServerProtocol
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.route
import io.ktor.server.sse.sse
import io.ktor.sse.ServerSentEvent
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

/**
 * 活体数据流可观测性（Flow Tap）独立外挂端点：
 * - `GET /api/v1/flow/snapshot?sessionId=...`：拉取当前活跃流与近期 64 槽快照；
 * - `GET /api/v1/flow/stream?sessionId=...`：独立 SSE 长连接，首帧推 `flow_snapshot`，后续推实时 `flow_signal`，
 *   与主业务事件流 `/api/v1/events` 完全隔离，无人订阅时探针高频脉冲零开销。
 */
internal fun Route.installFlowRoutes(services: MioServerServices) {
    route("/flow") {
        get("/snapshot") {
            val sid = call.request.queryParameters["sessionId"]?.trim()?.takeIf { it.isNotEmpty() }
            call.respond(services.flowTelemetry.snapshot(sid))
        }

        sse("/stream") {
            val sid = call.request.queryParameters["sessionId"]?.trim()?.takeIf { it.isNotEmpty() }
            val sendMutex = Mutex()
            suspend fun pushRaw(event: String, data: String, id: String? = null) {
                sendMutex.withLock {
                    withTimeout(15_000L) {
                        send(ServerSentEvent(data = data, event = event, id = id))
                    }
                }
            }

            val heartbeat = launch {
                while (true) {
                    delay(15_000L)
                    val hb = ServerEventEnvelope(
                        seq = 0L,
                        timestampMs = System.currentTimeMillis(),
                        event = ServerEvent.Heartbeat(System.currentTimeMillis()),
                    )
                    pushRaw("heartbeat", ServerProtocol.json.encodeToString(hb))
                }
            }
            try {
                services.flowTelemetry.observe(sid).collect { item ->
                    when (item) {
                        is FlowStreamEvent.Snapshot -> {
                            pushRaw(
                                event = "flow_snapshot",
                                data = ServerProtocol.json.encodeToString(item.snapshot),
                            )
                        }
                        is FlowStreamEvent.Signal -> {
                            pushRaw(
                                event = "flow_signal",
                                data = ServerProtocol.json.encodeToString(item.signal),
                                id = item.signal.seq.toString(),
                            )
                        }
                    }
                }
            } finally {
                heartbeat.cancel()
            }
        }
    }
}
