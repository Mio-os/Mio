package com.mine.mio.core.kernel

import com.mine.mio.core.agent.PendingInput
import com.mine.mio.core.agent.SessionInbox
import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.agent.inboxRowId
import com.mine.mio.core.agent.pendingInputMessage
import com.mine.mio.core.agent.pendingInputPreview
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.RunContext
import com.mine.mio.core.model.RunSource
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred

// 会话调度路由与统一邮箱取件（AgentKernel 内部件；全部状态收敛到 SessionSlot，由内核临界区锁保护）。
internal class KernelTurnRouting(
    private val slots: ConcurrentHashMap<String, SessionSlot>,
    private val records: ConcurrentHashMap<RunId, RunRecord>,
    private val done: ConcurrentHashMap<RunId, CompletableDeferred<Unit>>,
    private val inboxes: ConcurrentHashMap<String, SessionInbox>,
    private val inboxFor: (String) -> SessionInbox,
    private val store: KernelStore,
    private val now: () -> Long,
    private val publish: (String) -> Unit,
    private val wire: (RunRecord, String) -> Unit = { _, _ -> },
) {

    fun slot(sessionId: String): SessionSlot = slots.getOrPut(sessionId) { SessionSlot(sessionId) }

    // 停止或崩溃恢复后的用户显式续发携带滞留回执并标记 resumed=true 供首步触发 RESUME 钩子；普通排队发送各自开轮。
    fun prepareResume(request: TurnRequest): TurnRequest = if (request is TurnRequest.Send && request.context.userInitiated) {
        request.copy(receipts = inboxFor(request.sessionId).claimReceipts(all = true), resumed = true)
    } else request

    fun busy(sessionId: String, includeQueued: Boolean = true): Boolean {
        val s = slots[sessionId] ?: return false
        return s.activeRunId != null || (includeQueued && s.deferredNonSend.isNotEmpty())
    }

    // 仅持有预约槽的请求可消费预约，且原为停止态时须 userInitiated=true 才解除停止态（彻底移除 preparedHere 后门）。
    fun admit(request: TurnRequest): Pair<Boolean, Boolean> =
        slot(request.sessionId).consumePreparing(request.replyId, request.context.userInitiated)

    fun reserveHandoff(sessionId: String, owner: RunId, pendingId: String): Boolean {
        val s = slot(sessionId)
        if (s.mode != SessionMode.RUNNING || s.activeRunId != owner || s.isReserved || s.isSuspended) return false
        return inboxFor(sessionId).reserveUserTurn(pendingId, UUID.randomUUID().toString()) {
            s.reserveHandoff(owner, it)
        }
    }

    fun finishHandoff(sessionId: String, input: PendingInput, started: Boolean) {
        inboxFor(sessionId).finishUserTurn(input, started)
    }

    // 忙/停止态下的 Send（含 workspaceBindingId 后台回投）统一进入会话邮箱，不再伪造 QUEUED 忙态。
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
            workspaceBindingId = request.workspaceBindingId,
        )
        publish(request.sessionId)
        return runId
    }

    // 丢弃旧工作区绑定号对应的后台回投，保留全部用户排队消息；并结算被丢弃项的 RunRecord/await。
    fun dropStaleWorkspaceItems(sessionId: String, currentBindingId: String?) {
        val inbox = inboxes[sessionId] ?: return
        val dropped = inbox.dropIf { it.workspaceBindingId != null && it.workspaceBindingId != currentBindingId }
        if (dropped.isEmpty()) return
        dropped.forEach { item ->
            item.runId?.let { settleCancelledQueued(RunId(it)) }
        }
        publish(sessionId)
    }

    // 普通输入到达和前轮收口共用取件顺序；出队前经 canRunItem 过滤失效项（如已完结的 Goal 续跑）。
    fun nextRun(
        sessionId: String,
        available: Boolean,
        userInput: List<ChatMessagePart>?,
        canRunItem: (PendingInput) -> Boolean = { true },
    ): Pair<RunId, TurnRequest>? {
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
        return takeInboxNext(sessionId, canRunItem) ?: slots[sessionId]?.deferredNonSend?.pollFirst()
    }

    private fun takeInboxNext(sessionId: String, canRunItem: (PendingInput) -> Boolean): Pair<RunId, TurnRequest.Send>? {
        val inbox = inboxes[sessionId] ?: return null
        while (true) {
            val delivery = inbox.takeNextForRun() ?: return null
            if (delivery.receipts.isNotEmpty()) {
                return registerQueued(sessionId, RunSource.SUBAGENT) to
                    TurnRequest.Send(sessionId, emptyList(), RunSource.SUBAGENT, receipts = delivery.receipts, context = delivery.input.context.continuation())
            }
            if (!delivery.input.hasContent() || !canRunItem(delivery.input)) {
                delivery.input.runId?.let { settleCancelledQueued(RunId(it)) }
                continue
            }
            return runForInput(sessionId, delivery.input)
        }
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
            inboxUserId = inboxRowId(item.id),
            automationTaskId = item.automationTaskId,
            useFrozenAutomationConfig = item.useFrozenAutomationConfig,
            workspaceBindingId = item.workspaceBindingId,
            context = item.context,
        )
    }

    // 按排队号撤销尚未开轮的请求，并完成原 await 句柄。
    fun cancelQueued(runId: RunId): Boolean {
        val rec = records[runId] ?: return false
        if (rec.state != RunState.QUEUED) return false
        val removedFromInbox = inboxes[rec.sessionId]?.removeByRunId(runId.value) != null
        val removedFromSlot = slots[rec.sessionId]?.deferredNonSend?.removeIf { it.first == runId } == true
        if (!removedFromInbox && !removedFromSlot) return false
        settleCancelledQueued(runId)
        publish(rec.sessionId)
        return true
    }

    fun settleCancelledQueued(runId: RunId) {
        val rec = records[runId] ?: return
        if (rec.state != RunState.QUEUED) return
        val cancelled = rec.copy(state = RunState.CANCELLED)
        records[runId] = cancelled
        wire(cancelled, "run/end")
        store.saveRun(cancelled)
        done.remove(runId)?.complete(Unit)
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

    private fun rebuildParts(item: PendingInput): List<ChatMessagePart> =
        item.message.texts.map { ChatMessagePart.Text(it) } +
            item.message.images.map { ChatMessagePart.Image(it.url) }

    fun view(sessionId: String): SessionView {
        val s = slots[sessionId]
        val running = s?.activeRunId
        val rec = running?.let { records[it] }
        val pendingCount = (inboxes[sessionId]?.pending?.value?.size ?: 0) + (s?.deferredNonSend?.size ?: 0)
        return SessionView(
            sessionId = sessionId,
            mode = s?.mode ?: SessionMode.IDLE,
            stopReason = s?.stopReason,
            activeRunId = running,
            pendingCount = pendingCount,
            activeTurn = rec?.turn ?: 0,
            activeStep = rec?.step ?: 0,
            activeSource = rec?.source,
        )
    }
}
