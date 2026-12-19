package com.mine.mio.core.remote

import com.mine.mio.core.domain.observability.FlowTelemetrySource
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.observability.FlowSignal
import com.mine.mio.core.model.observability.FlowSnapshot
import com.mine.mio.core.model.observability.FlowStreamEvent
import com.mine.mio.core.server.api.ServerProtocol
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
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
            "?sessionId=${URLEncoder.encode(it, "UTF-8")}"
        }.orEmpty()
        return http.get("/flow/snapshot$query")
    }

    override fun observe(sessionId: String?): Flow<FlowStreamEvent> = callbackFlow {
        val query = sessionId?.takeIf { it.isNotBlank() }?.let {
            "?sessionId=${URLEncoder.encode(it, "UTF-8")}"
        }.orEmpty()
        val closed = AtomicBoolean(false)
        val callRef = AtomicReference<okhttp3.Call?>(null)
        val job = launch(Dispatchers.IO) {
            try {
                val req = http.awaitRequestBuilder("/flow/stream$query")
                    .header("Accept", "text/event-stream")
                    .get()
                    .build()
                val call = http.sseClient.newCall(req)
                callRef.set(call)
                if (closed.get() || !isActive) {
                    call.cancel()
                    return@launch
                }
                call.execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IOException("Flow stream HTTP ${resp.code}")
                    }
                    val source = resp.body.source()
                    var currentEvent = ""
                    val dataBuf = StringBuilder()
                    fun flushFrame() {
                        val ev = currentEvent
                        currentEvent = ""
                        if (dataBuf.isEmpty()) return
                        val raw = dataBuf.toString()
                        dataBuf.setLength(0)
                        when (ev) {
                            "flow_snapshot" -> runCatching {
                                ServerProtocol.json.decodeFromString(FlowSnapshot.serializer(), raw)
                            }.onFailure { err ->
                                MineLog.w(TAG, "flow_snapshot 解码失败: ${err.message}")
                            }.getOrNull()?.let { trySend(FlowStreamEvent.Snapshot(it)) }
                            "flow_signal" -> runCatching {
                                ServerProtocol.json.decodeFromString(FlowSignal.serializer(), raw)
                            }.onFailure { err ->
                                MineLog.w(TAG, "flow_signal 解码失败: ${err.message}")
                            }.getOrNull()?.let { trySend(FlowStreamEvent.Signal(it)) }
                        }
                    }
                    while (isActive && !closed.get()) {
                        val line = source.readUtf8Line() ?: break
                        when {
                            line.startsWith("event:") -> currentEvent = line.substringAfter("event:").trim()
                            line.startsWith("data:") -> {
                                if (dataBuf.isNotEmpty()) dataBuf.append('\n')
                                dataBuf.append(line.substringAfter("data:").trimStart())
                            }
                            line.isEmpty() -> flushFrame()
                        }
                    }
                    if (!closed.get() && isActive) flushFrame()
                }
            } catch (ce: CancellationException) {
                callRef.get()?.cancel()
                throw ce
            } catch (err: Throwable) {
                if (!closed.get()) {
                    MineLog.w(TAG, "Flow SSE 连接断开 (${err.javaClass.simpleName}: ${err.message})")
                }
            } finally {
                callRef.set(null)
                close()
            }
        }
        awaitClose {
            closed.set(true)
            callRef.getAndSet(null)?.cancel()
            job.cancel()
        }
    }.flowOn(Dispatchers.IO)

    private companion object {
        const val TAG = "RemoteFlowTelemetry"
    }
}
