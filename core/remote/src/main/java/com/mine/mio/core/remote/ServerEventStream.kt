package com.mine.mio.core.remote

import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.ServerEvent
import com.mine.mio.core.server.api.ServerEventEnvelope
import com.mine.mio.core.server.api.ServerProtocol
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okio.BufferedSource

enum class RemoteConnectionStatus { CONNECTING, CONNECTED, RECONNECTING, CLOSED }

// 节点级唯一权威 SSE 长连接（GET /api/v1/events，对齐 OpenCode / Pi 单事件流范式）：
// 全部实时事件（流式正文、运行态、审批/提问、权限模式、排队消息、待办与数据失效）均由本流单管下发；
// 配合客户端 45s 读超时与服务端 15s 心跳，半开断链自动判死重连并触发 Invalidate(ALL) 全量快照对账。
class ServerEventStream(
    private val client: RemoteHttpClient,
) : AutoCloseable {
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _events = MutableSharedFlow<ServerEventEnvelope>(extraBufferCapacity = 512)
    val events: SharedFlow<ServerEventEnvelope> = _events.asSharedFlow()

    private val _status = MutableStateFlow(RemoteConnectionStatus.CONNECTING)
    val status: StateFlow<RemoteConnectionStatus> = _status.asStateFlow()

    init {
        scope.launch { runLoop() }
    }

    private suspend fun runLoop() {
        var backoffMs = 500L
        var hadConnectedOnce = false
        while (scope.isActive) {
            val call = client.sseClient.newCall(
                client.newRequestBuilder("/events")
                    .header("Accept", "text/event-stream")
                    .header("Cache-Control", "no-cache")
                    .get()
                    .build(),
            )
            try {
                val resp = call.execute()
                resp.use {
                    if (!it.isSuccessful) {
                        throw RemoteApiException(it.code, "SSE_ERROR", "Events SSE failed with HTTP ${it.code}")
                    }
                    _status.value = RemoteConnectionStatus.CONNECTED
                    backoffMs = 500L
                    if (hadConnectedOnce) {
                        _events.emit(
                            ServerEventEnvelope(
                                seq = 0L,
                                timestampMs = System.currentTimeMillis(),
                                event = ServerEvent.Invalidate(InvalidateScopes.ALL),
                            ),
                        )
                    }
                    hadConnectedOnce = true
                    readSseLines(it.body.source()) { payload ->
                        runCatching { ServerProtocol.json.decodeFromString<ServerEventEnvelope>(payload) }
                            .getOrNull()
                            ?.let { env ->
                                // 保持单流顺序：关键生命周期与失效事件挂起发射永不丢弃；高频中间帧仅在极端满载时允许跳过。
                                when (env.event) {
                                    is ServerEvent.DisplayParts, is ServerEvent.DisplayStats -> _events.tryEmit(env)
                                    else -> _events.emit(env)
                                }
                            }
                    }
                }
            } catch (c: CancellationException) {
                call.cancel()
                throw c
            } catch (_: Throwable) {
                call.cancel()
            }
            if (!scope.isActive) break
            _status.value = RemoteConnectionStatus.RECONNECTING
            delay(backoffMs)
            backoffMs = (backoffMs * 2L).coerceAtMost(8_000L)
        }
    }

    override fun close() {
        _status.value = RemoteConnectionStatus.CLOSED
        scope.cancel()
    }

    companion object {
        // 直读 Okio BufferedSource，绕过 Java InputStreamReader/BufferedReader 双层 8KB 缓冲，实现逐帧零延迟投递
        private suspend fun readSseLines(source: BufferedSource, onData: suspend (String) -> Unit) {
            val dataBuf = StringBuilder()
            while (true) {
                val line = source.readUtf8Line() ?: break
                when {
                    line.isEmpty() -> {
                        if (dataBuf.isNotEmpty()) {
                            onData(dataBuf.toString())
                            dataBuf.setLength(0)
                        }
                    }
                    line.startsWith("data:") -> {
                        if (dataBuf.isNotEmpty()) dataBuf.append('\n')
                        dataBuf.append(line.removePrefix("data:").trimStart())
                    }
                }
            }
            if (dataBuf.isNotEmpty()) onData(dataBuf.toString())
        }
    }
}
