package com.mine.minechat.core.agent

import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.TokenUsage
import com.mine.minechat.core.model.session.SessionEventTypes
import com.mine.minechat.core.session.SessionRecorder

/** 测试装具：只记事件类型序列与终局原因（自 `AgentLoopTest` 拆出，守单 .kt 300 硬门）。 */
internal class RecordingRecorder : SessionRecorder {

    val types = mutableListOf<String>()
    var turnEndReason: String? = null

    fun count(type: String): Int = types.count { it == type }

    override fun turnStart(sessionId: String, assistantId: String, modelWireId: String) {
        types += SessionEventTypes.TURN_START
    }

    override fun stepStart(sessionId: String, step: Int) {
        types += SessionEventTypes.STEP_START
    }

    override fun promptAssembled(
        sessionId: String,
        step: Int,
        modelWireId: String,
        messages: List<PromptMessage>,
    ) {
        types += SessionEventTypes.PROMPT_ASSEMBLED
    }

    override fun assistantMessage(sessionId: String, step: Int, text: String, toolCallIds: List<String>) {
        types += SessionEventTypes.ASSISTANT_MESSAGE
    }

    override fun toolCall(sessionId: String, step: Int, callId: String, name: String, arguments: String) {
        types += SessionEventTypes.TOOL_CALL
    }

    override fun toolResult(sessionId: String, step: Int, callId: String, isError: Boolean, text: String) {
        types += SessionEventTypes.TOOL_RESULT
    }

    override fun stepEnd(sessionId: String, step: Int, usage: TokenUsage?) {
        types += SessionEventTypes.STEP_END
    }

    override fun turnEnd(sessionId: String, reason: String, messageId: String?) {
        types += SessionEventTypes.TURN_END
        turnEndReason = reason
    }
}