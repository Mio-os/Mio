package com.mine.minechat.feature.chat

import kotlinx.coroutines.flow.first


/**
 * `ChatGenerationHost` 的**动作面**（自 300 行硬门拆出，2026-11-01）：全是「转发一行」的入口，
 * 放在宿主里只会挤掉真正承重的状态与编排。
 *
 * 放在同包扩展函数里而不是新类：这些动作必须调用宿主的私有编排对象（sender / ops / compressor…），
 * 拆类就得重新暴露依赖；同包 extension 只把「门面」搬走，依赖面不动。
 */

/** 点发送：链路与顺序契约见 [ChatSendCoordinator]。 */
internal fun ChatGenerationHost.onSendClick() = sender.send()

/** 生成中发送 = 排队（整轮收口后发出）。 */
internal fun ChatGenerationHost.onQueueNextTurn() = sender.queueNextTurn()

/** 排队档（`nextTurn`）快照：直接读**内核会话 inbox**（P2 起权威，进程重启后也在）。 */
internal fun ChatGenerationHost.queuedOf(sessionId: String?): kotlinx.coroutines.flow.StateFlow<List<com.mine.minechat.core.agent.InboxTurn>>? =
    sessionId?.takeIf { it.isNotBlank() }?.let { turnKernel.inboxFor(it).turns }

/** 立即档（`nextStep`）快照：已就绪、下一个步边界生效的那几条。 */
internal fun ChatGenerationHost.readyOf(sessionId: String?): kotlinx.coroutines.flow.StateFlow<List<com.mine.minechat.core.agent.InboxSteer>>? =
    sessionId?.takeIf { it.isNotBlank() }?.let { turnKernel.inboxFor(it).steers }

/** 撤回一条待发输入（内核队列权威，无需在飞循环）。 */
internal fun ChatGenerationHost.onRemoveQueued(sessionId: String?, id: String): Boolean =
    sessionId?.takeIf { it.isNotBlank() }?.let {
        turnKernel.inboxFor(it).removeTurn(id) || turnKernel.inboxFor(it).removeSteer(id)
    } ?: false

/** 把一条排队项升级为立即插话（当前轮下一个步边界生效）。 */
internal fun ChatGenerationHost.onPromoteQueued(sessionId: String?, id: String): Boolean =
    sessionId?.takeIf { it.isNotBlank() }?.let { turnKernel.inboxFor(it).promote(id) } ?: false

/** 修改一条待发输入：撤下队列、原文回填输入框（含附件；改完再发即新条目）。 */
internal fun ChatGenerationHost.onEditQueued(id: String): Boolean = sender.editPending(id)

/** P2：会话删除时清内核侧的 run 记录与 inbox 快照（在飞 run 由删除用例先 cancel+join）。 */
internal fun ChatGenerationHost.forgetSession(sessionId: String) = turnKernel.forget(sessionId)

/**
 * 待发送**送达**（双档语义，用户拍板 2026-11-04）：本轮已收口（或本段已因立即插话收尾），
 * 把队首那条作为**新的用户消息**发出去 → 开新一轮。本轮的全部中间态原封不动留在上一条消息名下。
 *
 * 立即插话与排队的区别只在**谁来触发这一步**：前者由步边界打断当前段，后者等整轮跑完；
 * 送达链路完全相同，所以这里不需要区分 kind。
 *
 * - 该会话**正显示** → 走完整发送链路（`sender.sendRedirect`：落用户行 + 起新生成）；
 * - 该会话**不在屏上**（生成期间切走）→ 只落用户行（`appendUser`，锚 = 链尾）+ reload 缓存：
 *   不抢屏、不跨会话起生成；用户回到该会话即见，下一次发送自然续链。
 *
 * 为什么送达必须由宿主编排、不能塞回循环：循环内续跑 = 同一 run / 同一 replyId，
 * 第二轮 persist 会 upsert **覆盖**第一轮的回复行，待发消息必须走独立一轮。
 */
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

/** 压缩模型直切：分流写见 [ChatMessageOps.onCompressModelChange]。 */
internal fun ChatGenerationHost.onCompressModelChange(modelId: String) = ops.onCompressModelChange(modelId)

internal fun ChatGenerationHost.onSamplingChange(temperature: Float?, topP: Float?) =
    ops.onSamplingChange(temperature, topP)

internal fun ChatGenerationHost.onModelSelect(modelId: String) = ops.onModelSelect(modelId)

/** 思考档位切换：写当前模型（见 [ChatModelThinkingOps]）。 */
internal fun ChatGenerationHost.onThinkingLevelSelect(index: Int) = modelThinkingOps.select(index)

/** 「立即压缩」（配置窗按钮，§5.2）：手动档压当前显示会话，Skip / 失败一律有 Snackbar 回音。 */
internal fun ChatGenerationHost.onCompressNow() = compressor.compressNow()

internal fun ChatGenerationHost.onSessionSelect(id: String) {
    selection.selectSession(id)
}

internal fun ChatGenerationHost.onNewChat() {
    selection.clearSession()
}

/** 停止生成：只取消**当前显示会话**那条（其他会话的生成不受影响）。 */
internal fun ChatGenerationHost.onCancelGenerate() = launcher.cancelCurrent()

/**
 * P7 收官：**唯一执行体**装配——内核只调度，四条管道在 [ChatTurnExecutor] 分派
 * （Send-UI / Send-程序化 / Regenerate / Subagent）。外部/AppFunctions/headless 全走 `kernel.submit(TurnRequest)`。
 */
internal fun ChatGenerationHost.wireKernelFacade() {
    // flowRepo 经 GlobalContext 取（host 构造零增行守 300 硬门；同 BaseMineChatKernelService 先例）
    val flowService = FlowTurnService(
        { runner }, sessionRepo, assistantRepo, modelRepo, messageRepo,
        org.koin.core.context.GlobalContext.get().get(), sessions,
        recorder = org.koin.core.context.GlobalContext.get().get(),
    )
    turnKernel.executor = ChatTurnExecutor(
        programmatic = programmaticTurns,
        flowService = flowService,
        // 惰性取（装配期直取会撞「host 构造中」Koin 环——HeadlessTurnRunner 的工厂要拿本 host）
        headless = { org.koin.core.context.GlobalContext.get().get<HeadlessTurnRunner>() },
        runner = { runner },
        writer = writer,
        sessionRepo = sessionRepo,
        assistantRepo = assistantRepo,
        messageRepo = messageRepo,
        sessions = sessions,
        // 失败回音：看得见 → Snackbar（事件流）；看不见 → 失败通知（与旧 launcher.onFailure 同源）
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
    // 删会话统一走 SessionDeletion 单一策略（原直连 sessionRepo.delete 只删主库行，
    // memory/schedule/todo/换肤等会话级附属全漏清）。惰性取同 headless 先例（装配期直取撞 host 构造中 Koin 环）。
    turnKernel.deleteSessionFn = { sid ->
        org.koin.core.context.GlobalContext.get().get<SessionDeletion>().deleteAwait(listOf(sid))
    }
    // P7+: 数据查询（包一层已有 Repository 接口）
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
    // P6 投影层：订阅内核事件 → 更新 writer 在飞态 + 展示失败（所有来源的流式渲染/错误回音都经过这里）
    KernelEventProjection(turnKernel, writer, _errorEvents, scope)
}