package com.mine.minechat.feature.chat

import com.mine.minechat.core.kernel.AgentKernel
import com.mine.minechat.core.kernel.KernelLive
import com.mine.minechat.core.kernel.SessionState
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

/**
 * #64 P6：**UI 状态投影**——`ChatUiState` 是「基底 ⊕ 表现在飞 ⊕ 内核状态」的**纯派生**，
 * 任何字段都不得由调用方直写（写只发生在基底 [_uiState 基底] 与表现注册表 [LiveGeneration]）。
 *
 * 三个真相源、各管一段：
 * - **基底**（消息窗口/草稿/选中会话…）：宿主 `_uiState`（UI 事实）；
 * - **表现在飞**（流式内容 + 气泡身份）：writer `_live`（内容是事件累积 + #10 合并窗口；
 *   生命周期 = UI 发送意图，**早于**内核 submit 存在——③ 同步登记起，故门卫读它而非内核）；
 * - **内核状态**（generating / 轮相位 / 节点进度）：`kernel.observe` / `kernel.liveFor`（run 真相）。
 *
 * 轮相位派生式（P6 核心）：
 * - `awaitingFirstToken = 表现在飞存在 && 内核未报首字`——内核 live 尚未建（提交前压缩窗）
 *   或已建且 `awaitingFirstToken=true` 都算「等首字」；首个内容 delta 由内核翻 false；
 * - `awaitingRound` 同理（只在内核已建且报了工具轮回填时亮）；
 * - `flowNode` 纯内核事实（KernelLive.flowNode，run 终局随内核清）。
 */
internal fun uiStateProjection(
    scope: CoroutineScope,
    base: MutableStateFlow<ChatUiState>,
    live: MutableStateFlow<Map<String, LiveGeneration>>,
    kernel: AgentKernel,
): StateFlow<ChatUiState> {
    /** P10-1：generating 真相源 = 内核会话态（RUNNING）——随当前显示会话 flatMapLatest。 */
    val kernelGenerating: StateFlow<Boolean> =
        base.map { it.sessionId }.distinctUntilChanged().flatMapLatest { sid ->
            if (sid.isNullOrBlank()) flowOf(false)
            else kernel.observe(sid).map { it.state == SessionState.RUNNING }
        }.stateIn(scope, SharingStarted.Eagerly, false)
    /** P6：轮相位真相源 = 内核在飞态（KernelLive）——同款随会话切换订阅。 */
    val kernelLive: StateFlow<KernelLive?> =
        base.map { it.sessionId }.distinctUntilChanged().flatMapLatest { sid ->
            if (sid.isNullOrBlank()) flowOf(null)
            else kernel.liveFor(sid)
        }.stateIn(scope, SharingStarted.Eagerly, null)
    return combine(base, live, kernelGenerating, kernelLive) { b, l, generating, kLive ->
        val current = l.liveFor(b.sessionId)
        b.copy(
            // 插话临时气泡 = 送达前的预览（本轮收口后作为新用户消息发出、真行顶掉）
            messages = b.messages.withLive(current) +
                if (current == null) emptyList() else b.pendingSteers,
            // P10-1：generating 从 kernel.observe 派生（唯一真相）
            generating = generating,
            // P6：等首字 = 表现在飞在（UI 意图已登记）且内核未报首字——提交前的压缩窗也算等
            awaitingFirstToken = current != null && (kLive?.awaitingFirstToken ?: true),
            // P6：轮间等待 = 内核报的工具轮回填窗
            awaitingRound = current != null && (kLive?.awaitingRound ?: false),
            // P6：节点进度 = 纯内核事实（#65 M2 起住 KernelLive）
            flowNode = kLive?.flowNode,
        )
    }.stateIn(scope, SharingStarted.Eagerly, base.value)
}
