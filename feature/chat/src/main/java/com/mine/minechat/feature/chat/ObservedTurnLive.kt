package com.mine.minechat.feature.chat

import com.mine.minechat.core.kernel.AgentKernel
import com.mine.minechat.core.kernel.KernelEvent
import com.mine.minechat.core.kernel.KernelLive
import com.mine.minechat.core.kernel.RunId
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 外派轮观察面（子代理页专用）：本页显示的会话可能由**另一个内核**执行——父代理 agent_run
// 经 HeadlessTurnRunner 把轮提交到 app 单例内核，而页面自建的作用域内核只负责「页内发送」；
// 「谁发起」≠「谁显示」，于是页面的逐字/相位/步进必须从这个内核取得，不能读自己那份（恒 IDLE）。
// 只读不写：不改内核状态，也不进 writer 的 _live（发送门卫与通知语义仍归发起方宿主）。
internal class ObservedTurnLive(
    private val kernel: AgentKernel,
    val sessionId: String,
    // 收集协程的宿主作用域：默认自建（作用域宿主是进程级缓存，与该观察面同寿命）；测试注入虚拟时钟作用域
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    // 时间线变了（轮开跑落 user 行 / 轮收口落终局行）→ 页面重读一次 DB：
    // 外派轮落库走 SubagentTurnRunner 的裸 appendAssistant，不经本宿主 writer，没有 reload 回调。
    private val onTimelineChanged: suspend () -> Unit,
) {
    internal data class Replies(
        val active: LiveGeneration? = null,
        val finishing: List<LiveGeneration> = emptyList(),
    )

    private var runId: RunId? = null
    private val _replies = MutableStateFlow(Replies())
    val replies: StateFlow<Replies> = _replies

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
        onFlush = ::commit,
    )

    init {
        scope.launch {
            kernel.events.collect { event ->
                if (event.sessionId != sessionId) return@collect
                when (event) {
                    // 轮开跑：先立空占位（首现 = 占位已在、原地长出），user 行此刻已落库 → 重读时间线
                    is KernelEvent.TurnStarted -> {
                        kernelLive.value?.takeIf { it.runId == event.runId }?.let(::start)
                        launch { onTimelineChanged() }
                    }
                    is KernelEvent.PartsSnapshot -> activeReplyId()?.let { coalescer.submitParts(it, event.parts) }
                    is KernelEvent.LiveStats -> activeReplyId()?.let { coalescer.submitStats(it, event.usage, event.stats) }
                    else -> Unit
                }
            }
        }
        // 轮离开执行槽即收口，覆盖无尾事件的早退和直接接下一轮。已显示的回复留到重读完成。
        scope.launch {
            val view = kernel.observe(sessionId)
            view.map { it.activeRunId }.distinctUntilChanged().collect {
                if (runId != view.value.activeRunId) finish()
            }
        }
        // 进页面时已在跑（错过 TurnStarted 与既往快照）：先立占位，下一次快照补齐全部内容
        kernelLive.value?.let(::start)
    }

    // 停止按钮：外派轮跑在那个内核上，停它才是页面「停止」的真语义（页面自建内核无可停）。
    // 走挂起版（C1）：打断当前轮 + 待发队列不自动续跑，用户下一次动作显式继续。
    fun cancel() {
        kernel.cancelSessionAndHold(sessionId)
    }

    private fun activeReplyId(): String? =
        _replies.value.active?.replyId?.takeIf { runId == kernelLive.value?.runId }

    private fun start(live: KernelLive) {
        if (runId == live.runId) return
        finish()
        runId = live.runId
        val replyId = live.replyId ?: "observed-${live.runId.value}"
        _replies.update { it.copy(active = LiveGeneration(replyId = replyId, sessionId = sessionId)) }
    }

    private fun finish() {
        val reply = _replies.value.active ?: return
        runId = null
        coalescer.clear(reply.replyId)
        _replies.update { it.copy(active = null, finishing = it.finishing + reply) }
        scope.launch {
            onTimelineChanged()
            _replies.update { state -> state.copy(finishing = state.finishing.filterNot { it.replyId == reply.replyId }) }
        }
    }

    private fun commit(replyId: String, parts: List<ChatMessagePart>, usage: TokenUsage?, stats: GenerationStats?) {
        _replies.update { state ->
            val active = state.active?.takeIf { it.replyId == replyId } ?: return@update state
            state.copy(active = active.copy(parts = parts, usage = usage ?: active.usage, stats = stats ?: active.stats))
        }
    }
}
