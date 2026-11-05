package com.mine.minechat.feature.chat

import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.agent.runtime.GenerationScope
import com.mine.minechat.core.domain.tool.AgentSessionContext
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.SessionConfig
import kotlinx.coroutines.withContext

// 唯一的生成+落库调用（UI 路径与程序化路径共用）：persist→writer.persistReply 只有这一份；
// 流式渲染走投影层驱动 writer，onFirstToken/onRoundAwaiting 保留（低频生命周期事件）；register/错误处理/appendUser 由 caller 各自管。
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
    // 每步现读整个会话行——中途改模型/注入模式/采样/工具下一步立刻生效；null = 冻结模式。
    sessionRefresher: (suspend () -> com.mine.minechat.core.model.ChatSession?)? = null,
) {
    var persisted = false
    withContext(AgentSessionContext(sessionId, replyId)) {
        generate(
            assistant = assistant,
            sessionConfig = sessionConfig,
            history = history,
            userInput = userInput,
            // 轮相位事实经 listener 报内核（KernelLive）
            onFirstToken = { },
            onRoundAwaiting = { },
            persist = { p, usedModelId, usage, lastUsage, stats, startedAt, finishedAt ->
                if (!persisted) {
                    persisted = true
                    writer.persistReply(replyId, sessionId, userId, p, usedModelId, usage, lastUsage, stats, startedAt, finishedAt)
                }
            },
            // 流式渲染走投影层（kernel.events → KernelEventProjection → writer）
            onDelta = { },
            listener = listener,
            scope = scope,
            sessionModelId = modelId,
            sessionRefresher = sessionRefresher,
        )
    }
    listener.onResult(replyId)
}
