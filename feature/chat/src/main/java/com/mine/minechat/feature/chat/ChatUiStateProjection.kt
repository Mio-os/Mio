package com.mine.minechat.feature.chat

import com.mine.minechat.core.kernel.AgentKernel
import com.mine.minechat.core.kernel.KernelLive
import com.mine.minechat.core.kernel.SessionState
import com.mine.minechat.core.kernel.TurnPhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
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
// observed 非空 = 本页显示会话的轮可能由**另一个内核**执行（子代理页：父代理派发走 app 单例内核），
// 内容/相位/运行态三源都并上那一份——主聊天宿主不传，行为与改动前逐字一致。
@OptIn(ExperimentalCoroutinesApi::class) // flatMapLatest：随显示会话切换内核订阅（行为已稳定，仅标注消警）
internal fun uiStateProjection(
    scope: CoroutineScope,
    base: MutableStateFlow<ChatUiState>,
    live: MutableStateFlow<Map<String, LiveGeneration>>,
    kernel: AgentKernel,
    observed: ObservedTurnLive? = null,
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
    // 外派轮观察面三源（无观察面 = 常量流；会话按 id 比对，观察面只服务它被建定的那个会话）
    val observedGenerating: Flow<Boolean> = observed?.generating ?: flowOf(false)
    val observedKernelLive: Flow<KernelLive?> = observed?.kernelLive ?: flowOf(null)
    val observedReplies = observed?.replies ?: flowOf(ObservedTurnLive.Replies())
    val observedSession = observed?.sessionId
    val own = combine(base, live, kernelGenerating, kernelLive) { b, l, generating, kLive ->
        OwnSnapshot(b, l, generating, kLive)
    }
    return combine(own, observedGenerating, observedKernelLive, observedReplies) { o, obsRunning, obsKLive, replies ->
        // 观察端撤下流式快照时，reload 已发布基底；直接读取它，绕过两层 combine 的调度先后。
        val b = if (observed == null) o.base else base.value
        val observing = observedSession != null && observedSession == b.sessionId
        val active = o.live.liveFor(b.sessionId) ?: replies.active.takeIf { observing }
        val held = if (observing && b.newerCount == 0) {
            replies.finishing.filter { reply -> b.messages.none { it.id == reply.replyId } }
        } else emptyList()
        val timeline = if (b.newerCount == 0) held.fold(b.messages) { rows, reply -> rows.withLive(reply) }.withLive(active)
            else b.messages
        // 轮相位：自己的内核在飞优先，其次外派轮的内核（两者只会有一份在飞）
        val inFlight = o.kernelLive ?: obsKLive
        val phase = inFlight?.phase
        b.copy(
            // 待发输入不再画临时气泡：一律住输入框上方栏（排队/已就绪两档），消息流只认真实历史
            messages = timeline,
            liveReplyId = (active ?: held.lastOrNull())?.replyId.takeIf { b.newerCount == 0 },
            // generating = 自己内核 RUNNING ∪ 外派轮内核 RUNNING（该会话）
            generating = o.generating ||
                (obsRunning && observing),
            // 等首字 = 表现在飞在且内核未报首字（组装/请求在途都算；提交前的压缩窗也算等）
            awaitingFirstToken = active != null &&
                (phase == null || phase == TurnPhase.ASSEMBLING || phase == TurnPhase.AWAITING_FIRST),
            // 轮间等待 = 工具回填窗
            awaitingRound = active != null && phase == TurnPhase.AWAITING_ROUND,
            // 节点进度 = 纯内核事实（KernelLive）
            flowNode = inFlight?.flowNode,
            // 重试态 = 纯内核事实（同源：转圈旁的「重试 n/m · 原因」）
            retrying = inFlight?.retry,
        )
    }.stateIn(scope, SharingStarted.Eagerly, base.value)
}

// 自家内核侧的派生快照（combine 超过 5 源要分段，这里先按自己的四源合成一份）。
private class OwnSnapshot(
    val base: ChatUiState,
    val live: Map<String, LiveGeneration>,
    val generating: Boolean,
    val kernelLive: KernelLive?,
)
