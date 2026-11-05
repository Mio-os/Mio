package com.mine.minechat.core.tools.mcp

import com.mine.minechat.core.model.McpServer
import com.mine.minechat.core.model.McpTransport
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import java.io.InterruptedIOException
import kotlin.coroutines.coroutineContext

// 单个 MCP 服务器的客户端会话：connect(initialize) → listTools/callTool → close，传输按 server.transport 二选一。
// longTask 为「长时任务运行」开关的实时取值（suspend 闭包，仅 tools/call 跟随）。
internal class McpClient(
    private val http: OkHttpClient,
    private val json: Json,
    private val server: McpServer,
    private val longTask: suspend () -> Boolean = { false },
) {
    private var session: McpSession? = null

    private fun extraHeaders(): Map<String, String> = runCatching {
        if (server.headersJson.isBlank()) emptyMap()
        else json.parseToJsonElement(server.headersJson).obj()
            ?.entries?.associate { (k, v) -> k to (v.str() ?: v.toString()) }
            ?: emptyMap()
    }.getOrDefault(emptyMap())

    private suspend fun ensureSession(): McpSession {
        session?.let { return it }
        val headers = extraHeaders()
        val s: McpSession = when (server.transport) {
            McpTransport.SSE -> SseMcpSession(http, json, server.url, headers)
            McpTransport.HTTP -> HttpMcpSession(http, json, server.url, headers)
            McpTransport.STDIO -> throw McpException(-1, "STDIO 传输在 Android 上不受支持")
        }
        withDeadline(INIT_TIMEOUT_MS, "连接服务器") {
            s.request(
                "initialize",
                buildJsonObject {
                    put("protocolVersion", McpJsonRpc.PROTOCOL_VERSION)
                    put("capabilities", buildJsonObject { })
                    put("clientInfo", buildJsonObject { put("name", "MineChat"); put("version", "1.0") })
                },
                INIT_TIMEOUT_MS,
            )
        }
        withDeadline(INIT_TIMEOUT_MS, "连接服务器") { s.notify("notifications/initialized", null, INIT_TIMEOUT_MS) }
        session = s
        return s
    }

    // 列工具：固定 30 秒上限，不跟随「长时任务运行」开关。
    suspend fun listTools(): List<ToolDefinition> {
        val s = ensureSession()
        val result: JsonElement = withDeadline(INIT_TIMEOUT_MS, "获取工具列表") {
            s.request("tools/list", null, INIT_TIMEOUT_MS)
        }
        val tools = result.obj()?.get("tools")?.arr() ?: return emptyList()
        return tools.mapNotNull { t ->
            val o = t.obj() ?: return@mapNotNull null
            val name = o["name"]?.str() ?: return@mapNotNull null
            ToolDefinition(
                name = name,
                description = o["description"]?.str() ?: "",
                inputSchema = o["inputSchema"]?.obj() ?: buildJsonObject { put("type", "object") },
                source = ToolSource.MCP,
                group = server.id,
            )
        }
    }

    // 调工具：唯一跟随「长时任务运行」的口（默认 120s，开关打开放宽到 LONG_TASK_CALL_TIMEOUT_MS）。
    suspend fun callTool(name: String, arguments: JsonObject): ToolResultContent {
        val s = ensureSession()
        val ms = if (longTask()) LONG_TASK_CALL_TIMEOUT_MS else CALL_TIMEOUT_MS
        val result: JsonElement = withDeadline(ms, "调用工具 $name") {
            s.request("tools/call", buildJsonObject { put("name", name); put("arguments", arguments) }, ms)
        }
        val obj = result.obj()
        val isError = obj?.get("isError")?.bool() ?: false
        val text = obj?.get("content")?.arr().orEmpty()
            .mapNotNull { it.obj()?.get("text")?.str() }
            .joinToString("\n")
        return ToolResultContent(text, isError)
    }

    fun close() {
        session?.close()
        session = null
    }

    // 给一次调用套硬上限，并把两类超时（协程侧/OkHttp 看门狗）都翻译成普通工具错误。
    private suspend fun <T> withDeadline(ms: Long, what: String, block: suspend () -> T): T = try {
        withTimeout(ms) { block() }
    } catch (e: TimeoutCancellationException) {
        // 父协程真被取消时异常同型，必须原样放行，不得把用户取消改写成工具错误
        coroutineContext.ensureActive()
        throw timeoutError(ms, what)
    } catch (e: InterruptedIOException) {
        throw timeoutError(ms, what)
    }

    // 超时文案：仅「工具调用且未开长时开关」建议开开关，其余档只建议查地址与网络。
    private fun timeoutError(ms: Long, what: String): McpException = McpException(
        -1,
        "$what 超过 ${ms / 1000} 秒无响应，已中断。" + if (ms == CALL_TIMEOUT_MS) {
            "若该工具本身耗时长，请在 MCP 页面打开「长时任务运行」（上限 ${LONG_TASK_CALL_TIMEOUT_MS / 1000} 秒）"
        } else {
            "请检查服务器地址与网络"
        },
    )

    private companion object {
        // initialize / tools-list 的固定上限，不跟随长时开关。
        const val INIT_TIMEOUT_MS = 30_000L

        // tools/call 默认上限。
        const val CALL_TIMEOUT_MS = 120_000L

        // 打开「长时任务运行」后的 tools/call 上限。
        const val LONG_TASK_CALL_TIMEOUT_MS = 300_000L
    }
}