package com.mine.mio.core.remote

import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.ServerEvent
import com.mine.mio.core.server.api.ServerEventEnvelope
import com.mine.mio.core.server.api.ServerProtocol
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Call
import okio.BufferedSource

enum class RemoteConnectionStatus { CONNECTING, CONNECTED, RECONNECTING, CLOSED }

// 节点级唯一权威 SSE 长连接（GET /api/v1/events，对齐 OpenCode / Pi 单事件流范式）：
// - 全部实时事件（流式正文、运行态、审批/提问、权限模式、排队消息、待办与数据失效）均由本流单管下发；
// - 配合客户端 45s 读超时与服务端 15s 心跳，半开断链自动判死重连并触发 Invalidate(ALL) 全量快照对账；
// - 按订阅者隔离的有序队列：readSseLines 永不被任一慢订阅者（如 HTTP 刷新仓库）反压阻塞，
//   单订阅者队列内仅按 (sessionId, replyId) 合并同段高频 DisplayParts/DisplayStats，关键事件永不丢弃。
class ServerEventStream(
    private val client: RemoteHttpClient,
) : AutoCloseable {
    private class Subscriber {
        private val lock = Any()
        private val queue = ArrayDeque<ServerEventEnvelope>()
        private var closed = false
        val signal = Channel<Unit>(Channel.CONFLATED)

        fun enqueue(envelope: ServerEventEnvelope) {
            synchronized(lock) {
                if (closed) return
                if (!coalesceTailLocked(queue, envelope)) {
                    queue.addLast(envelope)
                }
            }
            signal.trySend(Unit)
        }

        fun poll(): ServerEventEnvelope? = synchronized(lock) { queue.removeFirstOrNull() }

        fun close() {
            synchronized(lock) {
                closed = true
                queue.clear()
            }
            signal.close()
        }
    }

    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val closed = AtomicBoolean(false)
    private val activeCall = AtomicReference<Call?>(null)
    private val subscribers = CopyOnWriteArrayList<Subscriber>()

    val events: Flow<ServerEventEnvelope> = flow {
        if (closed.get()) return@flow
        val sub = Subscriber()
        subscribers.add(sub)
        try {
            while (true) {
                while (true) {
                    val next = sub.poll() ?: break
                    emit(next)
                }
                if (closed.get()) break
                val got = sub.signal.receiveCatching()
                if (got.isClosed) {
                    while (true) {
                        val next = sub.poll() ?: break
                        emit(next)
                    }
                    break
                }
            }
        } finally {
            subscribers.remove(sub)
            sub.close()
        }
    }

    private val _status = MutableStateFlow(RemoteConnectionStatus.CONNECTING)
    val status: StateFlow<RemoteConnectionStatus> = _status.asStateFlow()

    init {
        scope.launch { runLoop() }
    }

    internal fun dispatch(envelope: ServerEventEnvelope) {
        if (closed.get()) return
        for (sub in subscribers) {
            sub.enqueue(envelope)
        }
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
            activeCall.set(call)
            if (closed.get()) {
                activeCall.compareAndSet(call, null)
                call.cancel()
                break
            }
            try {
                val resp = call.execute()
                resp.use {
                    if (!it.isSuccessful) {
                        throw RemoteApiException(it.code, "SSE_ERROR", "Events SSE failed with HTTP ${it.code}")
                    }
                    _status.value = RemoteConnectionStatus.CONNECTED
                    backoffMs = 500L
                    if (hadConnectedOnce) {
                        dispatch(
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
                            ?.let(::dispatch)
                    }
                    if (!closed.get()) {
                        MineLog.w(TAG, "SSE 流正常 EOF 结束，准备重连: ${client.baseUrl}")
                    }
                }
            } catch (c: CancellationException) {
                call.cancel()
                throw c
            } catch (error: Throwable) {
                call.cancel()
                if (!closed.get()) {
                    MineLog.w(TAG, "SSE 连接中断，${backoffMs}ms 后重连 (${error.javaClass.simpleName}: ${error.message})")
                }
            } finally {
                activeCall.compareAndSet(call, null)
            }
            if (closed.get() || !scope.isActive) break
            _status.value = RemoteConnectionStatus.RECONNECTING
            delay(backoffMs)
            backoffMs = (backoffMs * 2L).coerceAtMost(8_000L)
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        _status.value = RemoteConnectionStatus.CLOSED
        activeCall.getAndSet(null)?.cancel()
        val active = subscribers.toList()
        subscribers.clear()
        active.forEach { it.close() }
        scope.cancel()
    }

    companion object {
        private const val TAG = "ServerEventStream"

        private fun coalesceTailLocked(queue: ArrayDeque<ServerEventEnvelope>, incoming: ServerEventEnvelope): Boolean {
            val ev = incoming.event
            if (ev !is ServerEvent.DisplayParts && ev !is ServerEvent.DisplayStats) return false
            val sessionId = if (ev is ServerEvent.DisplayParts) ev.sessionId else (ev as ServerEvent.DisplayStats).sessionId
            val replyId = if (ev is ServerEvent.DisplayParts) ev.replyId else (ev as ServerEvent.DisplayStats).replyId
            for (i in queue.lastIndex downTo 0) {
                val existing = queue[i].event
                if (existing.sessionIdOrNull() != sessionId) continue
                if (existing.isLifecycleBarrier()) return false
                if (ev is ServerEvent.DisplayParts && existing is ServerEvent.DisplayParts && existing.replyId == replyId) {
                    queue[i] = incoming
                    return true
                }
                if (ev is ServerEvent.DisplayStats && existing is ServerEvent.DisplayStats && existing.replyId == replyId) {
                    queue[i] = incoming
                    return true
                }
            }
            return false
        }

        private fun ServerEvent.sessionIdOrNull(): String? = when (this) {
            is ServerEvent.DisplayStarted -> sessionId
            is ServerEvent.DisplayEnded -> sessionId
            is ServerEvent.DisplayFailed -> sessionId
            is ServerEvent.DisplayParts -> sessionId
            is ServerEvent.DisplayStats -> sessionId
            is ServerEvent.Terminal -> sessionId
            is ServerEvent.LiveState -> sessionId
            is ServerEvent.Invalidate -> id
            else -> null
        }

        private fun ServerEvent.isLifecycleBarrier(): Boolean = when (this) {
            is ServerEvent.DisplayStarted,
            is ServerEvent.DisplayEnded,
            is ServerEvent.DisplayFailed,
            is ServerEvent.Terminal,
            is ServerEvent.Invalidate,
            is ServerEvent.SessionSnapshot,
            -> true
            else -> false
        }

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
