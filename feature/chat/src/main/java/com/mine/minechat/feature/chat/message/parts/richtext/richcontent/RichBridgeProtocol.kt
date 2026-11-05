package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

// 富内容通用桥协议：WebView 页面 ⇄ 宿主的 reqId 配对 JSON 消息面（调用天然异步，面板按 reqId 配对收回执）。
// 纯 JVM 零 Android；编解码永不抛（坏 JSON → malformed 错误回执形状）。
internal object RichBridgeProtocol {

    const val KIND_CALL = "bridge-call"
    const val KIND_REPLY = "bridge-reply"

    // 错误码（面板可按 code 分支；文案中文可读，error 字段携带）。
    enum class ErrorCode(val wire: String) {
        MALFORMED("malformed"),
        UNKNOWN_COMMAND("unknown-command"),
        BAD_ARGS("bad-args"),
        // 命令在白名单里但 MineChat 没有对应变量域。
        SCOPE_UNSUPPORTED("scope-unsupported"),
        // 桥未挂载/会话上下文缺失（快照期不挂桥）。
        NOT_MOUNTED("bridge-not-mounted"),
        // 写目标被钉死在面板所属消息（防串楼层）。
        WRITE_PINNED("write-target-pinned"),
        // 引擎拒绝（rejections 附带）。
        ENGINE_REJECTED("engine-rejected"),
        // 未归类的意外异常（桥的兜底档）。
        INTERNAL("internal"),
    }

    // 页面→宿主的一次调用（kind/cmd 已校验；args 原样透传给命令处理器）。
    internal data class BridgeCall(
        val reqId: String,
        val cmd: String,
        val args: JsonObject,
    )

    // 解码页面消息：坏 JSON / 非 call / 缺 reqId 或 cmd 返 null（调用方回 malformed）。
    fun decodeCall(text: String): BridgeCall? {
        val root = runCatching { Json.parseToJsonElement(text) }.getOrNull() ?: return null
        if (root !is JsonObject) return null
        if (root["kind"]?.jsonPrimitiveOrNull?.content != KIND_CALL) return null
        val reqId = root["reqId"]?.jsonPrimitiveOrNull?.content ?: return null
        val cmd = root["cmd"]?.jsonPrimitiveOrNull?.content ?: return null
        val args = root["args"] as? JsonObject ?: JsonObject(emptyMap())
        return BridgeCall(reqId = reqId, cmd = cmd, args = args)
    }

    // 回执（成功）。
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

    // 回执（失败，code + 可读中文 reason）。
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

    // malformed 回执的 reqId 兜底：JSON 解析不了时正则抠；抠不出 = 空串（面板可据此弃包）。
    fun peekReqId(text: String): String =
        REQ_ID_IN_TEXT.find(text)?.groupValues?.get(1) ?: ""
    private val REQ_ID_IN_TEXT = Regex(""""reqId"\s*:\s*"([^"]*)"""")
}

private val JsonElement.jsonPrimitiveOrNull: JsonPrimitive?
    get() = this as? JsonPrimitive
