package com.mine.minechat.feature.chat

import com.mine.minechat.core.kernel.AgentKernel
import com.mine.minechat.core.kernel.KernelEvent
import com.mine.minechat.core.kernel.KernelLive
import com.mine.minechat.core.kernel.SessionState
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.GenerationStats
import com.mine.minechat.core.model.TokenUsage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// 外派轮观察面（子代理页专用）：本页显示的会话可能由**另一个内核**执行——父代理 agent_run
// 经 HeadlessTurnRunner 把轮提交到 app 单例内核，而页面自建的作用域内核只负责「页内发送」；
// 「谁发起」≠「谁显示」，于是页面的逐字/相位/步进必须从这个内核取得，不能读自己那份（恒 IDLE）。
// 只读不写：不改内核状态，也不进 writer 的 _live（发送门卫与通知语义仍归发起方宿主）。
internal class ObservedTurnLive(
    private val kernel: AgentKernel,
    val sessionId: String,
    // 收集协程的宿主作用域：默认自建（作用域宿主是进程级缓存，与该观察面同寿命）；测试注入虚拟时钟作用域
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    // 时间线变了（轮开跑落 user 行 / 轮收口落终局行）→ 页面重读一次 DB：
    // 外派轮落库走 SubagentTurnRunner 的裸 appendAssistant，不经本宿主 writer，没有 reload 回调。
    private val onTimelineChanged: () -> Unit,
) {
    // 合成气泡 id：外派轮的内核锚恒为空（TurnRequest.Subagent.replyId 默认 null），页面自备一个；
    // 只活在这一轮里，收口后随 reload 换成 DB 真行（id 不同 ⇒ 先摘气泡再重读，避免一帧重复气泡）。
    private val bubbleId = "observed-$sessionId"

    private val _live = MutableStateFlow<LiveGeneration?>(null)
    val live: StateFlow<LiveGeneration?> = _live

    // 运行态真相 = 执行那个内核的会话视图（与主会话同源口径，非页面自建内核）
    val generating: StateFlow<Boolean> = kernel.observe(sessionId)
        .map { it.state == SessionState.RUNNING }
        .stateIn(scope, SharingStarted.Eagerly, false)

    // 轮相位 / 节点 / 重试：直接取那个内核的在飞态（KernelLive 是相位唯一真相）
    val kernelLive: StateFlow<KernelLive?> = kernel.liveFor(sessionId)

    fun isGenerating(id: String): Boolean = id == sessionId && kernel.observe(id).value.state == SessionState.RUNNING

    // 落屏合并窗口：与主聊天同口径（~1 帧），逐字流式不逐 token 重组
    private val coalescer = StreamFrameCoalescer(
        scheduleFlush = { block -> scope.launch { delay(STREAM_COALESCE_MS); block() } },
        onFlush = { _, parts, usage, stats -> commit(parts, usage, stats) },
    )

    init {
        scope.launch {
            kernel.events.collect { event ->
                if (event.sessionId != sessionId) return@collect
                when (event) {
                    // 轮开跑：先立空占位（首现 = 占位已在、原地长出），user 行此刻已落库 → 重读时间线
                    is KernelEvent.TurnStarted -> {
                        placeholder()
                        onTimelineChanged()
                    }
                    is KernelEvent.PartsSnapshot -> coalescer.submitParts(bubbleId, event.parts)
                    is KernelEvent.LiveStats -> coalescer.submitStats(bubbleId, event.usage, event.stats)
                    else -> Unit
                }
            }
        }
        // 收口判据用会话状态而非 TurnEnded（早退/失败可能没有尾事件）：离开 RUNNING 且气泡还在
        // ⇒ 丢弃待补发 + 摘气泡 + 重读时间线（此时终局行已落库）。
        scope.launch {
            kernel.observe(sessionId).map { it.state }.distinctUntilChanged().collect { state ->
                if (state != SessionState.RUNNING && _live.value != null) {
                    coalescer.clear(bubbleId)
                    _live.value = null
                    onTimelineChanged()
                }
            }
        }
        // 进页面时已在跑（错过 TurnStarted 与既往快照）：先立占位，下一次快照补齐全部内容
        if (kernel.observe(sessionId).value.state == SessionState.RUNNING) placeholder()
    }

    // 停止按钮：外派轮跑在那个内核上，停它才是页面「停止」的真语义（页面自建内核无可停）。
    // 走挂起版（C1）：打断当前轮 + 待发队列不自动续跑，用户下一次动作显式继续。
    fun cancel() {
        kernel.cancelSessionAndHold(sessionId)
    }

    private fun placeholder() {
        if (_live.value == null) _live.value = LiveGeneration(replyId = bubbleId, sessionId = sessionId)
    }

    private fun commit(parts: List<ChatMessagePart>, usage: TokenUsage?, stats: GenerationStats?) {
        val cur = _live.value ?: LiveGeneration(replyId = bubbleId, sessionId = sessionId)
        _live.value = cur.copy(parts = parts, usage = usage ?: cur.usage, stats = stats ?: cur.stats)
    }
}
