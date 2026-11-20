package com.mine.minechat.core.model.session

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

// 会话事件日志的一条记录（已落盘形态）：信封式 type + payload（跨版本可读）；seq 会话内单调递增
@Serializable
data class SessionEvent(
    val seq: Long,
    val ts: Long,
    val sessionId: String,
    val type: String,
    val payload: JsonObject = JsonObject(emptyMap()),
)

// 发生时记录墙钟，单写者分配持久化序号。
@Serializable
data class SessionEventDraft(
    val sessionId: String,
    val type: String,
    val payload: JsonObject = JsonObject(emptyMap()),
    val occurredAt: Long = System.currentTimeMillis(),
)

// 事件类型常量（命名沿用 DSH 的「域/动作」形式）
object SessionEventTypes {
    const val TURN_START = "turn/start"
    const val TURN_END = "turn/end"
    const val STEP_START = "step/start"
    const val STEP_END = "step/end"
    const val PROMPT_ASSEMBLED = "prompt/assembled"
    const val ASSISTANT_MESSAGE = "assistant/message"
    const val TOOL_CALL = "tool/call"
    const val TOOL_RESULT = "tool/result"

    // 流程编排节点级事件（重放/审计通道；旧日志读端忽略未知 type）
    const val NODE_START = "node/start"
    const val NODE_END = "node/end"
    const val NODE_OUTPUT = "node/output"
}

// turn/end 的终局原因：三条出口都要发，漏一条重放里就会出现「无终局的回合」
object TurnEndReason {
    const val COMPLETED = "completed"
    const val ABORTED = "aborted"
    const val FAILED = "failed"
}
