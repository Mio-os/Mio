package com.mine.mio.core.agent.orchestrate

import com.mine.mio.core.agent.AgentLoopListener
import com.mine.mio.core.agent.PendingInput
import com.mine.mio.core.agent.PendingKind
import com.mine.mio.core.agent.inboxRowId
import com.mine.mio.core.agent.steerContext
import com.mine.mio.core.agent.runtime.GenerationScope
import com.mine.mio.core.domain.automation.CompletedReplySource
import com.mine.mio.core.domain.session.TurnPresenter
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.withContext
import com.mine.mio.core.domain.tool.TurnIdentity
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.SessionConfig

// 唯一的生成+落库调用（UI 路径与程序化路径共用）：persist→presenter.persistReply 只有这一份；
// 流式渲染走投影层驱动表现层，onFirstToken/onRoundAwaiting 保留（低频生命周期事件）；
// register/错误处理/appendUser 由 caller 各自管。（T9.3 自 feature:chat GenerateWithWriter 随迁，
// writer → TurnPresenter 端口化；表现层实现 = feature:chat ChatTimelineWriter。）
// 身份即数据：identity 由调用方从 TurnRequest 构造显式传入，随生成链下传到每个工具调用。
// 步边界插话和回执落地后切换回复锚；只有人工插话会换当前段的执行身份。
suspend fun ChatGenerationRunner.generateWithPresenter(
    identity: TurnIdentity,
    presenter: TurnPresenter,
    replyId: String,
    sessionId: String,
    assistant: Assistant,
    sessionConfig: SessionConfig?,
    history: List<ChatMessage>,
    userInput: List<ChatMessagePart>,
    modelId: String?,
    listener: AgentLoopListener,
    scope: GenerationScope? = null,
    // 每步现读整个会话行——中途改模型/注入模式/工具下一步立刻生效；null = 冻结模式。
    sessionRefresher: (suspend () -> com.mine.mio.core.model.ChatSession?)? = null,
    // 每步现读助手行——改角色卡/背景/备用开场白下一个请求即生效；null = 本 RUN 冻结。
    assistantRefresher: (suspend () -> Assistant?)? = null,
    landInputs: (suspend (List<PendingInput>) -> String)? = null,
    receiptMessages: List<com.mine.mio.core.model.PromptMessage> = emptyList(),
    sessionReminders: List<com.mine.mio.core.model.PromptMessage> = emptyList(),
    resumed: Boolean = false,
    regenerateTargetId: String? = null,
    allowSteer: Boolean = true,
    isMainSession: Boolean = true,
    maxSteps: Int? = ChatGenerationRunner.DEFAULT_MAIN_MAX_STEPS,
) {
    var persisted = false
    var segReplyId = replyId
    generate(
        identity = identity,
        assistant = assistant,
        sessionConfig = sessionConfig,
        history = history,
        userInput = userInput,
        receiptMessages = receiptMessages,
        sessionReminders = sessionReminders,
        resumed = resumed,
        allowSteer = allowSteer,
        isMainSession = isMainSession,
        maxSteps = maxSteps,
        // 轮相位事实经 listener 报内核（KernelLive）
        onFirstToken = { },
        onRoundAwaiting = { },
        persist = { p, usedModelId, usage, lastUsage, stats, startedAt, finishedAt ->
            if (!persisted) {
                val reply = segReplyId
                val save = suspend {
                    if (regenerateTargetId != null && reply == replyId) {
                        presenter.persistRegenerate(reply, sessionId, regenerateTargetId, p, usedModelId, usage,
                            lastUsage, stats, startedAt, finishedAt)
                    } else {
                        presenter.persistReply(reply, sessionId, p, usedModelId, usage,
                            lastUsage, stats, startedAt, finishedAt)
                    }
                }
                val completed = coroutineContext[CompletedReplySource]
                if (completed == null) save()
                else listener.stageFinalReply(reply) { withContext(completed) { save() } }
                persisted = true
            }
        },
        onCheckpoint = { p, appendFrom, usedModelId, usage, lastUsage, stats, startedAt ->
            if (!persisted) {
                val regenTarget = regenerateTargetId?.takeIf { segReplyId == replyId }
                presenter.persistCheckpoint(
                    segReplyId, sessionId, p, usedModelId, usage,
                    lastUsage, stats, startedAt,
                    appendFromIndex = appendFrom,
                    regenerateTargetId = regenTarget,
                )
            }
        },
        // 流式渲染走投影层（kernel.events → 表现层投影），传空哨兵免逐 token 物化全量快照
        onDelta = com.mine.mio.core.agent.runtime.NoopPartsDelta,
        listener = listener,
        scope = scope,
        sessionModelId = modelId,
        sessionRefresher = sessionRefresher,
        assistantRefresher = assistantRefresher,
        onStepInputs = landInputs?.let { lander ->
            { current, inputs ->
                val steer = inputs.lastOrNull { it.kind == PendingKind.STEER }
                val nextReply = lander(inputs)
                persisted = false
                segReplyId = nextReply
                listener.onReplyAnchor(nextReply)
                if (steer == null) current.copy(replyId = nextReply) else {
                    current.copy(replyId = nextReply, userMessageId = inboxRowId(steer.id),
                        context = steer.steerContext(current), runSource = steer.source)
                }
            }
        },
    )
    if (!persisted) listener.onTurnFailed("模型未返回可保存的回复")
}
