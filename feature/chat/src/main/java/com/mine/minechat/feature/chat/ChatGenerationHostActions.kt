package com.mine.minechat.feature.chat

import kotlinx.coroutines.flow.first


// ChatGenerationHost 的动作面：全是「转发一行」的入口；以同包扩展函数持有，避免拆类重新暴露宿主私有依赖。

// 点发送：链路与顺序契约见 ChatSendCoordinator。
internal fun ChatGenerationHost.onSendClick() = sender.send()

// 生成中发送 = 排队（整轮收口后发出）。
internal fun ChatGenerationHost.onQueueNextTurn() = sender.queueNextTurn()

// 排队档（nextTurn）快照：读内核会话 inbox（权威状态）。
internal fun ChatGenerationHost.queuedOf(sessionId: String?): kotlinx.coroutines.flow.StateFlow<List<com.mine.minechat.core.agent.InboxTurn>>? =
    sessionId?.takeIf { it.isNotBlank() }?.let { turnKernel.inboxFor(it).turns }

// 立即档（nextStep）快照：已就绪、下一个步边界生效的那几条。
internal fun ChatGenerationHost.readyOf(sessionId: String?): kotlinx.coroutines.flow.StateFlow<List<com.mine.minechat.core.agent.InboxSteer>>? =
    sessionId?.takeIf { it.isNotBlank() }?.let { turnKernel.inboxFor(it).steers }

// 撤回一条待发输入（内核队列权威）。
internal fun ChatGenerationHost.onRemoveQueued(sessionId: String?, id: String): Boolean =
    sessionId?.takeIf { it.isNotBlank() }?.let {
        turnKernel.inboxFor(it).removeTurn(id) || turnKernel.inboxFor(it).removeSteer(id)
    } ?: false

// 把一条排队项升级为立即插话（当前轮下一个步边界生效）。
internal fun ChatGenerationHost.onPromoteQueued(sessionId: String?, id: String): Boolean =
    sessionId?.takeIf { it.isNotBlank() }?.let { turnKernel.inboxFor(it).promote(id) } ?: false

// 修改一条待发输入：撤下队列、原文回填输入框（含附件）。
internal fun ChatGenerationHost.onEditQueued(id: String): Boolean = sender.editPending(id)

// 会话删除时清内核侧的 run 记录与 inbox 快照。
internal fun ChatGenerationHost.forgetSession(sessionId: String) = turnKernel.forget(sessionId)

// 待发送送达（双档语义）：本轮收口后把队首那条作为新用户消息发出，开新一轮。
// 会话在屏上 → 完整发送链路；不在屏上 → 只落用户行 + reload 缓存，不抢屏、不跨会话起生成。
internal fun ChatGenerationHost.redirectSteer(
    sessionId: String,
    pendingId: String,
    parts: List<com.mine.minechat.core.model.ChatMessagePart>,
) {
    if (parts.isEmpty()) return
    if (sessionId == uiState.value.sessionId) {
        sender.sendRedirect(parts)
        return
    }
    launchInternal {
        runCatching {
            val tail = messageRepo.getTimeline(sessionId).messages.lastOrNull()?.id
            messageRepo.appendUser(sessionId, sessions.nextId(), parts, tail)
            sessions.reload(sessionId)
        }
    }
}

internal fun ChatGenerationHost.onRegenerate(messageId: String) = regenerator.regenerate(messageId)

internal fun ChatGenerationHost.onSwipeVersion(messageId: String, delta: Int) = ops.onSwipeVersion(messageId, delta)

internal fun ChatGenerationHost.onDeleteMessage(messageId: String) = ops.onDeleteMessage(messageId)

internal fun ChatGenerationHost.onEditMessage(messageId: String, newText: String) = ops.onEditMessage(messageId, newText)

internal fun ChatGenerationHost.onCompressParamsChange(ratio: Int, keepPercent: Int) =
    ops.onCompressParamsChange(ratio, keepPercent)

// 压缩模型直切：分流写见 ChatMessageOps.onCompressModelChange。
internal fun ChatGenerationHost.onCompressModelChange(modelId: String) = ops.onCompressModelChange(modelId)

internal fun ChatGenerationHost.onModelSelect(modelId: String) = ops.onModelSelect(modelId)

// 思考档位切换：写当前模型（见 ChatModelThinkingOps）。
internal fun ChatGenerationHost.onThinkingLevelSelect(index: Int) = modelThinkingOps.select(index)

// 「立即压缩」（配置窗按钮）：手动档压当前显示会话，Skip/失败有 Snackbar 回音。
internal fun ChatGenerationHost.onCompressNow() = compressor.compressNow()

internal fun ChatGenerationHost.onSessionSelect(id: String) {
    selection.selectSession(id)
}

internal fun ChatGenerationHost.onNewChat() {
    selection.clearSession()
}

// 停止生成：只取消当前显示会话那条（其他会话的生成不受影响）。
internal fun ChatGenerationHost.onCancelGenerate() = launcher.cancelCurrent()

// 唯一执行体装配口：内核只调度，四条管道（Send-UI/Send-程序化/Regenerate/Subagent）的分派在 core（见下方 wireKernelFacade）。
internal fun ChatGenerationHost.wireKernelFacade() {
    // flowRepo/recorder 经 GlobalContext 取（装配期 Koin 环限制）
    val flowService = FlowTurnService(
        { runner }, sessionRepo, assistantRepo, modelRepo, messageRepo,
        org.koin.core.context.GlobalContext.get().get(), sessions,
        recorder = org.koin.core.context.GlobalContext.get().get(),
    )
    // 唯一执行体装配（T9.3 分派层已随迁 core:agent/orchestrate/TurnPipelines）：内核只调度，
    // 四条管道（Send-UI/Send-程序化/Regenerate/Subagent）在 core 分派；UI 缝全注入（presenter/reload/errorText/onFailure）。
    turnKernel.executor = com.mine.minechat.core.agent.orchestrate.TurnPipelines(
        sendPipeline = sendPipeline,
        flowPort = flowService,
        // 子代理执行体：Koin 惰性取 core 管线单例，首次真正派发时才解析
        headless = { org.koin.core.context.GlobalContext.get().get<com.mine.minechat.core.agent.orchestrate.SubagentTurnRunner>() },
        runner = { runner },
        presenter = writer,
        sessionRepo = sessionRepo,
        resolver = taskResolver,
        messageRepo = messageRepo,
        reload = { sid -> sessions.reload(sid) },
        errorText = ::generationErrorText,
        // 失败回音：看得见 → Snackbar；看不见 → 失败通知
        onFailure = { sid, text ->
            if (notifier.isViewing(sid)) _errorEvents.tryEmit(text) else notifier.notifyFailure(sid, text)
        },
    )
    turnKernel.createSessionFn = { aid ->
        val a = assistantRepo.getById(aid)
        if (a == null) {
            null
        } else {
            val s = com.mine.minechat.core.model.ChatSession(
                id = java.util.UUID.randomUUID().toString(),
                title = a.name.take(24), assistantId = aid, modelId = a.modelId,
                createdAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis(),
                config = com.mine.minechat.core.model.SessionConfig.of(a),
            )
            sessionRepo.upsert(s)
            s.id
        }
    }
    // 删会话统一走 SessionDeletion 单一策略（连会话级附属数据一起清）；惰性取避开 Koin 环。
    turnKernel.deleteSessionFn = { sid ->
        org.koin.core.context.GlobalContext.get().get<SessionDeletion>().deleteAwait(listOf(sid))
    }
    // 数据查询：包一层已有 Repository 接口
    turnKernel.listAssistantsFn = { assistantRepo.assistantsNow() }
    turnKernel.listSessionsFn = { aid ->
        if (aid == null) {
            assistantRepo.assistantsNow().flatMap { a -> sessionRepo.observeByAssistant(a.id.orEmpty()).first() }
        } else {
            sessionRepo.observeByAssistant(aid).first()
        }
    }
    turnKernel.getTimelineFn = { sid -> messageRepo.getTimeline(sid).messages }
    turnKernel.updateSessionConfigFn = { sid, t -> sessionRepo.updateConfig(sid, t) }
    // 投影层：订阅内核事件 → 更新 writer 在飞态 + 展示失败（所有来源的流式渲染/错误回音都经过这里）
    KernelEventProjection(turnKernel, writer, _errorEvents, scope)
}