package com.mine.mio.core.websandbox

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// 沙箱通用桥协议：WebView 页面 ⇄ 宿主的 reqId 配对 JSON 消息面（调用天然异步，页面按 reqId 配对收回执）。
// 纯 JVM 零 Android；编解码永不抛（坏 JSON → malformed 错误回执形状）。
object SandboxBridgeProtocol {

    const val KIND_CALL = "bridge-call"
    const val KIND_REPLY = "bridge-reply"

    enum class ErrorCode(val wire: String) {
        MALFORMED("malformed"),
        UNKNOWN_COMMAND("unknown-command"),
        BAD_ARGS("bad-args"),
        SCOPE_UNSUPPORTED("scope-unsupported"),
        NOT_MOUNTED("bridge-not-mounted"),
        WRITE_PINNED("write-target-pinned"),
        ENGINE_REJECTED("engine-rejected"),
        INTERNAL("internal"),
    }

    data class BridgeCall(
        val reqId: String,
        val cmd: String,
        val args: JsonObject,
    )

    fun decodeCall(text: String): BridgeCall? {
        val root = runCatching { Json.parseToJsonElement(text) }.getOrNull() ?: return null
        if (root !is JsonObject) return null
        if (root["kind"]?.jsonPrimitiveOrNull?.content != KIND_CALL) return null
        val reqId = root["reqId"]?.jsonPrimitiveOrNull?.content ?: return null
        val cmd = root["cmd"]?.jsonPrimitiveOrNull?.content ?: return null
        val args = root["args"] as? JsonObject ?: JsonObject(emptyMap())
        return BridgeCall(reqId = reqId, cmd = cmd, args = args)
    }

    fun encodeReplyOk(reqId: String, result: JsonElement): String {
        val obj = JsonObject(
            buildMap {
                put("kind", JsonPrimitive(KIND_REPLY))
                put("reqId", JsonPrimitive(reqId))
                put("ok", JsonPrimitive(true))
                put("result", result)
            },
        )
        return Json.encodeToString(JsonElement.serializer(), obj)
    }

    fun encodeReplyError(reqId: String, code: ErrorCode, reason: String): String {
        val obj = JsonObject(
            buildMap {
                put("kind", JsonPrimitive(KIND_REPLY))
                put("reqId", JsonPrimitive(reqId))
                put("ok", JsonPrimitive(false))
                put("code", JsonPrimitive(code.wire))
                put("error", JsonPrimitive(reason))
            },
        )
        return Json.encodeToString(JsonElement.serializer(), obj)
    }

    fun peekReqId(text: String): String =
        REQ_ID_IN_TEXT.find(text)?.groupValues?.get(1) ?: ""

    private val REQ_ID_IN_TEXT = Regex(""""reqId"\s*:\s*"([^"]*)"""")
}

private val JsonElement.jsonPrimitiveOrNull: JsonPrimitive?
    get() = this as? JsonPrimitive
