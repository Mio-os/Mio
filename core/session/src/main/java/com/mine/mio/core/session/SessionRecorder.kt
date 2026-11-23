package com.mine.mio.core.session

import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.session.SessionEventDraft
import com.mine.mio.core.model.session.SessionEventTypes
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

// 会话记录器：把生成过程翻译成事件（core:session 的唯一业务入口，事件格式集中在此定义）；实现绝不抛。
interface SessionRecorder {

    fun snapshot(messages: List<PromptMessage>): String? = null
    fun scoped(session: String, fields: () -> JsonObject): SessionRecorder = this

    fun turnStart(sessionId: String, assistantId: String, modelWireId: String)

    fun stepStart(sessionId: String, step: Int)

    // 每次请求前调用：把当次实际发送的消息编码成快照（重放真相）
    fun promptAssembled(sessionId: String, step: Int, modelWireId: String, messages: List<PromptMessage>)

    fun assistantMessage(sessionId: String, step: Int, text: String, toolCallIds: List<String>)

    fun toolCall(sessionId: String, step: Int, callId: String, name: String, arguments: String)

    fun toolResult(sessionId: String, step: Int, callId: String, isError: Boolean, text: String)

    fun stepEnd(sessionId: String, step: Int, usage: TokenUsage?)

    // 三条出口（完成/中断/失败）都必须调，否则重放里出现无终局的回合
    fun turnEnd(sessionId: String, reason: String, messageId: String?)

    // 通用事件口：type 自由（如 node/start 等），默认 no-op
    fun custom(sessionId: String, type: String, payload: kotlinx.serialization.json.JsonObject) {}

    // 硬连接清理：删会话时移除对应事件日志。
    fun deleteSession(sessionId: String) {}

    // 未装配日志时的空实现（默认）
    object Noop : SessionRecorder {
        override fun turnStart(sessionId: String, assistantId: String, modelWireId: String) = Unit
        override fun stepStart(sessionId: String, step: Int) = Unit
        override fun promptAssembled(
            sessionId: String,
            step: Int,
            modelWireId: String,
            messages: List<PromptMessage>,
        ) = Unit
        override fun assistantMessage(sessionId: String, step: Int, text: String, toolCallIds: List<String>) = Unit
        override fun toolCall(sessionId: String, step: Int, callId: String, name: String, arguments: String) = Unit
        override fun toolResult(sessionId: String, step: Int, callId: String, isError: Boolean, text: String) = Unit
        override fun stepEnd(sessionId: String, step: Int, usage: TokenUsage?) = Unit
        override fun turnEnd(sessionId: String, reason: String, messageId: String?) = Unit
    }
}

// SessionRecorder 的默认实现：编码事件 → 快照落盘 → 入队
class JsonlSessionRecorder(
    private val sink: com.mine.mio.core.domain.session.SessionLogSink,
    private val snapshots: PromptSnapshotStore,
    private val ownerSession: String? = null,
    private val fields: () -> JsonObject = { JsonObject(emptyMap()) },
) : SessionRecorder {
    override fun snapshot(messages: List<PromptMessage>): String? = runCatching {
        val text = PromptCodec.encode(messages)
        snapshots.prepare(text).also { snapshots.writeAsync(text, it) }.hash
    }.getOrNull()

    override fun scoped(session: String, fields: () -> JsonObject) = JsonlSessionRecorder(sink, snapshots, session, fields)

    override fun deleteSession(sessionId: String) = sink.deleteSession(sessionId)


    override fun turnStart(sessionId: String, assistantId: String, modelWireId: String) = emit(
        sessionId,
        SessionEventTypes.TURN_START,
        buildJsonObject {
            put("assistantId", assistantId)
            put("modelWireId", modelWireId)
        },
    )

    override fun stepStart(sessionId: String, step: Int) = emit(
        sessionId,
        SessionEventTypes.STEP_START,
        buildJsonObject { put("step", step) },
    )

    override fun promptAssembled(
        sessionId: String,
        step: Int,
        modelWireId: String,
        messages: List<PromptMessage>,
    ) {
        val text = runCatching { PromptCodec.encode(messages) }.getOrNull() ?: return
        // 快照只算 hash，文件写丢后台：此回调在 AgentLoop 主线程，不能拿磁盘 IO 卡发送
        val snap = snapshots.prepare(text)
        snapshots.writeAsync(text, snap)
        emit(
            sessionId,
            SessionEventTypes.PROMPT_ASSEMBLED,
            buildJsonObject {
                put("step", step)
                put("hash", snap.hash)
                put("bytes", snap.bytes)
                put("gzip", snap.gzip)
                put("messageCount", messages.size)
                put("modelWireId", modelWireId)
            },
        )
    }

    override fun assistantMessage(
        sessionId: String,
        step: Int,
        text: String,
        toolCallIds: List<String>,
    ) = emit(
        sessionId,
        SessionEventTypes.ASSISTANT_MESSAGE,
        buildJsonObject {
            put("step", step)
            put("text", text)
            putJsonArray("toolCallIds") { toolCallIds.forEach { add(it) } }
        },
    )

    override fun toolCall(
        sessionId: String,
        step: Int,
        callId: String,
        name: String,
        arguments: String,
    ) = emit(
        sessionId,
        SessionEventTypes.TOOL_CALL,
        buildJsonObject {
            put("step", step)
            put("callId", callId)
            put("name", name)
            put("arguments", arguments)
        },
    )

    override fun toolResult(
        sessionId: String,
        step: Int,
        callId: String,
        isError: Boolean,
        text: String,
    ) = emit(
        sessionId,
        SessionEventTypes.TOOL_RESULT,
        buildJsonObject {
            put("step", step)
            put("callId", callId)
            put("isError", isError)
            put("bytes", text.length)
            // 小结果直存，大结果只留摘要（完整内容已在 tool part 落库）
            put("text", text.takeIf { it.length <= INLINE_MAX } ?: "")
            put("truncated", text.length > INLINE_MAX)
        },
    )

    override fun stepEnd(sessionId: String, step: Int, usage: TokenUsage?) = emit(
        sessionId,
        SessionEventTypes.STEP_END,
        buildJsonObject {
            put("step", step)
            put("promptTokens", usage?.promptTokens)
            put("completionTokens", usage?.completionTokens)
        },
    )

    override fun turnEnd(sessionId: String, reason: String, messageId: String?) = emit(
        sessionId,
        SessionEventTypes.TURN_END,
        buildJsonObject {
            put("reason", reason)
            put("messageId", messageId)
        },
    )

    // 通用事件口（node/start·end·output 等），走同一 emit 通道
    override fun custom(sessionId: String, type: String, payload: JsonObject) = emit(sessionId, type, payload)

    private fun emit(sessionId: String, type: String, payload: JsonObject) {
        runCatching {
            val draft = SessionEventDraft(sessionId, type, JsonObject(fields() + payload))
            sink.append(draft)
            if (ownerSession != null && ownerSession != sessionId) sink.append(draft.copy(sessionId = ownerSession))
        }
    }

    private companion object {
        const val INLINE_MAX = 2_000
    }
}