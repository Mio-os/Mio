package com.mine.mio.core.browser.cdp

import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

data class CdpEvent(
    val method: String,
    val params: JsonObject,
    val sessionId: String?,
)

class CdpProtocolException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/**
 * 纯 JVM Chrome DevTools Protocol (CDP) JSON-RPC 2.0 传输连接（基于 OkHttp 原生 WebSocket）。
 * 支持多 sessionId 扁平多路复用、请求-响应关联与异步事件广播。
 */
class CdpConnection private constructor(
    private val webSocket: WebSocket,
    private val pending: ConcurrentHashMap<Int, CompletableDeferred<JsonObject>>,
    private val closed: AtomicBoolean,
    private val eventFlow: MutableSharedFlow<CdpEvent>,
) : Closeable {

    private val idSeq = AtomicInteger(0)

    val events: SharedFlow<CdpEvent> = eventFlow.asSharedFlow()
    val isClosed: Boolean get() = closed.get()

    suspend fun send(
        method: String,
        params: JsonObject = EMPTY_JSON,
        sessionId: String? = null,
        timeoutMs: Long = 15_000L,
    ): JsonObject {
        if (closed.get()) throw CdpProtocolException("CDP 连接已关闭（调用 $method 失败）")
        val id = idSeq.incrementAndGet()
        val deferred = CompletableDeferred<JsonObject>()
        pending[id] = deferred
        val payload = buildJsonObject {
            put("id", id)
            put("method", method)
            if (params.isNotEmpty()) put("params", params)
            if (!sessionId.isNullOrBlank()) put("sessionId", sessionId)
        }.toString()
        if (!webSocket.send(payload)) {
            pending.remove(id)
            throw CdpProtocolException("CDP WebSocket 发送失败：$method")
        }
        return try {
            withTimeout(timeoutMs) { deferred.await() }
        } finally {
            pending.remove(id)
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            runCatching { webSocket.close(1000, "closed") }
            failAllPending(CdpProtocolException("CDP 连接已关闭"))
        }
    }

    private fun failAllPending(error: Throwable) {
        val entries = pending.entries.toList()
        pending.clear()
        entries.forEach { it.value.completeExceptionally(error) }
    }

    companion object {
        val EMPTY_JSON = JsonObject(emptyMap())
        private val json = Json { ignoreUnknownKeys = true }

        suspend fun connect(
            client: OkHttpClient,
            wsUrl: String,
            timeoutMs: Long = 10_000L,
        ): CdpConnection {
            val openSignal = CompletableDeferred<Unit>()
            val pending = ConcurrentHashMap<Int, CompletableDeferred<JsonObject>>()
            val closed = AtomicBoolean(false)
            val events = MutableSharedFlow<CdpEvent>(
                extraBufferCapacity = 512,
                onBufferOverflow = BufferOverflow.DROP_OLDEST,
            )

            val listener = object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    openSignal.complete(Unit)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    val obj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
                    val id = obj["id"]?.jsonPrimitive?.intOrNull
                    if (id != null) {
                        val deferred = pending.remove(id) ?: return
                        val err = obj["error"] as? JsonObject
                        if (err != null) {
                            val msg = err["message"]?.jsonPrimitive?.contentOrNull ?: err.toString()
                            deferred.completeExceptionally(CdpProtocolException(msg))
                        } else {
                            deferred.complete((obj["result"] as? JsonObject) ?: EMPTY_JSON)
                        }
                        return
                    }
                    val method = obj["method"]?.jsonPrimitive?.contentOrNull ?: return
                    val params = (obj["params"] as? JsonObject) ?: EMPTY_JSON
                    val sessionId = obj["sessionId"]?.jsonPrimitive?.contentOrNull
                    events.tryEmit(CdpEvent(method, params, sessionId))
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    closed.set(true)
                    val err = CdpProtocolException("CDP 连接中断：${t.message ?: t.javaClass.simpleName}", t)
                    if (!openSignal.isCompleted) openSignal.completeExceptionally(err)
                    val all = pending.entries.toList()
                    pending.clear()
                    all.forEach { it.value.completeExceptionally(err) }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    closed.set(true)
                    val err = CdpProtocolException("CDP 连接已关闭（$code $reason）")
                    if (!openSignal.isCompleted) openSignal.completeExceptionally(err)
                    val all = pending.entries.toList()
                    pending.clear()
                    all.forEach { it.value.completeExceptionally(err) }
                }
            }

            val ws = client.newWebSocket(Request.Builder().url(wsUrl).build(), listener)
            try {
                withTimeout(timeoutMs) { openSignal.await() }
            } catch (t: Throwable) {
                closed.set(true)
                runCatching { ws.cancel() }
                throw t
            }
            return CdpConnection(ws, pending, closed, events)
        }
    }
}
