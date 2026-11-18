package com.mine.minechat.core.kernel

import com.mine.minechat.core.agent.PendingInput
import com.mine.minechat.core.agent.SessionInbox
import com.mine.minechat.core.agent.TurnRequest
import com.mine.minechat.core.agent.inboxRowId
import com.mine.minechat.core.agent.pendingInputMessage
import com.mine.minechat.core.agent.pendingInputPreview
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.RunSource
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred

// 内核单队列路由（DSH kick 语义的 MineChat 落地）：busy 会话的 Send 不进内核队列、改入会话 inbox；
// 收口时驱动器同锁续跑按 FIFO 消费——全会话单队列，根除「收口 → 宿主重发 → 被并发提交抢号」的
// 双队列交接竞态（2026-11-13 插话被子代理回报插队案）。三法都必须在 AgentKernel 的 lock 内调用
// （状态迁移与 startLocked 同临界区，号从未释放）。
internal class KernelTurnRouting(
    private val records: ConcurrentHashMap<RunId, RunRecord>,
    private val done: ConcurrentHashMap<RunId, CompletableDeferred<Unit>>,
    private val active: ConcurrentHashMap<String, RunId>,
    private val queues: ConcurrentHashMap<String, ArrayDeque<Pair<RunId, TurnRequest>>>,
    // 内核会话级 inbox 取值口（与 AgentKernel.inboxFor 同一份——落盘/恢复同源）。
    private val inboxFor: (String) -> SessionInbox,
    private val store: KernelStore,
    private val now: () -> Long,
    private val publish: (String) -> Unit,
) {

    // 会话 busy 判据（Send 路由的唯一开关）：在飞 ∥ 内核队列还有货。
    fun prepareStart(request: TurnRequest): TurnRequest = if (request is TurnRequest.Send) {
        request.copy(
            receipts = if (request.context.userInitiated) inboxFor(request.sessionId).claimReceipts(all = true) else request.receipts,
        )
    } else request

    fun busy(sessionId: String): Boolean =
        active[sessionId] != null || queues[sessionId]?.isNotEmpty() == true

    // ---- 待发队列挂起位（C1，ZCode held 语义：用户停止 ⇒ 队列保留等显式继续） ----

    // 解除 Stop 必须来自这次受信发送预约，来源字段与回执身份均不具备恢复发送权。
    fun admit(request: TurnRequest) {
        val preparedHere = request is TurnRequest.Send && request.prepareUser != null
        val resume = request.context.userInitiated && (preparedHere || ownsSend(request.sessionId, request.replyId.orEmpty()))
        releaseSend(request.sessionId, request.replyId)
        if (resume) release(request.sessionId)
    }

    private val reservedSends = mutableMapOf<String, String>()

    fun reserveSend(sessionId: String, token: String): Boolean =
        (!busy(sessionId) || isHeld(sessionId)) && reservedSends.putIfAbsent(sessionId, token) == null

    fun reserved(sessionId: String): Boolean = sessionId in reservedSends

    fun ownsSend(sessionId: String, token: String): Boolean = reservedSends[sessionId] == token

    fun cancelReservedSend(sessionId: String) { reservedSends.remove(sessionId) }

    fun releaseSend(sessionId: String, token: String?): Boolean =
        token != null && reservedSends.remove(sessionId, token)

    private val drainHeld: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    // 用户停止时置位：驱动器收口不再自动续跑（finish 里读）。
    fun hold(sessionId: String) {
        drainHeld.add(sessionId)
    }

    // 该会话当前是否挂起（finish 续跑闸门）。
    fun isHeld(sessionId: String): Boolean = drainHeld.contains(sessionId)

    // 用户再动作（submit）= 显式继续：解除挂起。
    fun release(sessionId: String) {
        drainHeld.remove(sessionId)
    }

    // 会话删除清场。
    fun clearHeld(sessionId: String) {
        drainHeld.remove(sessionId)
        reservedSends.remove(sessionId)
    }

    // busy 时 Send → 会话 inbox：盖排队号（QUEUED 记录 + await 句柄），驱动续跑按入队序接上。
    // UI 姿态的 Send（persistedUserId 非空 = 用户行已落库）不路由——那条链路语义由内核队列保留。
    fun routeBusySend(request: TurnRequest.Send, reservedRun: RunId?): RunId {
        val runId = registerQueued(request.sessionId, request.source, reservedRun)
        inboxFor(request.sessionId).offerTurn(
            message = pendingInputMessage(request.input),
            preview = pendingInputPreview(request.input),
            parts = request.input,
            source = request.source,
            runId = runId.value,
            automationTaskId = request.automationTaskId,
            useFrozenAutomationConfig = request.useFrozenAutomationConfig,
            preparedRequest = request.takeIf { it.prepareUser != null },
            context = request.context,
        )
        publish(request.sessionId)
        return runId
    }

    // 驱动续跑取件（finish 内调用）：inbox 有待发 ⇒ 取一条（立即档优先）造 Send；空 ⇒ null 交回内核队列轮询。
    // 返回的 (runId, request) 由 AgentKernel.startLocked 同锁开跑——上一位收口的瞬间号就易主，无裸奔窗。
    fun takeInboxNext(sessionId: String): Pair<RunId, TurnRequest.Send>? {
        val inbox = inboxFor(sessionId)
        var delivery = inbox.takeNextForRun() ?: return null
        while (delivery.receipts.isEmpty() && delivery.input.isEmpty()) {
            delivery = inbox.takeNextForRun() ?: return null
        }
        if (delivery.receipts.isNotEmpty()) {
            return registerQueued(sessionId, RunSource.SUBAGENT) to
                TurnRequest.Send(sessionId, emptyList(), RunSource.SUBAGENT, receipts = delivery.receipts, context = delivery.input.context.continuation())
        }
        val item = delivery.input
        val runId = item.runId?.let { RunId(it) } ?: RunId(UUID.randomUUID().toString())
        if (item.runId == null) registerQueued(runId, sessionId, item.source)
        val prepared = item.preparedRequest
        if (prepared != null) return runId to prepared
        return runId to TurnRequest.Send(
            sessionId = sessionId,
            input = item.parts ?: rebuildParts(item),
            source = item.source,
            // 确定性用户行 id（q_ + inbox id）：崩溃后重投走 upsert 幂等，与插话落地（landSteer）同一把刀
            inboxUserId = inboxRowId(item.id),
            automationTaskId = item.automationTaskId,
            useFrozenAutomationConfig = item.useFrozenAutomationConfig,
            context = item.context,
        )
    }

    // cancel 用：按排队号从 inbox 摘除 busy 路由项；命中则记 CANCELLED 并完成 await 句柄。
    fun cancelInboxQueued(runId: RunId): Boolean {
        val rec = records[runId] ?: return false
        if (rec.state != RunState.QUEUED) return false
        if (inboxFor(rec.sessionId).removeByRunId(runId.value) == null) return false
        records[runId] = rec.copy(state = RunState.CANCELLED)
        store.saveRun(records.getValue(runId))
        done.remove(runId)?.complete(Unit)
        publish(rec.sessionId)
        return true
    }

    fun registerQueued(sessionId: String, source: RunSource, reservedRun: RunId? = null): RunId =
        (reservedRun ?: RunId(UUID.randomUUID().toString())).also { registerQueued(it, sessionId, source) }

    private fun registerQueued(runId: RunId, sessionId: String, source: RunSource) {
        records[runId] = RunRecord(runId, sessionId, source, RunState.QUEUED, now())
        store.saveRun(records.getValue(runId))
        done[runId] = CompletableDeferred()
    }

    // 兜底重建：原始 parts 缺失（重启恢复的存量项）时由 PromptMessage 还原（Text+Image）。
    private fun PendingInput.isEmpty(): Boolean =
        parts.isNullOrEmpty() && message.texts.isEmpty() && message.images.isEmpty()

    private fun rebuildParts(item: PendingInput): List<ChatMessagePart> =
        item.message.texts.map { ChatMessagePart.Text(it) } +
            item.message.images.map { ChatMessagePart.Image(it.url) }
    fun view(sessionId: String, interrupted: Boolean): SessionView {
        val running = active[sessionId]
        val queued = queues[sessionId]?.size ?: 0
        val rec = running?.let { records[it] }
        return SessionView(
            sessionId = sessionId,
            state = when {
                running != null -> SessionState.RUNNING
                queued > 0 -> SessionState.QUEUED
                else -> SessionState.IDLE
            },
            activeRunId = running,
            queued = queued,
            activeTurn = rec?.turn ?: 0,
            activeStep = rec?.step ?: 0,
            activeSource = rec?.source,
            interrupted = running == null && interrupted,
        )
    }
}
