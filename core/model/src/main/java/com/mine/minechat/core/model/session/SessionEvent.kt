package com.mine.minechat.core.model.session

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * 会话事件日志的一条记录（已落盘形态）。
 *
 * **信封式设计（type + JsonObject payload，不做强类型多态）**：日志要能跨版本读——
 * 旧日志被新代码读、新字段被旧代码忽略。强类型 sealed 层级会让「新增一个事件类型」
 * 变成「读取端可能崩」，这与「历史不可变」的日志契约冲突。
 *
 * @param seq 会话内单调递增（滚动不重置），读取端据此判空洞/重排
 * @param ts 毫秒时间戳（产生时刻，非落盘时刻）
 * @param type 事件类型，取值见 [SessionEventTypes]
 */
@Serializable
data class SessionEvent(
    val seq: Long,
    val ts: Long,
    val sessionId: String,
    val type: String,
    val payload: JsonObject = JsonObject(emptyMap()),
)

/**
 * 待落盘的事件（调用方产出，`seq`/`ts` 由写者补）。
 *
 * 分离出 Draft 的原因：seq 必须由**单写者**分配才能保证「行序 = 事实序」；
 * 调用方并发产生事件时不允许自带序号。
 */
@Serializable
data class SessionEventDraft(
    val sessionId: String,
    val type: String,
    val payload: JsonObject = JsonObject(emptyMap()),
)

/**
 * 事件类型常量（M0 最小集）。
 *
 * 命名沿用 DSH 的「域/动作」形式：`turn/` `step/` `tool/` 三组是时序骨架，
 * `prompt/assembled` 是「模型可见即已记录」的落点（M0 的重放真相）。
 */
object SessionEventTypes {
    const val TURN_START = "turn/start"
    const val TURN_END = "turn/end"
    const val STEP_START = "step/start"
    const val STEP_END = "step/end"
    const val PROMPT_ASSEMBLED = "prompt/assembled"
    const val ASSISTANT_MESSAGE = "assistant/message"
    const val TOOL_CALL = "tool/call"
    const val TOOL_RESULT = "tool/result"

    // #65 流程编排 M1：节点级事件（信封式加 type，旧日志读端忽略未知——重放/审计通道）
    const val NODE_START = "node/start"
    const val NODE_END = "node/end"
    const val NODE_OUTPUT = "node/output"
}

/** `turn/end` 的终局原因：三条出口都要发，漏一条就会在重放里出现「无终局的回合」。 */
object TurnEndReason {
    const val COMPLETED = "completed"
    const val ABORTED = "aborted"
    const val FAILED = "failed"
}