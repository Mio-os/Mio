package com.mine.mio.feature.chat




// ChatGenerationHost 的动作面：全是「转发一行」的入口；以同包扩展函数持有，避免拆类重新暴露宿主私有依赖。

// 点发送：链路与顺序契约见 ChatSendCoordinator。
internal fun ChatGenerationHost.onSendClick() = sender.send()

internal fun ChatGenerationHost.pendingOf(sessionId: String) = commands.pending(sessionId)

// 撤回一条待发输入（内核队列权威）。
internal fun ChatGenerationHost.onRemoveQueued(sessionId: String?, id: String): Boolean =
    sessionId?.takeIf { it.isNotBlank() }?.let {
        commands.removePending(it, id)
    } ?: false

// 把一条待发补充到当前任务（下一个步边界生效）。
internal fun ChatGenerationHost.onPromoteQueued(sessionId: String?, id: String): Boolean =
    sessionId?.takeIf { it.isNotBlank() && uiState.value.flowNode == null }
        ?.let { commands.promote(it, id) } ?: false

internal fun ChatGenerationHost.onStopAndSendPending(sessionId: String, expectedRunId: String, pendingId: String) =
    commands.stopAndSendPending(sessionId, expectedRunId, pendingId)

// 修改一条待发输入：撤下队列、原文回填输入框（含附件）。
internal fun ChatGenerationHost.onEditQueued(id: String): Boolean = sender.editPending(id)

internal fun ChatGenerationHost.onRegenerate(messageId: String) = regenerator.regenerate(messageId)

internal fun ChatGenerationHost.onSwipeVersion(messageId: String, delta: Int) = ops.onSwipeVersion(messageId, delta)

internal fun ChatGenerationHost.onDeleteMessage(messageId: String) = ops.onDeleteMessage(messageId)

internal fun ChatGenerationHost.onEditMessage(messageId: String, newText: String) = ops.onEditMessage(messageId, newText)

internal fun ChatGenerationHost.onUnfoldSummary(summaryId: String) = ops.onUnfoldSummary(summaryId)

internal fun ChatGenerationHost.onModelSelect(modelId: String) = ops.onModelSelect(modelId)

// 思考档位切换：写当前模型（见 ChatModelThinkingOps）。
internal fun ChatGenerationHost.onThinkingLevelSelect(index: Int) = modelThinkingOps.select(index)

// 「立即压缩」（配置窗按钮）：手动档压当前显示会话，Skip/失败有 Snackbar 回音。
internal fun ChatGenerationHost.onCompressNow(sessionId: String?) = compressor.compressNow(sessionId)

internal fun ChatGenerationHost.onSessionSelect(id: String) {
    selection.selectSession(id)
}

internal fun ChatGenerationHost.onNewChat() {
    selection.syncAssistantForSession("")
    if (selection.selectedSessionId.value != null) {
        selection.clearSession()
    } else {
        // selectedSessionId 已为 null 时 StateFlow 同值不发射，主动触发建新会话
        launchInternal { sessions.switchSession(null, mainChat = true) }
    }
}

internal fun ChatGenerationHost.onNewChatInWorkspace(workspaceId: String) {
    selection.selectWorkspace(workspaceId)
    onNewChat()
}

internal fun ChatGenerationHost.onMountAssistant(assistantId: String?) = mountAssistant(assistantId)

// 停止生成：只取消当前显示会话那条（其他会话的生成不受影响）。
// 外派轮（父代理派发）跑在观察面内核上，本内核无可停 ⇒ 一并取消，页面「停止」才不是死键。
internal fun ChatGenerationHost.onCancelGenerate() {
    uiState.value.sessionId?.let(commands::stopSession)
}

// 进页面补读一次时间线：子代理页宿主是进程级缓存（工厂按会话 getOrPut），外派轮落库后
// 重进页面拿到的仍是上次的基底——进场重读，与主聊天「落库即刷屏」对齐。
internal fun ChatGenerationHost.reloadDisplayed() {
    val sid = uiState.value.sessionId ?: return
    launchInternal { sessions.reload(sid) }
}
