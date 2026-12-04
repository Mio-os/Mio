package com.mine.mio.core.agent

// 循环生命周期上报口：回合/步边界事实 → 消费者（生产 = core:kernel）。
// 纪律：实现方必须非阻塞、不抛；只上报时序事实，不做业务（落库/UI 归端口）。
interface AgentLoopListener {
    val executionId: String? get() = null

    // 回合开始。
    fun onTurnStart(turn: Int) {}

    // 一步开始（step 从 1 起，单调）。
    fun onStepStart(turn: Int, step: Int) {}

    // 一步结束（模型响应 + 工具批都已落定）。
    fun onStepEnd(turn: Int, step: Int) {}

    // 本步发起了工具批（count = 调用数），收口判定前上报。
    fun onTools(turn: Int, step: Int, count: Int) {}

    // 回合正常收口（取消/失败不进这里）。
    fun onCompleted(result: AgentRunResult) {}

    // 终局产物：助手消息的 DB id（调用方据此查库取内容）。
    fun onResult(messageId: String?) {}

    // 执行体提交最终回复的写入，内核在运行收口时与终态同事务提交。
    suspend fun stageFinalReply(messageId: String, write: suspend () -> Unit) {
        write()
        onResult(messageId)
    }

    // 成功或失败已确定，由内核在持久化收尾后交付。
    suspend fun afterTerminal(action: suspend (AgentStatus) -> Unit) = action(AgentStatus.COMPLETED)

    fun onReplyAnchor(replyId: String) {}

    // ---- 流式事件（内核转发到 Flow<KernelEvent>） ----

    // 流式文本增量。
    fun onTextDelta(text: String) {}

    // 一批完整正文或已完成的工具成品；独立于累积快照和整轮终态。
    fun onOutputReady(text: String = "", artifacts: List<com.mine.mio.core.model.RunOutputArtifact> = emptyList()) {}

    // 流式思考增量。
    fun onThinkingDelta(text: String) {}

    // 工具调用开始。
    fun onToolCallStart(name: String, arguments: String) {}

    // 工具调用返回。
    fun onToolCallResult(name: String, isError: Boolean, result: String) {}

    // 完整 parts 快照（投影层据此渲染流式内容）。
    fun onPartsSnapshot(parts: List<com.mine.mio.core.model.ChatMessagePart>) {}

    // 原生流式增量（O(delta) 零整串拷贝）：支持增量的监听器（如 RunProgress）置 true，热路径直推 PartDelta。
    val supportsPartDeltas: Boolean get() = false
    fun onPartDeltas(deltas: List<com.mine.mio.core.model.PartDelta>) {}

    // 流式期实时统计快照（req 数 / token 估算 / 活体耗时）：表盘实时跳动的事实源，不落库。
    fun onLiveStats(usage: com.mine.mio.core.model.TokenUsage, stats: com.mine.mio.core.model.GenerationStats) {}

    // 失败上报（caller 的 catch 调这里；内核转发 TurnFailed 事件）。
    fun onTurnFailed(message: String) {}

    fun onRunSkipped(code: String, message: String) = onTurnFailed(message)

    // 回合中断终局上报（AgentLoop 的 CancellationException 出口调这里；内核转发 TurnEnded(aborted)）。
    fun onTurnAborted() {}

    // 流程节点开始（内核转发 NodeStarted——进度投影消费）。
    fun onNodeStarted(name: String) {}

    // 流程节点收口（内核转发 NodeEnded）。
    fun onNodeEnded(name: String) {}

    // 可插拔钩子/阶段活动开始与结束（如插件前置/后置步骤或回合自动化正在执行）。
    fun onActivityStarted(hookId: String, stage: String, label: String) {}

    fun onActivityEnded(hookId: String, stage: String) {}

    // 钩子单次执行审计事实（P0-3：同时落 session-log 并经内核事件流投影至全端 SSE）。
    fun onHookExecuted(record: com.mine.mio.core.domain.lifecycle.HookExecutionRecord) {}

    // ---- 轮相位事实（内核据此维护在飞态单一真相） ----

    // 本轮首个内容 delta 到达（每轮各一次）：熄「等首字」与「轮间等待」。
    fun onFirstToken() {}

    // 工具批执行完毕、即将发下一轮请求：亮「轮间等待」，下一轮首 delta 熄灭。
    fun onRoundAwaiting() {}

    // 步边界换模事实：端口每步现取模型，与上一步不同时上报（内核转 ModelChanged 事件）。
    fun onModelChanged(fromModelId: String, toModelId: String) {}

    // 瞬态重试事实：本次请求失败、判定退避后重来（attempt 从 1 起；reason = 人话原因）。
    // UI 靠它在转圈旁显「重试 n/上限 · 原因」——不上报就等于用户面对一个哑转圈。
    fun onRetry(attempt: Int, maxAttempts: Int, reason: String, delayMs: Long) {}

    // 步边界领到了立即插话且已轮内注入（段已收尾、新段继续）：纯通知，落库由端口侧完成。
    fun onReceiptsPersisted() {}

    fun onSteerClaimed(messages: List<PendingInput>) {}

    companion object {
        // 无监听（默认）。
        val None: AgentLoopListener = object : AgentLoopListener {}
    }
}
