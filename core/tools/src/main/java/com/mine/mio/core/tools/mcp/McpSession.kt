package com.mine.mio.core.tools.mcp

import com.mine.mio.core.domain.tool.McpProtocolMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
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
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import com.mine.mio.core.domain.coroutines.runSuspendCatching

internal const val JSON_MEDIA = "application/json"

// 把一次 OkHttp 调用挂到协程上：enqueue + 取消即 call.cancel()；读 body 阶段由 Call.timeout 兜底。
internal suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (cont.isActive) cont.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            if (cont.isActive) cont.resume(response) else response.close()
        }
    })
}

// 已建立的 MCP 传输会话（无状态 2026-07-28 / 有状态 Streamable HTTP / 旧式 SSE 共用接口）。
internal interface McpSession {
    val mode: McpProtocolMode
    val protocolVersion: String

    suspend fun request(
        method: String,
        params: JsonObject?,
        callTimeoutMs: Long,
        targetName: String? = null,
    ): JsonElement

    suspend fun notify(method: String, params: JsonObject?, callTimeoutMs: Long)

    fun close()
}

// 2026-07-28 无状态 HTTP 核心传输：免 initialize 握手、无 Mcp-Session-Id；
// 每条请求自描述 _meta + MCP-Protocol-Version / Mcp-Method / Mcp-Name 路由头。
internal class StatelessHttpMcpSession(
    private val http: OkHttpClient,
    private val json: Json,
    private val url: String,
    private val headersProvider: suspend () -> Map<String, String>,
    override val protocolVersion: String = McpJsonRpc.PROTOCOL_STATELESS,
) : McpSession {
    override val mode: McpProtocolMode = McpProtocolMode.STATELESS_HTTP
    private val idGen = AtomicLong(1)

    override suspend fun request(
        method: String,
        params: JsonObject?,
        callTimeoutMs: Long,
        targetName: String?,
    ): JsonElement = withContext(Dispatchers.IO) {
        val id = idGen.getAndIncrement()
        val payload = McpJsonRpc.statelessRequest(id, method, params, protocolVersion).toString()
        val headers = headersProvider()
        val req = Request.Builder().url(url)
            .header("Content-Type", JSON_MEDIA)
            .header("Accept", "$JSON_MEDIA, text/event-stream")
            .header(McpJsonRpc.HEADER_PROTOCOL_VERSION, protocolVersion)
            .header(McpJsonRpc.HEADER_METHOD, method)
            .apply {
                if (!targetName.isNullOrBlank()) header(McpJsonRpc.HEADER_NAME, targetName)
                headers.forEach { (k, v) -> header(k, v) }
            }
            .post(payload.toRequestBody(JSON_MEDIA.toMediaType()))
            .build()
        val (contentType, bodyStr) = executePost(http, req, callTimeoutMs)
        McpJsonRpc.resultOf(parseHttpRpcResponse(contentType, bodyStr, id, json))
    }

    override suspend fun notify(method: String, params: JsonObject?, callTimeoutMs: Long) = Unit

    override fun close() = Unit
}

// 2025-11-25 / 2025-06-18 / 2025-03-26 有状态 Streamable HTTP 传输：
// 支持 initialize 版本协商、MCP-Protocol-Version 头、Mcp-Session-Id 404 自动重建与 close() HTTP DELETE。
internal class StreamableHttpMcpSession(
    private val http: OkHttpClient,
    private val json: Json,
    private val url: String,
    private val headersProvider: suspend () -> Map<String, String>,
) : McpSession {
    override val mode: McpProtocolMode = McpProtocolMode.STREAMABLE_HTTP
    @Volatile override var protocolVersion: String = McpJsonRpc.PROTOCOL_STREAMABLE
        private set
    @Volatile private var sessionId: String? = null
    private val idGen = AtomicLong(1)

    suspend fun handshake(timeoutMs: Long): JsonObject {
        sessionId = null
        val initResult = sendRpc("initialize", McpJsonRpc.initializeParams(McpJsonRpc.PROTOCOL_STREAMABLE), timeoutMs, includeVersionHeader = false)
        val resultObj = initResult.obj() ?: JsonObject(emptyMap())
        resultObj["protocolVersion"]?.str()?.takeIf { it.isNotBlank() }?.let { protocolVersion = it }
        notify("notifications/initialized", null, timeoutMs)
        return resultObj
    }

    override suspend fun request(
        method: String,
        params: JsonObject?,
        callTimeoutMs: Long,
        targetName: String?,
    ): JsonElement = try {
        sendRpc(method, params, callTimeoutMs, includeVersionHeader = true)
    } catch (e: McpException) {
        // Streamable HTTP 规范：Mcp-Session-Id 失效时服务端返回 404 → 自动重建会话并重试一次。
        if (e.httpStatus == 404 && sessionId != null) {
            handshake(minOf(callTimeoutMs, 30_000L))
            sendRpc(method, params, callTimeoutMs, includeVersionHeader = true)
        } else {
            throw e
        }
    }

    override suspend fun notify(method: String, params: JsonObject?, callTimeoutMs: Long) {
        withContext(Dispatchers.IO) {
            val req = buildPost(McpJsonRpc.notification(method, params).toString(), headersProvider(), includeVersionHeader = true)
            executePost(http, req, callTimeoutMs, allowEmptyBody = true)
        }
    }

    override fun close() {
        val sid = sessionId ?: return
        sessionId = null
        // 尽力异步 DELETE 释放服务端会话资源，不阻塞调用方。
        val req = Request.Builder().url(url)
            .header(McpJsonRpc.HEADER_SESSION_ID, sid)
            .header(McpJsonRpc.HEADER_PROTOCOL_VERSION, protocolVersion)
            .delete()
            .build()
        http.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = Unit
            override fun onResponse(call: Call, response: Response) { response.close() }
        })
    }

    private suspend fun sendRpc(
        method: String,
        params: JsonObject?,
        callTimeoutMs: Long,
        includeVersionHeader: Boolean,
    ): JsonElement = withContext(Dispatchers.IO) {
        val id = idGen.getAndIncrement()
        val req = buildPost(McpJsonRpc.request(id, method, params).toString(), headersProvider(), includeVersionHeader)
        val (contentType, bodyStr) = executePost(http, req, callTimeoutMs, onSessionHeader = { sid ->
            if (!sid.isNullOrBlank()) sessionId = sid
        })
        McpJsonRpc.resultOf(parseHttpRpcResponse(contentType, bodyStr, id, json))
    }

    private fun buildPost(body: String, headers: Map<String, String>, includeVersionHeader: Boolean): Request =
        Request.Builder().url(url)
            .header("Content-Type", JSON_MEDIA)
            .header("Accept", "$JSON_MEDIA, text/event-stream")
            .apply {
                if (includeVersionHeader) header(McpJsonRpc.HEADER_PROTOCOL_VERSION, protocolVersion)
                sessionId?.let { header(McpJsonRpc.HEADER_SESSION_ID, it) }
                headers.forEach { (k, v) -> header(k, v) }
            }
            .post(body.toRequestBody(JSON_MEDIA.toMediaType()))
            .build()
}

internal suspend fun executePost(
    http: OkHttpClient,
    req: Request,
    callTimeoutMs: Long,
    allowEmptyBody: Boolean = false,
    onSessionHeader: ((String?) -> Unit)? = null,
): Pair<String, String> {
    val call = http.newCall(req)
    call.timeout().timeout(callTimeoutMs, TimeUnit.MILLISECONDS)
    val parentJob = currentCoroutineContext().job
    // 子 Job 在父协程进入 Cancelling 时立刻到达 Cancelled，避免阻塞读正文期间 invokeOnCompletion 不触发。
    val cancelSignal = Job(parentJob)
    cancelSignal.invokeOnCompletion { cause -> if (cause != null) runSuspendCatching { call.cancel() } }
    try {
        call.awaitResponse().use { resp ->
            onSessionHeader?.invoke(resp.header(McpJsonRpc.HEADER_SESSION_ID))
            if (resp.code >= 400) {
                val msg = runSuspendCatching { resp.body.string() }.getOrNull().orEmpty().take(240)
                throw McpException(
                    code = resp.code,
                    message = "HTTP ${resp.code}${if (msg.isNotBlank()) ": $msg" else ""}",
                    httpStatus = resp.code,
                    wwwAuthenticate = resp.header("WWW-Authenticate"),
                )
            }
            val ct = resp.header("Content-Type").orEmpty()
            val body = if (resp.code == 202 || resp.code == 204) {
                runSuspendCatching { resp.body.string() }.getOrNull().orEmpty()
            } else {
                resp.body.string()
            }
            if (!allowEmptyBody && body.isBlank() && resp.code == 202) {
                throw McpException(-1, "服务端返回 202 空响应（分离 SSE 推送通道暂未建立）", httpStatus = 202)
            }
            return ct to body
        }
    } catch (e: IOException) {
        if (!parentJob.isActive) throw CancellationException("MCP HTTP request cancelled", e)
        throw e
    } finally {
        cancelSignal.complete()
    }
}

internal fun parseHttpRpcResponse(contentType: String, bodyStr: String, id: Long, json: Json): JsonObject = when {
    bodyStr.isBlank() -> throw McpException(-1, "服务器返回空响应")
    "text/event-stream" in contentType.lowercase() ->
        parseSseJsonObjects(bodyStr, json).firstOrNull { it["id"]?.num() == id }
            ?: throw McpException(-1, "SSE 响应未找到 id=$id")
    else -> json.parseToJsonElement(bodyStr).obj()
        ?: throw McpException(-1, "非法 JSON-RPC 响应")
}

// 完整 SSE 帧解析：支持多行 data: 拼接与 \r\n，忽略非 JSON 心跳/注释帧。
internal fun parseSseJsonObjects(bodyStr: String, json: Json): List<JsonObject> {
    val out = mutableListOf<JsonObject>()
    val buf = StringBuilder()
    fun flush() {
        val raw = buf.toString().trim()
        buf.clear()
        if (raw.isEmpty()) return
        runCatching { json.parseToJsonElement(raw).obj() }.getOrNull()?.let(out::add)
    }
    for (rawLine in bodyStr.lineSequence()) {
        val line = rawLine.trimEnd('\r')
        when {
            line.isEmpty() -> flush()
            line.startsWith("data:") -> {
                if (buf.isNotEmpty()) buf.append('\n')
                buf.append(line.removePrefix("data:").removePrefix(" "))
            }
        }
    }
    flush()
    return out
}
