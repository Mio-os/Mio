package com.mine.minechat.core.kernel

import com.mine.minechat.core.agent.PendingInput
import com.mine.minechat.core.agent.SessionInbox
import com.mine.minechat.core.agent.TurnRequest
import com.mine.minechat.core.agent.inboxRowId
import com.mine.minechat.core.agent.pendingInputMessage
import com.mine.minechat.core.agent.pendingInputPreview
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.RunContext
import com.mine.minechat.core.model.RunSource
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred

// 忙会话的待发输入进入会话收件箱。队首选择、运行登记与启动共用内核锁。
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
    private val wire: (RunRecord, String) -> Unit = { _, _ -> },
) {

    // Stop 或进程恢复后的显式发信保留恢复交接；普通排队发送各自开轮。
    fun prepareResume(request: TurnRequest): TurnRequest = if (request is TurnRequest.Send && request.context.userInitiated) {
        request.copy(receipts = inboxFor(request.sessionId).claimReceipts(all = true))
    } else request

    fun busy(sessionId: String, includeQueued: Boolean = true): Boolean =
        active[sessionId] != null || (includeQueued && queues[sessionId]?.isNotEmpty() == true)

    // ---- 待发队列挂起位（C1，ZCode held 语义：用户停止 ⇒ 队列保留等显式继续） ----

    // 解除 Stop 必须来自这次受信发送预约，来源字段与回执身份均不具备恢复发送权。
    fun admit(request: TurnRequest): Boolean {
        val preparedHere = request is TurnRequest.Send && request.prepareUser != null
        val ownedSlot = releaseSend(request.sessionId, request.replyId)
        if (request.context.userInitiated && (preparedHere || ownedSlot)) release(request.sessionId)
        return ownedSlot
    }

    private val reservedSends = mutableMapOf<String, String>()
    private data class Handoff(val owner: RunId, val input: PendingInput)
    private val handoffs = mutableMapOf<String, Handoff>()

    fun reserveSend(sessionId: String, token: String): Boolean =
        sessionId !in handoffs && (!busy(sessionId) || isHeld(sessionId)) && reservedSends.putIfAbsent(sessionId, token) == null

    fun reserved(sessionId: String): Boolean = sessionId in reservedSends || sessionId in handoffs

    fun reserveHandoff(sessionId: String, owner: RunId, pendingId: String): Boolean {
        if (reserved(sessionId) || isHeld(sessionId)) return false
        return inboxFor(sessionId).reserveUserTurn(pendingId, UUID.randomUUID().toString()) {
            handoffs[sessionId] = Handoff(owner, it)
        }
    }

    fun selectedInput(sessionId: String, owner: RunId) = handoffs[sessionId]?.takeIf { it.owner == owner }?.input

    fun finishHandoff(sessionId: String, started: Boolean) {
        val handoff = handoffs.remove(sessionId) ?: return
        inboxFor(sessionId).finishUserTurn(handoff.input, started)
    }

    fun ownsSend(sessionId: String, token: String): Boolean = reservedSends[sessionId] == token

    fun cancelReservedSend(sessionId: String) { reservedSends.remove(sessionId) }

    fun releaseSend(sessionId: String, token: String?): Boolean =
        token != null && reservedSends.remove(sessionId, token)

    private val drainHeld: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    // 用户停止时置位：驱动器收口不再自动续跑（finish 里读）。
    fun hold(sessionId: String) {
        drainHeld.add(sessionId)
        finishHandoff(sessionId, started = false)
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
        finishHandoff(sessionId, started = false)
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

    // 普通输入到达和前轮收口共用取件顺序。可立即开轮且没有在先的收件时，直接启动用户输入。
    fun nextRun(sessionId: String, available: Boolean, userInput: List<ChatMessagePart>?): Pair<RunId, TurnRequest>? {
        if (userInput != null) {
            val inbox = inboxFor(sessionId)
            val context = RunContext.user(sessionId)
            if (available && !inbox.hasPending()) {
                val request = TurnRequest.Send(sessionId, userInput, RunSource.USER, context = context)
                return registerQueued(sessionId, request.source) to request
            }
            inbox.offerTurn(pendingInputMessage(userInput), pendingInputPreview(userInput), userInput, context = context)
        }
        if (!available) return null
        return takeInboxNext(sessionId) ?: queues[sessionId]?.pollFirst()
    }

    private fun takeInboxNext(sessionId: String): Pair<RunId, TurnRequest.Send>? {
        val inbox = inboxFor(sessionId)
        var delivery = inbox.takeNextForRun() ?: return null
        while (delivery.receipts.isEmpty() && !delivery.input.hasContent()) {
            delivery = inbox.takeNextForRun() ?: return null
        }
        if (delivery.receipts.isNotEmpty()) {
            return registerQueued(sessionId, RunSource.SUBAGENT) to
                TurnRequest.Send(sessionId, emptyList(), RunSource.SUBAGENT, receipts = delivery.receipts, context = delivery.input.context.continuation())
        }
        return runForInput(sessionId, delivery.input)
    }

    fun runForInput(sessionId: String, item: PendingInput): Pair<RunId, TurnRequest.Send> {
        val runId = RunId(item.runId ?: item.handoffRunId ?: UUID.randomUUID().toString())
        if (item.runId == null) registerQueued(runId, sessionId, item.source)
        val prepared = item.preparedRequest
        if (prepared != null) return runId to prepared
        return runId to TurnRequest.Send(
            sessionId = sessionId,
            input = item.parts ?: rebuildParts(item),
            source = item.source,
            // 排队和上提使用相同的稳定行 ID，供恢复投递复用。
            inboxUserId = inboxRowId(item.id),
            automationTaskId = item.automationTaskId,
            useFrozenAutomationConfig = item.useFrozenAutomationConfig,
            context = item.context,
        )
    }

    // 按排队号撤销尚未开轮的请求，并完成原 await 句柄。
    fun cancelQueued(runId: RunId): Boolean {
        val rec = records[runId] ?: return false
        if (rec.state != RunState.QUEUED) return false
        if (inboxFor(rec.sessionId).removeByRunId(runId.value) == null &&
            queues[rec.sessionId]?.removeIf { it.first == runId } != true) return false
        records[runId] = rec.copy(state = RunState.CANCELLED)
        wire(records.getValue(runId), "run/end")
        store.saveRun(records.getValue(runId))
        done.remove(runId)?.complete(Unit)
        publish(rec.sessionId)
        return true
    }

    fun restoreInbox(sessionId: String, items: List<PendingInput>) {
        inboxFor(sessionId).restore(items) { item ->
            val record = records[RunId(checkNotNull(item.handoffRunId))]
            record?.sessionId == sessionId && record.handoffInputId == item.id
        }
    }

    fun registerQueued(sessionId: String, source: RunSource, reservedRun: RunId? = null): RunId =
        (reservedRun ?: RunId(UUID.randomUUID().toString())).also { registerQueued(it, sessionId, source) }

    private fun registerQueued(runId: RunId, sessionId: String, source: RunSource) {
        records[runId] = RunRecord(runId, sessionId, source, RunState.QUEUED, now())
        wire(records.getValue(runId), "run/queued")
        store.saveRun(records.getValue(runId))
        done[runId] = CompletableDeferred()
    }

    // 兜底重建：原始 parts 缺失（重启恢复的存量项）时由 PromptMessage 还原（Text+Image）。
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
