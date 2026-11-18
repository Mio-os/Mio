package com.mine.minechat.core.agent.orchestrate

import com.mine.minechat.core.agent.AgentLoopListener
import com.mine.minechat.core.agent.PendingInput
import com.mine.minechat.core.agent.runtime.GenerationScope
import com.mine.minechat.core.domain.session.TurnPresenter
import com.mine.minechat.core.domain.tool.TurnIdentity
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.SessionConfig

// 唯一的生成+落库调用（UI 路径与程序化路径共用）：persist→presenter.persistReply 只有这一份；
// 流式渲染走投影层驱动表现层，onFirstToken/onRoundAwaiting 保留（低频生命周期事件）；
// register/错误处理/appendUser 由 caller 各自管。（T9.3 自 feature:chat GenerateWithWriter 随迁，
// writer → TurnPresenter 端口化；表现层实现 = feature:chat ChatTimelineWriter。）
// 身份即数据：identity 由调用方从 TurnRequest 构造显式传入，随生成链下传到每个工具调用。
// 插话轮内注入：landSteer 由 caller 注入（落 user 行 + 登记新段在飞态）；锚随段切换，persist 恒读当前段锚。
suspend fun ChatGenerationRunner.generateWithPresenter(
    identity: TurnIdentity,
    presenter: TurnPresenter,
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
    // 每步现读整个会话行——中途改模型/注入模式/工具下一步立刻生效；null = 冻结模式。
    sessionRefresher: (suspend () -> com.mine.minechat.core.model.ChatSession?)? = null,
    // 每步现读助手行——改角色卡/背景/备用开场白下一个请求即生效；null = 本 RUN 冻结。
    assistantRefresher: (suspend () -> Assistant?)? = null,
    // 步边界插话落地器（caller 注入，闭包自带依赖）；null = 不支持轮内注入（回退收段语义）。
    landSteer: (suspend (List<PendingInput>) -> Pair<String, String>)? = null,
    receiptMessages: List<com.mine.minechat.core.model.PromptMessage> = emptyList(),
) {
    var persisted = false
    // 当前段锚（插话段切换时换）：助手行 id + parent = 末条插话 user 行
    var segReplyId = replyId
    var segParentId = userId
    generate(
        identity = identity,
        assistant = assistant,
        sessionConfig = sessionConfig,
        history = history,
        userInput = userInput,
        receiptMessages = receiptMessages,
        // 轮相位事实经 listener 报内核（KernelLive）
        onFirstToken = { },
        onRoundAwaiting = { },
        persist = { p, usedModelId, usage, lastUsage, stats, startedAt, finishedAt ->
            if (!persisted) {
                persisted = true
                presenter.persistReply(segReplyId, sessionId, segParentId, p, usedModelId, usage, lastUsage, stats, startedAt, finishedAt)
            }
        },
        // 流式渲染走投影层（kernel.events → 表现层投影）
        onDelta = { },
        listener = listener,
        scope = scope,
        sessionModelId = modelId,
        sessionRefresher = sessionRefresher,
        assistantRefresher = assistantRefresher,
        onSteerClaimed = landSteer?.let { lander ->
            { steers ->
                if (identity.runtimeConfig != null) null else {
                val (nextReply, nextParent) = lander(steers)
                // 新段重新武装落库门 + 换锚（段 1 已由 finishSegment 落库并摘除旧在飞态）
                persisted = false
                segReplyId = nextReply
                listener.onReplyAnchor(nextReply)
                segParentId = nextParent
                val context = steers.last().context.let { it.copy(authority = it.authority?.copy(
                    ownerSessionId = identity.context.authority?.ownerSessionId ?: identity.sessionId)) }
                identity.copy(replyId = nextReply, userMessageId = nextParent, context = context,
                    runSource = steers.last().source)
                }
            }
        },
    )
    // 终局产物 = 末段助手行 id（插话分段后非原 replyId）
    if (persisted) listener.onResult(segReplyId)
    else listener.onTurnFailed("模型未返回可保存的回复")
}
