package com.mine.minechat.core.tools.mcp

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** MCP 协议异常：携带 JSON-RPC error.code + message。 */
class McpException(val code: Int, message: String) : Exception("MCP $code: $message")

// ---- null-safe JSON 访问（core:tools 无法用 core:network 的 JsonOrNull，这里自备几行） ----

internal fun JsonElement?.obj(): JsonObject? = this as? JsonObject
internal fun JsonElement?.arr(): JsonArray? = this as? JsonArray
internal fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.contentOrNull
internal fun JsonElement?.bool(): Boolean? = (this as? JsonPrimitive)?.booleanOrNull
internal fun JsonElement?.num(): Long? = (this as? JsonPrimitive)?.longOrNull

/** JSON-RPC 2.0 消息编解码（MCP 协议走 JSON-RPC，省略 @Serializable 类，直接用 JsonObject 构建/解析）。 */
internal object McpJsonRpc {
    const val PROTOCOL_VERSION = "2025-03-26"

    fun request(id: Long, method: String, params: JsonObject? = null): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("method", method)
        params?.let { put("params", it) }
    }

    fun notification(method: String, params: JsonObject? = null): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("method", method)
        params?.let { put("params", it) }
    }

    /** 从响应对象取 result；含 error 则抛 [McpException]；无 result 回退 [JsonNull]。 */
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