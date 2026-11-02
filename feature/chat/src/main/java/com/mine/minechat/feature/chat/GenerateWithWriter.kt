package com.mine.minechat.feature.chat

import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.agent.runtime.GenerationScope
import com.mine.minechat.core.domain.tool.AgentSessionContext
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.SessionConfig
import kotlinx.coroutines.withContext

/**
 * P6 投影：**唯一的生成+落库调用**——UI 路径与程序化路径共用。
 *
 * 所有 caller（ChatSendCoordinator / ChatProgrammaticTurns / HeadlessTurnRunner）
 * 做完各自的预处理后调这里；回调接线（onDelta→writer.updateParts、persist→writer.persistReply）只有这一份。
 *
 * 不做：register/remove（caller 各管生命周期）、错误处理（caller 各自 catch）、appendUser/reload（caller 各自预处理）。
 */
internal suspend fun ChatGenerationRunner.generateWithWriter(
    writer: ChatTimelineWriter,
    replyId: String,
    sessionId: String,
    userId: String,
    assistant: Assistant,
    sessionConfig: SessionConfig?,
    history: List<ChatMessage>,
    userInput: List<ChatMessagePart>,
    modelId: String?,
    listener: AgentLoopListener,
    scope: GenerationScope? = null,
) {
    var persisted = false
    withContext(AgentSessionContext(sessionId, replyId)) {
        generate(
            assistant = assistant,
            sessionConfig = sessionConfig,
            history = history,
            userInput = userInput,
            onFirstToken = { writer.markFirstToken(replyId) },
            onRoundAwaiting = { writer.markRoundAwaiting(replyId) },
            persist = { p, usedModelId, usage, lastUsage, stats, startedAt, finishedAt ->
                if (!persisted) {
                    persisted = true
                    writer.persistReply(replyId, sessionId, userId, p, usedModelId, usage, lastUsage, stats, startedAt, finishedAt)
                }
            },
            onDelta = { p -> writer.updateParts(replyId, p) },
            listener = listener,
            scope = scope,
            sessionModelId = modelId,
        )
    }
    listener.onResult(replyId)
}
