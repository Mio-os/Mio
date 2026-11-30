package com.mine.mio.core.tools.mcp

import com.mine.mio.core.domain.tool.McpProtocolMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import com.mine.mio.core.domain.coroutines.runSuspendCatching

// 旧式 SSE 传输（2024-11-05 规范）：GET 长连接拿 endpoint 事件，POST 请求，结果经 GET 流按 id 路由。
internal class SseMcpSession(
    private val http: OkHttpClient,
    private val json: Json,
    private val url: String,
    private val headersProvider: suspend () -> Map<String, String>,
) : McpSession {
    override val mode: McpProtocolMode = McpProtocolMode.LEGACY_SSE
    @Volatile override var protocolVersion: String = McpJsonRpc.PROTOCOL_LEGACY_SSE
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val idGen = AtomicLong(1)
    private val pending = ConcurrentHashMap<Long, CompletableDeferred<JsonObject>>()
    private val endpointReady = CompletableDeferred<String>()
    @Volatile private var sessionId: String? = null
    private var call: Call? = null

    init {
        scope.launch { openStream() }
    }

    suspend fun handshake(timeoutMs: Long): JsonObject {
        val result = request("initialize", McpJsonRpc.initializeParams(McpJsonRpc.PROTOCOL_LEGACY_SSE), timeoutMs)
        val obj = result.obj() ?: JsonObject(emptyMap())
        obj["protocolVersion"]?.str()?.takeIf { it.isNotBlank() }?.let { protocolVersion = it }
        notify("notifications/initialized", null, timeoutMs)
        return obj
    }

    override suspend fun request(
        method: String,
        params: JsonObject?,
        callTimeoutMs: Long,
        targetName: String?,
    ): JsonElement {
        val endpoint = endpointReady.await()
        val id = idGen.getAndIncrement()
        val deferred = CompletableDeferred<JsonObject>()
        pending[id] = deferred
        try {
            val headers = headersProvider()
            val req = Request.Builder().url(endpoint)
                .header("Content-Type", JSON_MEDIA)
                .header("Accept", "$JSON_MEDIA, text/event-stream")
                .apply {
                    sessionId?.let { header(McpJsonRpc.HEADER_SESSION_ID, it) }
                    headers.forEach { (k, v) -> header(k, v) }
                }
                .post(McpJsonRpc.request(id, method, params).toString().toRequestBody(JSON_MEDIA.toMediaType()))
                .build()
            post(req, callTimeoutMs)
            return McpJsonRpc.resultOf(deferred.await())
        } finally {
            pending.remove(id)
        }
    }

    override suspend fun notify(method: String, params: JsonObject?, callTimeoutMs: Long) {
        val endpoint = endpointReady.await()
        val headers = headersProvider()
        val req = Request.Builder().url(endpoint)
            .header("Content-Type", JSON_MEDIA)
            .apply {
                sessionId?.let { header(McpJsonRpc.HEADER_SESSION_ID, it) }
                headers.forEach { (k, v) -> header(k, v) }
            }
            .post(McpJsonRpc.notification(method, params).toString().toRequestBody(JSON_MEDIA.toMediaType()))
            .build()
        post(req, callTimeoutMs)
    }

    private suspend fun post(req: Request, callTimeoutMs: Long) {
        val call = http.newCall(req)
        call.timeout().timeout(callTimeoutMs, TimeUnit.MILLISECONDS)
        withContext(Dispatchers.IO) {
            call.awaitResponse().use { resp ->
                if (resp.code >= 400) {
                    val msg = runSuspendCatching { resp.body?.string() }.getOrNull().orEmpty().take(240)
                    throw McpException(resp.code, "HTTP ${resp.code}: $msg", resp.code, resp.header("WWW-Authenticate"))
                }
            }
        }
    }

    override fun close() {
        call?.cancel()
        scope.cancel()
        pending.values.forEach { it.completeExceptionally(McpException(-1, "会话已关闭")) }
    }

    private suspend fun openStream() {
        try {
            val headers = headersProvider()
            val req = Request.Builder().url(url)
                .header("Accept", "text/event-stream")
                .apply { headers.forEach { (k, v) -> header(k, v) } }
                .build()
            val c = http.newCall(req)
            call = c
            // 有意保留阻塞 execute()：SSE 长活流（readTimeout=0），取消由 close() 承包。
            withContext(Dispatchers.IO) {
                c.execute().use { resp ->
                    if (!resp.isSuccessful) {
                        val err = McpException(
                            code = resp.code,
                            message = "SSE 连接失败 HTTP ${resp.code}",
                            httpStatus = resp.code,
                            wwwAuthenticate = resp.header("WWW-Authenticate"),
                        )
                        endpointReady.completeExceptionally(err)
                        return@use
                    }
                    sessionId = resp.header(McpJsonRpc.HEADER_SESSION_ID)
                    val source = resp.body?.source() ?: return@use
                    var eventName: String? = null
                    val dataBuf = StringBuilder()
                    fun flushEvent() {
                        val data = dataBuf.toString().trim()
                        dataBuf.clear()
                        val ev = eventName
                        eventName = null
                        if (data.isEmpty()) return
                        if (ev == "endpoint") {
                            endpointReady.complete(resolveUrl(url, data))
                            return
                        }
                        val obj = runSuspendCatching { json.parseToJsonElement(data).obj() }.getOrNull() ?: return
                        obj["id"]?.num()?.let { pending[it]?.complete(obj) }
                    }
                    while (true) {
                        val rawLine = source.readUtf8Line() ?: break
                        val line = rawLine.trimEnd('\r')
                        when {
                            line.isEmpty() -> flushEvent()
                            line.startsWith("event:") -> eventName = line.removePrefix("event:").trim()
                            line.startsWith("data:") -> {
                                if (dataBuf.isNotEmpty()) dataBuf.append('\n')
                                dataBuf.append(line.removePrefix("data:").removePrefix(" "))
                            }
                        }
                    }
                    flushEvent()
                }
            }
        } catch (e: Exception) {
            endpointReady.completeExceptionally(e)
            pending.values.forEach { it.completeExceptionally(e) }
        }
    }
}

private fun resolveUrl(base: String, rel: String): String = when {
    rel.startsWith("http://") || rel.startsWith("https://") -> rel
    rel.startsWith("/") -> {
        val i = base.indexOf("/", base.indexOf("://") + 3)
        (if (i < 0) base else base.substring(0, i)) + rel
    }
    else -> base.substringBeforeLast('/') + "/" + rel
}
