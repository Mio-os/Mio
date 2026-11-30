package com.mine.mio.core.tools.mcp

import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.tool.McpAppResource
import com.mine.mio.core.domain.tool.McpOAuthCoordinator
import com.mine.mio.core.domain.tool.McpProtocolMode
import com.mine.mio.core.domain.tool.McpServerStatus
import com.mine.mio.core.model.McpAppUiMeta
import com.mine.mio.core.model.McpServer
import com.mine.mio.core.model.McpTransport
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import java.io.File
import java.io.InterruptedIOException
import kotlin.coroutines.coroutineContext
import com.mine.mio.core.domain.coroutines.runSuspendCatching

internal data class McpToolsSnapshot(
    val tools: List<ToolDefinition>,
    val ttlMs: Long? = null,
    val status: McpServerStatus,
)

// 单个 MCP 服务器客户端：HTTP 自动协商（2026-07-28 无状态优先 → Streamable HTTP 回退）、SSE 兼容、
// tools/list 全量分页与 ttlMs、tools/call 多模态解析与 io.modelcontextprotocol/tasks 轮询、OAuth 401 自动续票。
internal class McpClient(
    private val http: OkHttpClient,
    private val json: Json,
    private val server: McpServer,
    private val longTask: suspend () -> Boolean = { false },
    private val oauth: McpOAuthCoordinator = McpOAuthCoordinator.Noop,
    private val imageOutDir: File? = null,
    private val backgroundTasks: McpBackgroundTaskManager? = null,
    private val media: MediaRepository? = null,
) {
    @Volatile private var session: McpSession? = null
    @Volatile var status: McpServerStatus = McpServerStatus()
        private set
    @Volatile var lastWwwAuthenticate: String? = null
        private set

    private suspend fun resolvedHeaders(): Map<String, String> {
        val custom = runSuspendCatching {
            if (server.headersJson.isBlank()) emptyMap()
            else json.parseToJsonElement(server.headersJson).obj()
                ?.entries?.mapNotNull { (k, v) ->
                    val key = k.trim()
                    val value = (v.str() ?: v.toString()).trim()
                    if (key.isBlank() || value.isBlank()) null else key to value
                }?.toMap()
                ?: emptyMap()
        }.getOrDefault(emptyMap())
        val hasManualAuth = custom.keys.any { it.equals("Authorization", ignoreCase = true) }
        if (hasManualAuth) return custom
        val token = oauth.validAccessToken(server.id) ?: return custom
        return custom + ("Authorization" to "Bearer $token")
    }

    private suspend fun ensureSession(): McpSession {
        session?.let { return it }
        return when (server.transport) {
            McpTransport.HTTP -> negotiateHttpSession()
            McpTransport.SSE -> connectLegacySse()
            McpTransport.STDIO -> throw McpException(-1, "STDIO 传输在 Android 上不受支持")
        }
    }

    // HTTP 自动协商：先探测 2026-07-28 无状态 server/discover，不支持则回退 2025-11-25 Streamable HTTP initialize。
    private suspend fun negotiateHttpSession(): McpSession {
        val stateless = StatelessHttpMcpSession(http, json, server.url, ::resolvedHeaders)
        val discover = runSuspendCatching {
            withDeadline(INIT_TIMEOUT_MS, "连接服务器") {
                stateless.request("server/discover", null, INIT_TIMEOUT_MS)
            }
        }
        discover.onSuccess { res ->
            val obj = res.obj() ?: JsonObject(emptyMap())
            val negotiated = pickStatelessVersion(obj)
            val active = if (negotiated == stateless.protocolVersion) stateless
            else StatelessHttpMcpSession(http, json, server.url, ::resolvedHeaders, negotiated)
            val info = obj["serverInfo"].obj() ?: obj["io.modelcontextprotocol/serverInfo"].obj()
            val caps = obj["capabilities"].obj()
            val supportsTasks = caps?.get("extensions")?.obj()?.containsKey(McpJsonRpc.EXT_TASKS) == true
            status = McpServerStatus(
                protocolVersion = active.protocolVersion,
                mode = McpProtocolMode.STATELESS_HTTP,
                serverName = info?.get("name")?.str(),
                supportsTasks = supportsTasks,
            )
            session = active
            return active
        }

        val err = discover.exceptionOrNull()
        if (err is CancellationException) throw err
        if (err is McpException && err.isAuthRequired) {
            lastWwwAuthenticate = err.wwwAuthenticate
            status = McpServerStatus(authRequired = true, authChallenge = err.wwwAuthenticate, errorMessage = err.message)
            throw err
        }
        if (err != null && !shouldFallbackToStreamable(err)) {
            status = McpServerStatus(errorMessage = err.message)
            throw err
        }

        // 回退有状态 Streamable HTTP（2025-11-25 / 2025-06-18 / 2025-03-26）
        val streamable = StreamableHttpMcpSession(http, json, server.url, ::resolvedHeaders)
        val initObj = withDeadline(INIT_TIMEOUT_MS, "连接服务器") { streamable.handshake(INIT_TIMEOUT_MS) }
        val supportsTasks = initObj["capabilities"]?.obj()?.get("tasks") != null ||
            initObj["capabilities"]?.obj()?.get("extensions")?.obj()?.containsKey(McpJsonRpc.EXT_TASKS) == true
        status = McpServerStatus(
            protocolVersion = streamable.protocolVersion,
            mode = McpProtocolMode.STREAMABLE_HTTP,
            serverName = initObj["serverInfo"]?.obj()?.get("name")?.str(),
            supportsTasks = supportsTasks,
        )
        session = streamable
        return streamable
    }

    private suspend fun connectLegacySse(): McpSession {
        val sse = SseMcpSession(http, json, server.url, ::resolvedHeaders)
        try {
            val initObj = withDeadline(INIT_TIMEOUT_MS, "连接服务器") { sse.handshake(INIT_TIMEOUT_MS) }
            status = McpServerStatus(
                protocolVersion = sse.protocolVersion,
                mode = McpProtocolMode.LEGACY_SSE,
                serverName = initObj["serverInfo"]?.obj()?.get("name")?.str(),
            )
            session = sse
            return sse
        } catch (e: Throwable) {
            sse.close()
            throw e
        }
    }

    // 列工具：固定 30 秒上限，支持 nextCursor 全量分页与 2026-07-28 ttlMs 缓存提示。
    suspend fun listTools(): McpToolsSnapshot = withAuthRetry {
        val s = ensureSession()
        val collected = mutableListOf<ToolDefinition>()
        var cursor: String? = null
        var minTtlMs: Long? = null
        var pages = 0
        do {
            val params = cursor?.let { buildJsonObject { put("cursor", it) } }
            val result = withDeadline(INIT_TIMEOUT_MS, "获取工具列表") {
                s.request("tools/list", params, INIT_TIMEOUT_MS)
            }
            val obj = result.obj()
            val items = obj?.get("tools")?.arr().orEmpty()
            collected += McpResultParser.parseToolDefinitions(server.id, items)
            obj?.get("ttlMs")?.num()?.takeIf { it > 0L }?.let { ttl ->
                minTtlMs = minTtlMs?.let { minOf(it, ttl) } ?: ttl
            }
            cursor = obj?.get("nextCursor")?.str()?.takeIf { it.isNotBlank() }
            pages++
        } while (cursor != null && pages < MAX_LIST_PAGES)
        McpToolsSnapshot(tools = collected, ttlMs = minTtlMs, status = status)
    }

    // 调工具：默认前台同步等待；当显式 background=true 且远端返回 2026-07-28 taskId 时转入后台作业立即返 job_id。
    // tools/call 与 tasks/get 分段鉴权重试：已创建远端任务后续票只继续轮询，绝不重复创建任务。
    suspend fun callTool(
        name: String,
        arguments: JsonObject,
        background: Boolean = false,
        notify: Boolean = true,
        call: com.mine.mio.core.domain.tool.ToolCallContext? = null,
        mcpUi: McpAppUiMeta? = null,
    ): ToolResultContent {
        val timeoutMs = if (longTask()) LONG_TASK_CALL_TIMEOUT_MS else CALL_TIMEOUT_MS
        val (s, initial) = withAuthRetry {
            val session = ensureSession()
            val resp = withDeadline(timeoutMs, "调用工具 $name") {
                session.request("tools/call", buildJsonObject { put("name", name); put("arguments", arguments) }, timeoutMs, name)
            }
            session to resp
        }
        val obj = initial.obj()
        val taskId = obj?.takeIf { it["resultType"]?.str() == "task" }?.get("taskId")?.str()
        if (taskId != null && background && backgroundTasks != null && call != null) {
            val serverLabel = status.serverName?.takeIf(String::isNotBlank) ?: server.name
            val jobId = backgroundTasks.start(serverLabel, name, s, taskId, obj, timeoutMs, imageOutDir, call, notify, media)
            val tail = if (notify) "完成或失败后会自动通知本会话并返回结果；可继续其他工作，无其他工作时结束当前轮等待通知，不要反复查询。"
            else "此任务为静默后台作业，不自动通知；需要结果时用 job_output 按 job_id 读取，不要反复查询等待完成。"
            return ToolResultContent("已转入后台 MCP 作业 job_id=$jobId（工具：$name，远端任务：$taskId）。$tail")
        }
        val result = if (taskId != null) withDeadline(timeoutMs, "调用工具 $name") { pollMcpTaskWithAuth(taskId, obj, timeoutMs) } else initial
        val parsed = McpResultParser.parseToolResult(result, imageOutDir, media)
        val appPart = McpResultParser.parseMcpAppPart(server.id, name, mcpUi, arguments, result, parsed)
        return if (appPart != null) parsed.copy(mcpApp = appPart) else parsed
    }

    // 读取 MCP App 资源（ui://），返回 HTML 与 CSP 放行域名。
    suspend fun readResource(uri: String): McpAppResource = withAuthRetry {
        val s = ensureSession()
        val res = withDeadline(INIT_TIMEOUT_MS, "读取资源 $uri") {
            s.request("resources/read", buildJsonObject { put("uri", uri) }, INIT_TIMEOUT_MS, uri)
        }
        McpResultParser.parseResourceRead(uri, res)
    }

    // 代 MCP App 页面发起 tools/call，返回原始 JSON-RPC result（供页面内回调）。
    suspend fun callToolRaw(name: String, arguments: JsonObject): JsonElement {
        val timeoutMs = if (longTask()) LONG_TASK_CALL_TIMEOUT_MS else CALL_TIMEOUT_MS
        val initial = withAuthRetry {
            val s = ensureSession()
            withDeadline(timeoutMs, "调用工具 $name") {
                s.request("tools/call", buildJsonObject { put("name", name); put("arguments", arguments) }, timeoutMs, name)
            }
        }
        val obj = initial.obj()
        val taskId = obj?.takeIf { it["resultType"]?.str() == "task" }?.get("taskId")?.str()
        return if (taskId != null) withDeadline(timeoutMs, "调用工具 $name") { pollMcpTaskWithAuth(taskId, obj, timeoutMs) } else initial
    }

    private suspend fun pollMcpTaskWithAuth(taskId: String, initial: JsonObject, timeoutMs: Long): JsonElement =
        pollMcpTask(taskId, initial, timeoutMs) { method, params, rpcTimeoutMs ->
            withAuthRetry { ensureSession().request(method, params, rpcTimeoutMs) }
        }

    fun close() {
        session?.close()
        session = null
    }

    private suspend fun <T> withAuthRetry(block: suspend () -> T): T = try {
        block()
    } catch (e: McpException) {
        if (e.isAuthRequired) {
            lastWwwAuthenticate = e.wwwAuthenticate
            val refreshed = oauth.refreshAccessToken(server.id)
            if (refreshed != null) {
                close()
                block()
            } else {
                status = status.copy(authRequired = true, authChallenge = e.wwwAuthenticate, errorMessage = e.message)
                throw e
            }
        } else {
            status = status.copy(authRequired = false, errorMessage = e.message)
            throw e
        }
    }

    private fun pickStatelessVersion(discoverObj: JsonObject): String {
        val supported = discoverObj["protocolVersions"]?.arr()?.mapNotNull { it.str() }.orEmpty()
        if (McpJsonRpc.PROTOCOL_STATELESS in supported) return McpJsonRpc.PROTOCOL_STATELESS
        return discoverObj["protocolVersion"]?.str()?.takeIf { it.isNotBlank() }
            ?: supported.firstOrNull()
            ?: McpJsonRpc.PROTOCOL_STATELESS
    }

    private fun shouldFallbackToStreamable(err: Throwable): Boolean {
        if (err !is McpException) return false
        if (err.httpStatus in setOf(400, 404, 405, 422, 501)) return true
        if (err.code in setOf(-32601, -32600, -32602)) return true
        val msg = err.message.orEmpty().lowercase()
        return "method not found" in msg || "unsupported" in msg || "initialize" in msg || "session" in msg
    }

    private suspend fun <T> withDeadline(ms: Long, what: String, block: suspend () -> T): T = try {
        withTimeout(ms) { block() }
    } catch (e: TimeoutCancellationException) {
        coroutineContext.ensureActive()
        throw timeoutError(ms, what)
    } catch (e: InterruptedIOException) {
        throw timeoutError(ms, what)
    }

    private fun timeoutError(ms: Long, what: String): McpException = McpException(
        -1,
        "$what 超过 ${ms / 1000} 秒无响应，已中断。" + if (ms == CALL_TIMEOUT_MS) {
            "若该工具本身耗时长，请在 MCP 页面打开「长时任务运行」（上限 ${LONG_TASK_CALL_TIMEOUT_MS / 1000} 秒）"
        } else {
            "请检查服务器地址与网络"
        },
    )

    private companion object {
        const val INIT_TIMEOUT_MS = 30_000L
        const val CALL_TIMEOUT_MS = 120_000L
        const val LONG_TASK_CALL_TIMEOUT_MS = 300_000L
        const val MAX_LIST_PAGES = 50
    }
}
