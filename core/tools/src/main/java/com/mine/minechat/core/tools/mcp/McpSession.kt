package com.mine.minechat.core.tools.mcp

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val JSON_MEDIA = "application/json"

/**
 * 把一次 OkHttp 调用挂到协程上（异步 `enqueue` + 取消即 `call.cancel()`）。
 *
 * **为什么不能用 `execute()`**（2026-09-26 性能债务 #1 的病根）：`execute()` 是**阻塞**调用、**不是挂起点**，
 * 而协程取消只在挂起点被观测 ⇒ 外层 `withTimeout` 定时器到点了，调用方仍被卡在 socket 读上，直到它自己
 * 返回；配上 `readTimeout(0)` 就是**永远返回不了**——超时形同虚设。改走 `enqueue` 后 `invokeOnCancellation`
 * 会真的 `cancel()` 掉这次调用，阻塞的读被立即打断，超时才真正生效。
 *
 * ⚠ 它**不是**全部保险：取消发生在 `awaitResponse()` 返回**之后**（响应头已到、正在读 body）时，
 * `invokeOnCancellation` 已被摘除、`cancel()` 不会发生 ⇒ 仍需 [Call.timeout] 那道 OkHttp 自带的看门狗兜底。
 */
private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (cont.isActive) cont.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            // 已取消：这次响应无人接收，必须就地关掉，否则连接与 body 泄漏
            if (cont.isActive) cont.resume(response) else response.close()
        }
    })
}

/** 一个已完成握手的 MCP 会话：串行收发 JSON-RPC 请求（错误抛 [McpException]）。 */
internal interface McpSession {
    /**
     * 发请求并阻塞等该 id 的 result。
     * [callTimeoutMs] = **整次 HTTP 调用**的硬上限（建连 + 写 + 读 body 全含在内），必须与调用方
     * `withTimeout` 用同一个数：前者封住「取消晚了、body 读卡住」那个窗口，后者负责当场打断。
     */
    suspend fun request(method: String, params: JsonObject?, callTimeoutMs: Long): JsonElement

    /** 发通知（无响应，如 notifications/initialized）。[callTimeoutMs] 语义同 [request]。 */
    suspend fun notify(method: String, params: JsonObject?, callTimeoutMs: Long)

    fun close()
}

/**
 * Streamable HTTP（2025-03-26）：单一 POST 端点，响应同帧返回 JSON 或内联 SSE；
 * 会话由响应的 Mcp-Session-Id 头维持，后续请求回传。
 */
internal class HttpMcpSession(
    private val http: OkHttpClient,
    private val json: Json,
    private val url: String,
    private val headers: Map<String, String>,
) : McpSession {
    private val idGen = AtomicLong(1)
    @Volatile private var sessionId: String? = null

    override suspend fun request(method: String, params: JsonObject?, callTimeoutMs: Long): JsonElement =
        withContext(Dispatchers.IO) {
            val id = idGen.getAndIncrement()
            val body = McpJsonRpc.request(id, method, params).toString()
            val (contentType, bodyStr) = send(body, callTimeoutMs)
            McpJsonRpc.resultOf(parseResponse(contentType, bodyStr, id))
        }

    override suspend fun notify(method: String, params: JsonObject?, callTimeoutMs: Long) {
        withContext(Dispatchers.IO) {
            send(McpJsonRpc.notification(method, params).toString(), callTimeoutMs) // 通知无响应，忽略
        }
    }

    override fun close() = Unit

    private suspend fun send(body: String, callTimeoutMs: Long): Pair<String, String> {
        val req = Request.Builder().url(url)
            .header("Content-Type", JSON_MEDIA)
            .header("Accept", "$JSON_MEDIA, text/event-stream")
            .apply {
                sessionId?.let { header("Mcp-Session-Id", it) }
                headers.forEach { (k, v) -> header(k, v) }
            }
            .post(body.toRequestBody(JSON_MEDIA.toMediaType()))
            .build()
        val call = http.newCall(req)
        // 按调用方给的上限封这一次调用（OkHttp 自己的看门狗，协程侧取消不到时兜底）
        call.timeout().timeout(callTimeoutMs, TimeUnit.MILLISECONDS)
        call.awaitResponse().use { resp ->
            sessionId = resp.header("Mcp-Session-Id") ?: sessionId
            if (resp.code >= 400) {
                val msg = runCatching { resp.body?.string() }.getOrNull().orEmpty().take(200)
                throw McpException(resp.code, "HTTP ${resp.code}: $msg")
            }
            return resp.header("Content-Type").orEmpty() to (resp.body?.string().orEmpty())
        }
    }

    /** 按 Content-Type 分流：内联 SSE 里找匹配 id 的 message，否则按单 JSON-RPC 响应解析。 */
    private fun parseResponse(contentType: String, bodyStr: String, id: Long): JsonObject = when {
        bodyStr.isBlank() -> throw McpException(-1, "空响应（服务器可能采用 202 + 分离 SSE，暂不支持）")
        "text/event-stream" in contentType -> parseSseFrames(bodyStr, json).firstOrNull { it["id"]?.num() == id }
            ?: throw McpException(-1, "SSE 响应未找到 id=$id")
        else -> json.parseToJsonElement(bodyStr).obj()
            ?: throw McpException(-1, "非法 JSON-RPC 响应")
    }
}

/**
 * SSE（2024-11-05，双端点）：先 GET 拉 SSE，首个 endpoint 事件给出 POST 地址；请求 POST 过去，
 * 响应经 GET 流以 message 事件返回、按 id 路由到挂起方。
 */
internal class SseMcpSession(
    private val http: OkHttpClient,
    private val json: Json,
    private val url: String,
    private val headers: Map<String, String>,
) : McpSession {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val idGen = AtomicLong(1)
    private val pending = ConcurrentHashMap<Long, CompletableDeferred<JsonObject>>()
    private val endpointReady = CompletableDeferred<String>()
    @Volatile private var sessionId: String? = null
    private var call: Call? = null

    init {
        scope.launch { openStream() }
    }

    override suspend fun request(method: String, params: JsonObject?, callTimeoutMs: Long): JsonElement {
        // 全路径皆挂起点（endpointReady.await / post 内的 awaitResponse / deferred.await）⇒ 外部
        // withTimeout 在任一段都能当场打断（#19 前 post 里的 execute() 是阻塞读，取消在此有盲区）
        val endpoint = endpointReady.await()
        val id = idGen.getAndIncrement()
        val deferred = CompletableDeferred<JsonObject>()
        pending[id] = deferred
        try {
            val req = Request.Builder().url(endpoint)
                .header("Content-Type", JSON_MEDIA)
                .header("Accept", "$JSON_MEDIA, text/event-stream")
                .apply {
                    sessionId?.let { header("Mcp-Session-Id", it) }
                    headers.forEach { (k, v) -> header(k, v) }
                }
                .post(McpJsonRpc.request(id, method, params).toString().toRequestBody(JSON_MEDIA.toMediaType()))
                .build()
            post(req, callTimeoutMs)
            // 结果经 GET 流回来；deferred.await() 是挂起点，超时在此生效
            return McpJsonRpc.resultOf(deferred.await())
        } finally {
            pending.remove(id)
        }
    }

    override suspend fun notify(method: String, params: JsonObject?, callTimeoutMs: Long) {
        val endpoint = endpointReady.await()
        val req = Request.Builder().url(endpoint)
            .header("Content-Type", JSON_MEDIA)
            .apply {
                sessionId?.let { header("Mcp-Session-Id", it) }
                headers.forEach { (k, v) -> header(k, v) }
            }
            .post(McpJsonRpc.notification(method, params).toString().toRequestBody(JSON_MEDIA.toMediaType()))
            .build()
        post(req, callTimeoutMs)
    }

    /**
     * POST 一条消息过去（响应体不含 result，结果走 GET 流）；按 [callTimeoutMs] 封这次调用。
     *
     * 2026-09-26（#19，#1 的同源收尾）改 `execute()` 为 [awaitResponse]：改前 `call.timeout()` 已封住上限
     * （**不是 #1 那种无界挂起**），但 `execute()` 是**阻塞调用、不是挂起点** ⇒ 协程侧取消/超时打不断它，
     * IO 线程要一直占到 OkHttp 看门狗到点——最长档（长时开关 300s）白占 5 分钟。改后取消即 `call.cancel()`，
     * 与 `HttpMcpSession.send` 同款。`Dispatchers.IO` 保留，承接 close 的系统调用。
     *
     * 2026-09-26（#20）补快速失败：改前 4xx/5xx 被**静默吞掉**（从不看响应码）⇒ 端点已死 / 会话 ID 失效时
     * result 永远不会从 GET 流回来，挂起方干等 [callTimeoutMs] 满额（最长 300s）才报超时。改后 ≥400 就地抛
     * [McpException]（成功档是 202 Accepted、body 无内容；**仅错误档**才读 body 取诊断，与
     * `HttpMcpSession.send:114-117` 同款手法）——错误档读 body 期间取消打不断的那个小窗口由 `call.timeout()`
     * 兜底（它覆盖整次调用含 body 读）。`notify` 路径同享此闸：通知被拒 = 会话已坏，早炸早重建。
     */
    private suspend fun post(req: Request, callTimeoutMs: Long) {
        val call = http.newCall(req)
        call.timeout().timeout(callTimeoutMs, TimeUnit.MILLISECONDS)
        withContext(Dispatchers.IO) {
            call.awaitResponse().use { resp ->
                if (resp.code >= 400) {
                    val msg = runCatching { resp.body?.string() }.getOrNull().orEmpty().take(200)
                    throw McpException(resp.code, "HTTP ${resp.code}: $msg")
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
            val req = Request.Builder().url(url)
                .header("Accept", "text/event-stream")
                .apply { headers.forEach { (k, v) -> header(k, v) } }
                .build()
            val c = http.newCall(req); call = c
            // ⚠ 有意保留的阻塞 execute()（全仓唯一 readTimeout(0) 的长活连接）：这条调用**就是 SSE 流本身**，
            // 没有「一次调用结束」的边界可超时——健康的流可以合法静默几分钟，停在这里的 IO 线程是设计使然
            // （#1/#19 修的都是有限调用那侧，勿把本处当漏网之鱼「顺手改掉」）。
            // 有界性由 close() 承包：registry 的 invalidate() 在保存/删除/停用时无条件 cancel 这个 call。
            withContext(Dispatchers.IO) {
                c.execute().use { resp ->
                    if (!resp.isSuccessful) {
                        endpointReady.completeExceptionally(McpException(resp.code, "SSE 连接失败 HTTP ${resp.code}"))
                        return@use
                    }
                    sessionId = resp.header("Mcp-Session-Id")
                    val source = resp.body?.source() ?: return@use
                    var eventName: String? = null
                    while (true) {
                        val line = source.readUtf8Line() ?: break
                        when {
                            line.startsWith("event:") -> eventName = line.removePrefix("event:").trim()
                            line.startsWith("data:") -> {
                                val data = line.removePrefix("data:").trim()
                                if (eventName == "endpoint") {
                                    endpointReady.complete(resolveUrl(url, data))
                                    eventName = null
                                    continue
                                }
                                val obj = runCatching { json.parseToJsonElement(data).obj() }.getOrNull()
                                if (obj == null) { eventName = null; continue }
                                if (obj.containsKey("id")) {
                                    obj["id"]?.num()?.let { pending[it]?.complete(obj) }
                                }
                                // 无 id 的服务端通知/请求，v1 忽略
                                eventName = null
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            endpointReady.completeExceptionally(e)
            pending.values.forEach { it.completeExceptionally(e) }
        }
    }
}

/** 把 SSE endpoint 事件里的相对地址解析成绝对 URL。 */
private fun resolveUrl(base: String, rel: String): String = when {
    rel.startsWith("http://") || rel.startsWith("https://") -> rel
    rel.startsWith("/") -> {
        val i = base.indexOf("/", base.indexOf("://") + 3)
        (if (i < 0) base else base.substring(0, i)) + rel
    }
    else -> base.substringBeforeLast('/') + "/" + rel
}

/** 把一段内联 SSE 文本（api 响应用）切成一串 JSON-RPC message。 */
private fun parseSseFrames(bodyStr: String, json: Json): List<JsonObject> =
    bodyStr.lineSequence()
        .filter { it.startsWith("data:") }
        .mapNotNull { line -> json.parseToJsonElement(line.removePrefix("data:").trim()).obj() }
        .toList()