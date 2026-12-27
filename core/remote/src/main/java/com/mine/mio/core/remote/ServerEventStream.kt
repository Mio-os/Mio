package com.mine.mio.core.remote

import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.ServerEvent
import com.mine.mio.core.server.api.ServerEventEnvelope
import com.mine.mio.core.server.api.ServerProtocol
import com.mine.mio.core.server.api.coalesceServerEventTail
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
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

// 节点级唯一权威 SSE 长连接（GET /api/v1/events，单事件流 + Last-Event-ID 断点续传）：
// - 全部实时事件（流式增量补丁、运行态、审批/提问、权限模式、排队消息、待办与数据失效）均由本流单管下发；
// - 重连自动携带 Last-Event-ID：服务端回放窗内闪断无缝补齐缺失帧（零 HTTP 重载），超窗/重启/老服自动降级 Invalidate(ALL)；
// - 按订阅者隔离的有序队列：readSseLines 永不被任一慢订阅者反压阻塞，相邻 DisplayPartsDelta 按 baseRev->rev 连续合并。
class ServerEventStream(
    private val client: RemoteHttpClient,
    autoStart: Boolean = true,
) : AutoCloseable {
    private class Subscriber {
        private val lock = Any()
        private val queue = ArrayDeque<ServerEventEnvelope>()
        private var closed = false
        val signal = Channel<Unit>(Channel.CONFLATED)

        fun enqueue(envelope: ServerEventEnvelope) {
            synchronized(lock) {
                if (closed) return
                if (!coalesceServerEventTail(queue, envelope)) {
                    if (queue.size >= MAX_SUBSCRIBER_QUEUE) {
                        // 慢订阅者超限时折叠为 Invalidate(ALL) 防止无界堆增长。
                        queue.clear()
                        queue.addLast(
                            ServerEventEnvelope(
                                seq = envelope.seq,
                                timestampMs = envelope.timestampMs,
                                event = ServerEvent.Invalidate(InvalidateScopes.ALL),
                            ),
                        )
                    } else {
                        queue.addLast(envelope)
                    }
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

    private class InvalidationListener(
        val scopes: Set<String>,
        val onInvalidate: () -> Unit,
    )

    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val closed = AtomicBoolean(false)
    private val activeCall = AtomicReference<Call?>(null)
    private val subscribers = CopyOnWriteArrayList<Subscriber>()
    private val invalidationListeners = CopyOnWriteArrayList<InvalidationListener>()
    private val lastSeq = AtomicLong(0L)
    private val globalInvalidationSeq = AtomicLong(0L)
    private val scopeInvalidationSeq = ConcurrentHashMap<String, AtomicLong>()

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
        if (autoStart) {
            scope.launch { runLoop() }
        }
    }

    internal fun currentLastSeq(): Long = lastSeq.get()

    internal fun subscriberCountForTest(): Int = subscribers.size

    internal fun invalidationListenerCountForTest(): Int = invalidationListeners.size

    // 返回指定失效域（含全局 ALL）自流建立以来的单调累加计数，供短生命周期订阅者补齐离线/后台期间错过的 SSE 失效。
    internal fun scopeInvalidationEpoch(scopes: Set<String>): Long =
        globalInvalidationSeq.get() + scopes.sumOf { scopeInvalidationSeq[it]?.get() ?: 0L }

    // 仅关心 Invalidate(scope) 的远端缓存流走轻量直通监听：
    // 高频流式 DisplayPartsDelta 永不入队、永不加锁、永不唤醒几十条休眠协程。
    internal fun registerInvalidationListener(
        scopes: Set<String>,
        onInvalidate: () -> Unit,
    ): AutoCloseable {
        if (closed.get()) return AutoCloseable {}
        val listener = InvalidationListener(scopes, onInvalidate)
        invalidationListeners.add(listener)
        if (closed.get()) {
            invalidationListeners.remove(listener)
            return AutoCloseable {}
        }
        return AutoCloseable { invalidationListeners.remove(listener) }
    }

    internal fun dispatch(envelope: ServerEventEnvelope) {
        if (closed.get()) return
        val ev = envelope.event
        if (ev is ServerEvent.Invalidate && ev.scope == InvalidateScopes.ALL) {
            lastSeq.set(envelope.seq.coerceAtLeast(0L))
        } else if (envelope.seq > 0L) {
            advanceLastSeqMonotonic(envelope.seq)
        }
        if (ev is ServerEvent.Invalidate) {
            val scope = ev.scope
            if (scope == InvalidateScopes.ALL) {
                globalInvalidationSeq.incrementAndGet()
            } else {
                scopeInvalidationSeq.computeIfAbsent(scope) { AtomicLong(0L) }.incrementAndGet()
            }
            for (listener in invalidationListeners) {
                if (scope == InvalidateScopes.ALL || scope in listener.scopes) {
                    listener.onInvalidate()
                }
            }
        }
        for (sub in subscribers) {
            sub.enqueue(envelope)
        }
    }

    private fun advanceLastSeqMonotonic(seq: Long) {
        while (true) {
            val prev = lastSeq.get()
            if (seq <= prev) return
            if (lastSeq.compareAndSet(prev, seq)) return
        }
    }

    // 处理重连后的首帧协商与老服兜底：
    // - 新版服务端首帧心跳携带 resumed=true（由服务端权威决定精确补发或下发 Invalidate(ALL)），解除本地猜跳号；
    // - 网络侧 Invalidate(ALL) 无条件重置 lastSeq（含服务端重启后 seq=0L 场景），根除死循环重连风暴；
    // - 连到忽略 Last-Event-ID 的老服务端（resumed=false）或重启导致 seq 回卷时，自动补发一次 Invalidate(ALL)。
    internal fun dispatchFromNetwork(envelope: ServerEventEnvelope, resumedFromSeq: Long?): Long? {
        var pendingResume = resumedFromSeq
        val ev = envelope.event
        val isServerInvalidateAll = ev is ServerEvent.Invalidate && ev.scope == InvalidateScopes.ALL
        if (pendingResume != null && ev is ServerEvent.Heartbeat && ev.resumed) {
            pendingResume = null
        } else if (pendingResume != null && isServerInvalidateAll) {
            pendingResume = null
        } else if (pendingResume != null && envelope.seq > 0L) {
            if (envelope.seq > pendingResume + 1L || envelope.seq <= pendingResume) {
                dispatch(
                    ServerEventEnvelope(
                        seq = 0L,
                        timestampMs = System.currentTimeMillis(),
                        event = ServerEvent.Invalidate(InvalidateScopes.ALL),
                    ),
                )
            }
            pendingResume = null
        }
        dispatch(envelope)
        return pendingResume
    }

    private suspend fun runLoop() {
        var backoffMs = 500L
        var hadConnectedOnce = false
        while (scope.isActive) {
            val resumeSeq = if (hadConnectedOnce) lastSeq.get().takeIf { it > 0L } else null
            var activeForLoop: Call? = null
            try {
                val builder = client.awaitRequestBuilder("/events")
                    .header("Accept", "text/event-stream")
                    .header("Cache-Control", "no-cache")
                if (resumeSeq != null) {
                    builder.header("Last-Event-ID", resumeSeq.toString())
                }
                val call = client.sseClient.newCall(builder.get().build())
                activeForLoop = call
                activeCall.set(call)
                if (closed.get()) {
                    activeCall.compareAndSet(call, null)
                    call.cancel()
                    break
                }
                val resp = call.execute()
                resp.use {
                    if (!it.isSuccessful) {
                        throw RemoteApiException(it.code, "SSE_ERROR", "Events SSE failed with HTTP ${it.code}")
                    }
                    _status.value = RemoteConnectionStatus.CONNECTED
                    backoffMs = 500L
                    if (hadConnectedOnce && resumeSeq == null) {
                        // 此前尚未收到过有效 seq，退回一次全量快照对账。
                        dispatch(
                            ServerEventEnvelope(
                                seq = 0L,
                                timestampMs = System.currentTimeMillis(),
                                event = ServerEvent.Invalidate(InvalidateScopes.ALL),
                            ),
                        )
                    }
                    hadConnectedOnce = true
                    var pendingResume = resumeSeq
                    readSseLines(it.body.source()) { payload ->
                        val decoded = runCatching {
                            ServerProtocol.json.decodeFromString<ServerEventEnvelope>(payload)
                        }.onFailure { err ->
                            MineLog.w(
                                TAG,
                                "SSE 事件解码失败，已跳过 (${err.javaClass.simpleName}: ${err.message}): ${payload.take(240)}",
                            )
                        }.getOrNull() ?: return@readSseLines
                        pendingResume = dispatchFromNetwork(decoded, pendingResume)
                    }
                    if (!closed.get()) {
                        MineLog.w(TAG, "SSE 流正常 EOF 结束，准备重连: ${client.baseUrl}")
                    }
                }
            } catch (c: CancellationException) {
                activeForLoop?.cancel()
                throw c
            } catch (error: Throwable) {
                activeForLoop?.cancel()
                if (!closed.get()) {
                    MineLog.w(TAG, "SSE 连接中断，${backoffMs}ms 后重连 (${error.javaClass.simpleName}: ${error.message})")
                }
            } finally {
                activeForLoop?.let { activeCall.compareAndSet(it, null) }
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
        invalidationListeners.clear()
        active.forEach { it.close() }
        scope.cancel()
    }

    companion object {
        private const val TAG = "ServerEventStream"
        private const val MAX_SUBSCRIBER_QUEUE = 2048
        internal const val MAX_SSE_EVENT_BYTES = 16L * 1024L * 1024L

        // 直读 Okio BufferedSource，绕过 Java InputStreamReader/BufferedReader 双层 8KB 缓冲，实现逐帧零延迟投递；
        // 对齐桌面端 httpTransport.ts 16 MiB 单行/单帧上限，防止异常/恶意远端流无限拼接引发 OOM。
        internal suspend fun readSseLines(
            source: BufferedSource,
            maxEventBytes: Long = MAX_SSE_EVENT_BYTES,
            onData: suspend (String) -> Unit,
        ) {
            val dataBuf = StringBuilder()
            while (true) {
                val line = readBoundedUtf8Line(source, maxEventBytes) ?: break
                when {
                    line.isEmpty() -> {
                        if (dataBuf.isNotEmpty()) {
                            onData(dataBuf.toString())
                            dataBuf.setLength(0)
                        }
                    }
                    line.startsWith("data:") -> {
                        val payload = line.removePrefix("data:").trimStart()
                        val extra = payload.length + if (dataBuf.isNotEmpty()) 1 else 0
                        if (dataBuf.length.toLong() + extra.toLong() > maxEventBytes) {
                            dataBuf.setLength(0)
                            throw IOException("SSE event frame exceeded $maxEventBytes bytes limit")
                        }
                        if (dataBuf.isNotEmpty()) dataBuf.append('\n')
                        dataBuf.append(payload)
                    }
                }
            }
            if (dataBuf.isNotEmpty()) onData(dataBuf.toString())
        }

        private fun readBoundedUtf8Line(source: BufferedSource, maxBytes: Long): String? {
            if (source.exhausted()) return null
            val nl = source.indexOf('\n'.code.toByte(), 0L, maxBytes + 1L)
            if (nl != -1L) {
                if (nl > maxBytes) {
                    throw IOException("SSE line exceeded $maxBytes bytes limit")
                }
                val raw = source.readUtf8(nl)
                source.skip(1L)
                return if (raw.endsWith('\r')) raw.dropLast(1) else raw
            }
            if (source.buffer.size > maxBytes) {
                throw IOException("SSE line exceeded $maxBytes bytes limit")
            }
            val rest = source.readUtf8()
            return if (rest.endsWith('\r')) rest.dropLast(1) else rest
        }
    }
}
