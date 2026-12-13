package com.mine.mio.core.remote

import com.mine.mio.core.domain.observability.FlowTelemetrySource
import com.mine.mio.core.model.observability.FlowSignal
import com.mine.mio.core.model.observability.FlowSnapshot
import com.mine.mio.core.model.observability.FlowStreamEvent
import com.mine.mio.core.server.api.ServerProtocol
import java.io.IOException
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 远端节点的活体数据流消费者：直连 `/api/v1/flow/snapshot` 与独立 SSE `/api/v1/flow/stream`，
 * 仅在 UI 实际订阅 [observe] 时才建连，取消订阅即立刻断开释放服务端探针订阅计数。
 */
internal class RemoteFlowTelemetrySource(
    private val http: RemoteHttpClient,
) : FlowTelemetrySource {

    override suspend fun snapshot(sessionId: String?): FlowSnapshot {
        val query = sessionId?.takeIf { it.isNotBlank() }?.let {
            "?sessionId=${URLEncoder.encode(it, Charsets.UTF_8)}"
        }.orEmpty()
        return http.get("/flow/snapshot$query")
    }

    override fun observe(sessionId: String?): Flow<FlowStreamEvent> = callbackFlow {
        val query = sessionId?.takeIf { it.isNotBlank() }?.let {
            "?sessionId=${URLEncoder.encode(it, Charsets.UTF_8)}"
        }.orEmpty()
        val callRef = java.util.concurrent.atomic.AtomicReference<okhttp3.Call?>(null)
        val job = launch(Dispatchers.IO) {
            try {
                val req = http.awaitRequestBuilder("/flow/stream$query")
                    .header("Accept", "text/event-stream")
                    .get()
                    .build()
                val call = http.sseClient.newCall(req)
                callRef.set(call)
                call.execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IOException("Flow stream HTTP ${resp.code}")
                    }
                    val source = resp.body.source()
                    var currentEvent = ""
                    val dataBuf = StringBuilder()
                    while (isActive) {
                        val line = source.readUtf8Line() ?: break
                        when {
                            line.startsWith("event:") -> currentEvent = line.substringAfter("event:").trim()
                            line.startsWith("data:") -> {
                                if (dataBuf.isNotEmpty()) dataBuf.append('\n')
                                dataBuf.append(line.substringAfter("data:").trimStart())
                            }
                            line.isEmpty() -> {
                                if (dataBuf.isNotEmpty()) {
                                    val raw = dataBuf.toString()
                                    dataBuf.setLength(0)
                                    val ev = currentEvent
                                    currentEvent = ""
                                    when (ev) {
                                        "flow_snapshot" -> runCatching {
                                            ServerProtocol.json.decodeFromString(FlowSnapshot.serializer(), raw)
                                        }.getOrNull()?.let { trySend(FlowStreamEvent.Snapshot(it)) }
                                        "flow_signal" -> runCatching {
                                            ServerProtocol.json.decodeFromString(FlowSignal.serializer(), raw)
                                        }.getOrNull()?.let { trySend(FlowStreamEvent.Signal(it)) }
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
                // 连接取消或服务端关闭时安静收口，由上层按需重连。
            } finally {
                close()
            }
        }
        awaitClose {
            callRef.get()?.cancel()
            job.cancel()
        }
    }.flowOn(Dispatchers.IO)
}
