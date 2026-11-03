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
 * 所有 caller（ChatSendCoordinator / ChatProgrammaticTurns）做完各自的预处理后调这里；
 * persist→writer.persistReply 只有这一份。
 *
 * 流式渲染（onDelta→updateParts）已退役（P6-C）：投影层（KernelEventProjection）订阅
 * kernel.events 的 PartsSnapshot 驱动 writer，不依赖 caller 设置回调。
 * onFirstToken/onRoundAwaiting 保留（低频生命周期事件，spinner 精确开关）。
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
    /** P8 订阅：每步现读整个会话行——中途改模型/注入模式/采样/工具下一步立刻生效；null = 冻结模式。 */
    sessionRefresher: (suspend () -> com.mine.minechat.core.model.ChatSession?)? = null,
) {
    var persisted = false
    withContext(AgentSessionContext(sessionId, replyId)) {
        generate(
            assistant = assistant,
            sessionConfig = sessionConfig,
            history = history,
            userInput = userInput,
            // P6：轮相位事实经 listener 报内核（KernelLive）——这里不再写 writer 状态账
            onFirstToken = { },
            onRoundAwaiting = { },
            persist = { p, usedModelId, usage, lastUsage, stats, startedAt, finishedAt ->
                if (!persisted) {
                    persisted = true
                    writer.persistReply(replyId, sessionId, userId, p, usedModelId, usage, lastUsage, stats, startedAt, finishedAt)
                }
            },
            // P6-C：流式渲染走投影层（kernel.events → KernelEventProjection → writer），回调退役
            onDelta = { },
            listener = listener,
            scope = scope,
            sessionModelId = modelId,
            sessionRefresher = sessionRefresher,
        )
    }
    listener.onResult(replyId)
}
