package com.mine.minechat.feature.chat

import com.mine.minechat.core.kernel.AgentKernel
import com.mine.minechat.core.kernel.KernelLive
import com.mine.minechat.core.kernel.SessionState
import com.mine.minechat.core.kernel.TurnPhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

// UI 状态投影：ChatUiState = 基底（UI 事实）⊕ 表现在飞（writer _live）⊕ 内核状态（kernel.observe/liveFor）的纯派生，
// 任何字段不得由调用方直写；轮相位（等首字/轮间等待）与节点进度均从内核在飞态派生。
internal fun uiStateProjection(
    scope: CoroutineScope,
    base: MutableStateFlow<ChatUiState>,
    live: MutableStateFlow<Map<String, LiveGeneration>>,
    kernel: AgentKernel,
): StateFlow<ChatUiState> {
    // generating 真相源 = 内核会话态（RUNNING）——随当前显示会话 flatMapLatest
    val kernelGenerating: StateFlow<Boolean> =
        base.map { it.sessionId }.distinctUntilChanged().flatMapLatest { sid ->
            if (sid.isNullOrBlank()) flowOf(false)
            else kernel.observe(sid).map { it.state == SessionState.RUNNING }
        }.stateIn(scope, SharingStarted.Eagerly, false)
    // 轮相位真相源 = 内核在飞态（KernelLive）——同款随会话切换订阅
    val kernelLive: StateFlow<KernelLive?> =
        base.map { it.sessionId }.distinctUntilChanged().flatMapLatest { sid ->
            if (sid.isNullOrBlank()) flowOf(null)
            else kernel.liveFor(sid)
        }.stateIn(scope, SharingStarted.Eagerly, null)
    return combine(base, live, kernelGenerating, kernelLive) { b, l, generating, kLive ->
        val current = l.liveFor(b.sessionId)
        // 回合相位派生（T8.1 状态机单一真相；null = 内核尚不知情的提交前窗）
        val phase = kLive?.phase
        b.copy(
            // 待发输入不再画临时气泡：一律住输入框上方栏（排队/已就绪两档），消息流只认真实历史
            messages = b.messages.withLive(current),
            // generating 从 kernel.observe 派生（唯一真相）
            generating = generating,
            // 等首字 = 表现在飞在且内核未报首字（组装/请求在途都算；提交前的压缩窗也算等）
            awaitingFirstToken = current != null &&
                (phase == null || phase == TurnPhase.ASSEMBLING || phase == TurnPhase.AWAITING_FIRST),
            // 轮间等待 = 工具回填窗
            awaitingRound = current != null && phase == TurnPhase.AWAITING_ROUND,
            // 节点进度 = 纯内核事实（KernelLive）
            flowNode = kLive?.flowNode,
            // 重试态 = 纯内核事实（同源：转圈旁的「重试 n/m · 原因」）
            retrying = kLive?.retry,
        )
    }.stateIn(scope, SharingStarted.Eagerly, base.value)
}
