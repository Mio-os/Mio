package com.mine.mio.core.tools.mcp

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

// MCP 协议异常：携带 JSON-RPC error.code / HTTP 状态码 / 401 WWW-Authenticate 头。
class McpException(
    val code: Int,
    message: String,
    val httpStatus: Int? = null,
    val wwwAuthenticate: String? = null,
) : Exception("MCP $code: $message") {
    val isAuthRequired: Boolean get() = httpStatus == 401
}

// ---- null-safe JSON 访问（core:tools 独立工具，避免依赖 core:network） ----

internal fun JsonElement?.obj(): JsonObject? = this as? JsonObject
internal fun JsonElement?.arr(): JsonArray? = this as? JsonArray
internal fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.contentOrNull
internal fun JsonElement?.bool(): Boolean? = (this as? JsonPrimitive)?.booleanOrNull
internal fun JsonElement?.num(): Long? = (this as? JsonPrimitive)?.longOrNull

// JSON-RPC 2.0 消息编解码：同时覆盖 2026-07-28 无状态自描述请求与旧版 Streamable/SSE 握手请求。
internal object McpJsonRpc {
    const val PROTOCOL_STATELESS = "2026-07-28"
    const val PROTOCOL_STREAMABLE = "2025-11-25"
    const val PROTOCOL_LEGACY_SSE = "2024-11-05"

    const val CLIENT_NAME = "Mio"
    const val CLIENT_VERSION = "1.0"

    const val HEADER_PROTOCOL_VERSION = "MCP-Protocol-Version"
    const val HEADER_SESSION_ID = "Mcp-Session-Id"
    const val HEADER_METHOD = "Mcp-Method"
    const val HEADER_NAME = "Mcp-Name"

    const val META_PROTOCOL_VERSION = "io.modelcontextprotocol/protocolVersion"
    const val META_CLIENT_INFO = "io.modelcontextprotocol/clientInfo"
    const val META_CLIENT_CAPABILITIES = "io.modelcontextprotocol/clientCapabilities"
    const val EXT_TASKS = "io.modelcontextprotocol/tasks"
    const val EXT_UI = "io.modelcontextprotocol/ui"
    const val MCP_APP_MIME = "text/html;profile=mcp-app"

    fun request(id: Long, method: String, params: JsonObject? = null): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("method", method)
        params?.let { put("params", it) }
    }

    // 2026-07-28 无状态自描述请求：每条请求在 params._meta 内携带协议版本、客户端信息与扩展能力。
    fun statelessRequest(
        id: Long,
        method: String,
        params: JsonObject? = null,
        protocolVersion: String = PROTOCOL_STATELESS,
        enableTasks: Boolean = true,
    ): JsonObject {
        val mergedParams = buildJsonObject {
            params?.forEach { (k, v) -> if (k != "_meta") put(k, v) }
            put("_meta", buildJsonObject {
                params?.get("_meta").obj()?.forEach { (k, v) -> put(k, v) }
                put(META_PROTOCOL_VERSION, protocolVersion)
                put(META_CLIENT_INFO, clientInfo())
                put(META_CLIENT_CAPABILITIES, statelessCapabilities(enableTasks))
            })
        }
        return request(id, method, mergedParams)
    }

    fun notification(method: String, params: JsonObject? = null): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("method", method)
        params?.let { put("params", it) }
    }

    fun initializeParams(protocolVersion: String): JsonObject = buildJsonObject {
        put("protocolVersion", protocolVersion)
        put("capabilities", buildJsonObject {
            put("extensions", buildJsonObject {
                put(EXT_UI, uiExtensionCapability())
            })
        })
        put("clientInfo", clientInfo())
    }

    private fun clientInfo(): JsonObject = buildJsonObject {
        put("name", CLIENT_NAME)
        put("version", CLIENT_VERSION)
    }

    private fun statelessCapabilities(enableTasks: Boolean): JsonObject = buildJsonObject {
        put("extensions", buildJsonObject {
            if (enableTasks) put(EXT_TASKS, buildJsonObject { })
            put(EXT_UI, uiExtensionCapability())
        })
    }

    private fun uiExtensionCapability(): JsonObject = buildJsonObject {
        put("mimeTypes", buildJsonArray { add(JsonPrimitive(MCP_APP_MIME)) })
    }

    // 从响应对象取 result；含 error 则抛 McpException；无 result 回退 JsonNull。
    fun resultOf(obj: JsonObject): JsonElement {
        obj["error"]?.obj()?.let { err ->
            throw McpException(
                code = err["code"]?.num()?.toInt() ?: -1,
                message = err["message"]?.str() ?: "未知错误",
            )
        }
        return obj["result"] ?: JsonNull
    }
}
