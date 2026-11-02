package com.mine.minechat.core.session

import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.model.session.SessionEventDraft
import com.mine.minechat.core.model.session.SessionEventTypes
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * 会话记录器：把生成过程翻译成事件（`core:session` 的**唯一业务入口**）。
 *
 * 为什么要有这一层：埋点若散在 `ChatGenerationRunner` 里，事件格式会随写随变，
 * 半年后没人说得清 `payload` 里到底有什么。集中在这里 ⇒ **事件表 = 这个文件**，
 * 与方案 §2 一一对应，改格式先改这里再改方案。
 *
 * 契约：实现**绝不抛**（底层 sink 已是吞异常语义，这里再包一层兜底）。
 */
interface SessionRecorder {

    fun turnStart(sessionId: String, assistantId: String, modelWireId: String)

    fun stepStart(sessionId: String, step: Int)

    /** 每次请求前调用：把**当次实际发送**的消息编码成快照（M0 的重放真相）。 */
    fun promptAssembled(sessionId: String, step: Int, modelWireId: String, messages: List<PromptMessage>)

    fun assistantMessage(sessionId: String, step: Int, text: String, toolCallIds: List<String>)

    fun toolCall(sessionId: String, step: Int, callId: String, name: String, arguments: String)

    fun toolResult(sessionId: String, step: Int, callId: String, isError: Boolean, text: String)

    fun stepEnd(sessionId: String, step: Int, usage: TokenUsage?)

    /** 三条出口（完成 / 中断 / 失败）都必须调——漏一条就会在重放里出现「无终局的回合」。 */
    fun turnEnd(sessionId: String, reason: String, messageId: String?)

    /**
     * 通用事件口（#65 M2）：信封 type 自由（如 `node/start` / `node/end` / `node/output`），
     * 默认 no-op——既有实现与测试零改动；[JsonlSessionRecorder] 覆写走同一 emit 通道。
     */
    fun custom(sessionId: String, type: String, payload: kotlinx.serialization.json.JsonObject) {}

    /** 未装配日志时的空实现（默认；测试与旧装配零改动）。 */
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

/** [SessionRecorder] 的默认实现：编码事件 → 快照落盘 → 入队。 */
class JsonlSessionRecorder(
    private val sink: com.mine.minechat.core.domain.session.SessionLogSink,
    private val snapshots: PromptSnapshotStore,
) : SessionRecorder {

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
        // P1-1：只算 hash（CPU），文件写丢后台——这条回调跑在 AgentLoop 的主线程上，
        // 快照是纯附加物（读不到 = 当无快照），不该拿磁盘 IO 卡发送那一帧。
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
            // 小结果直存，大结果只存摘要（完整内容已在 tool part 落库；日志不重复存放大文本）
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

    /** #65 M2：通用事件口（node/start·end·output 等）——走同一 emit 通道，信封语义不变。 */
    override fun custom(sessionId: String, type: String, payload: JsonObject) = emit(sessionId, type, payload)

    private fun emit(sessionId: String, type: String, payload: JsonObject) {
        runCatching { sink.append(SessionEventDraft(sessionId, type, payload)) }
    }

    private companion object {
        const val INLINE_MAX = 2_000
    }
}