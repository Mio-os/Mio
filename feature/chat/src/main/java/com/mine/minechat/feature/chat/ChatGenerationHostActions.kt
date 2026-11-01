package com.mine.minechat.feature.chat


/**
 * `ChatGenerationHost` 的**动作面**（自 300 行硬门拆出，2026-11-01）：全是「转发一行」的入口，
 * 放在宿主里只会挤掉真正承重的状态与编排。
 *
 * 放在同包扩展函数里而不是新类：这些动作必须调用宿主的私有编排对象（sender / ops / compressor…），
 * 拆类就得重新暴露依赖；同包 extension 只把「门面」搬走，依赖面不动。
 */

/** 点发送：链路与顺序契约见 [ChatSendCoordinator]。 */
internal fun ChatGenerationHost.onSendClick() = sender.send()

/** 生成中插话（steer）：进当前回合；没有在飞循环 = 不做事。 */
internal fun ChatGenerationHost.onSteerClick() = sender.steer()

/** 生成中排到下一条（followup）：本回合收口后自动开新一轮（正常落库）。 */
internal fun ChatGenerationHost.onQueueNextTurn() = sender.queueNextTurn()

/** 撤回刚插入、尚未被消费的插话（草稿/附件回到输入框）。 */
internal fun ChatGenerationHost.onUndoSteer() = sender.undoSteer()

/** 有可撤回的插话 = 输入区按钮显示「↓ 取消插话」（现取，随动仍自动收回）。 */

/** 排队快照（输入区「N 条排队消息」）；null/空 = 当前没有在飞循环或没排队。 */
internal fun ChatGenerationHost.queuedOf(sessionId: String?): kotlinx.coroutines.flow.StateFlow<List<com.mine.minechat.core.agent.InboxTurn>>? =
    feed.queuedOf(sessionId)

/** 撤回一条排队消息。 */
internal fun ChatGenerationHost.onRemoveQueued(sessionId: String?, id: String) = feed.removeQueued(sessionId, id)

internal fun ChatGenerationHost.sendProgrammatic(text: String) = sender.sendProgrammatic(text)

/**
 * 插话被步边界**领取**时落库（DSH 同构：插话 = 一条真 user/message，从此是历史的一部分）。
 *
 * 挂链锚 = 领取时刻的**链尾**：在飞回复行此刻还不在库里 ⇒ 尾 = 本轮起始用户消息或上一条插话
 * ——插话因此在主链上排成 `U → S1 → S2`，收口回复经 [ChatTimelineWriter.replyAnchor] 挂最后一个 S 之下。
 * **为什么是领取时刻**：早于此写 = 撤回会留幽灵行；晚于此 = 请求已发、只能回头补。
 * 落库后 reload（真行原位顶掉临时气泡，[ChatSteerController.onSteersClaimed] 同拍清气泡）。
 * 落库失败一律吞掉（不能阻断生成）——临时气泡随之保留，用户至少看得见自己说了什么。
 * ⚠ **sid 由 runner 传入**（后台会话领取时屏上看的是别的会话），不读显示态。
 */
internal suspend fun ChatGenerationHost.persistSteerClaimed(sessionId: String, messages: List<com.mine.minechat.core.model.PromptMessage>) {
    if (sessionId.isBlank()) return
    val parts = messages.flatMap { m ->
        m.texts.map { com.mine.minechat.core.model.ChatMessagePart.Text(it) } +
            m.images.map { com.mine.minechat.core.model.ChatMessagePart.Image(it.url) }
    }
    if (parts.isEmpty()) return
    val persisted = runCatching {
        val tail = messageRepo.getTimeline(sessionId).messages.lastOrNull()?.id
        messageRepo.appendUser(sessionId, java.util.UUID.randomUUID().toString(), parts, tail)
    }.isSuccess
    if (!persisted) return
    runCatching { sessions.reload(sessionId) }
    steerCtl.onSteersClaimed()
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