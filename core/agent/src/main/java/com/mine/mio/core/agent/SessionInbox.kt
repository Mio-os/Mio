package com.mine.mio.core.agent

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.RunSource
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// 会话级双档待送达队列：立即档（nextStep，步边界生效）与排队档（nextTurn，整轮收口后取一条）。
// 由内核持有、按会话常驻；还在档位里 = 可撤回/可改，已被 claim 取走 = 已生效。
class SessionInbox(
    // 每次变更后的全量快照回调（内核用于落盘）；null = 不持久化。
    private val onMutated: ((List<PendingInput>) -> Unit)? = null,
) {

    // 立即档：步边界生效（FIFO）。
    private val nextStep = CopyOnWriteArrayList<PendingInput>()

    // 排队档：整轮收口后逐条生效（FIFO）。
    private val nextTurn = CopyOnWriteArrayList<PendingInput>()

    private var claimedReceipts = emptyList<PendingInput>()
    private val _steers = MutableStateFlow<List<InboxSteer>>(emptyList())
    private val _turns = MutableStateFlow<List<InboxTurn>>(emptyList())
    private val _pending = MutableStateFlow<List<PendingInput>>(emptyList())

    // 立即档快照。
    val steers: StateFlow<List<InboxSteer>> = _steers.asStateFlow()

    // 排队档快照。
    val turns: StateFlow<List<InboxTurn>> = _turns.asStateFlow()

    // 输入区详情与状态共用同一快照，立即档在前。
    val pending: StateFlow<List<PendingInput>> = _pending.asStateFlow()

    // 投一条立即插话（步边界生效）。
    fun offerSteer(
        message: PromptMessage,
        preview: String,
        parts: List<ChatMessagePart>? = null,
        source: RunSource = RunSource.USER,
        runId: String? = null,
        context: com.mine.mio.core.model.RunContext = com.mine.mio.core.model.RunContext(),
    ): String = offer(PendingKind.STEER, nextStep, message, preview, parts, source, runId, context = context)

    // 投一条排队（整轮收口后生效）。
    fun offerTurn(
        message: PromptMessage,
        preview: String,
        parts: List<ChatMessagePart>? = null,
        source: RunSource = RunSource.USER,
        runId: String? = null,
        automationTaskId: String? = null,
        context: com.mine.mio.core.model.RunContext = com.mine.mio.core.model.RunContext(),
        useFrozenAutomationConfig: Boolean = false,
        preparedRequest: TurnRequest.Send? = null,
        workspaceBindingId: String? = null,
    ): String = offer(PendingKind.TURN, nextTurn, message, preview, parts, source, runId, automationTaskId, context, useFrozenAutomationConfig, preparedRequest, workspaceBindingId)

    @Synchronized
    private fun offer(
        kind: PendingKind,
        target: MutableList<PendingInput>,
        message: PromptMessage,
        preview: String,
        parts: List<ChatMessagePart>?,
        source: RunSource,
        runId: String?,
        automationTaskId: String? = null,
        context: com.mine.mio.core.model.RunContext = com.mine.mio.core.model.RunContext(),
        useFrozenAutomationConfig: Boolean = false,
        preparedRequest: TurnRequest.Send? = null,
        workspaceBindingId: String? = null,
    ): String {
        val id = (if (kind == PendingKind.STEER) "s_" else "t_") + UUID.randomUUID().toString()
        while (nextStep.size + nextTurn.size >= MAX_PENDING_ITEMS) {
            val dropTurnIdx = nextTurn.indexOfFirst { it.handoffRunId == null }
            if (dropTurnIdx >= 0) {
                nextTurn.removeAt(dropTurnIdx)
            } else if (nextStep.isNotEmpty()) {
                nextStep.removeAt(0)
            } else {
                break
            }
        }
        target.add(PendingInput(id, kind, preview, message, parts, source, runId, automationTaskId, context, useFrozenAutomationConfig, preparedRequest, workspaceBindingId = workspaceBindingId))
        publish()
        return id
    }

    // 撤回一条；false = 已被取走。
    fun removeSteer(id: String): Boolean = remove(id)

    fun removeTurn(id: String): Boolean = remove(id)

    @Synchronized
    private fun remove(id: String): Boolean {
        if (claimedReceipts.any { it.id == id } || nextTurn.any { it.id == id && it.handoffRunId != null }) return false
        val removed = nextStep.removeAll { it.id == id } or nextTurn.removeAll { it.id == id }
        if (removed) publish()
        return removed
    }

    // 原位改写一条尚未被取走的输入（不动档位与顺序）；false = 已被取走。
    @Synchronized
    fun replace(id: String, message: PromptMessage, preview: String, parts: List<ChatMessagePart>? = null): Boolean {
        val indexStep = nextStep.indexOfFirst { it.id == id }
        if (indexStep >= 0) {
            nextStep[indexStep] = nextStep[indexStep].copy(message = message, preview = preview, parts = parts)
            publish()
            return true
        }
        val indexTurn = nextTurn.indexOfFirst { it.id == id && it.handoffRunId == null }
        if (indexTurn >= 0) {
            nextTurn[indexTurn] = nextTurn[indexTurn].copy(message = message, preview = preview, parts = parts)
            publish()
            return true
        }
        return false
    }

    // 升级为立即插话：把一条排队项挪到立即档尾部，下一个步边界生效；false = 不在排队档里。
    @Synchronized
    fun promote(id: String): Boolean {
        val index = nextTurn.indexOfFirst { it.id == id && it.source == RunSource.USER && it.runId == null && it.handoffRunId == null }
        if (index < 0) return false
        val item = nextTurn.removeAt(index)
        nextStep.add(item.copy(kind = PendingKind.STEER))
        publish()
        return true
    }

    // 领取：STEP 取走全部立即档；TURN 再多取一条排队。顺序 = 立即档在前、排队那条在后。
    @Synchronized
    fun claim(target: ClaimTarget): List<PendingInput> {
        val claimed = mutableListOf<PendingInput>()
        // 先全取立即档
        if (nextStep.isNotEmpty()) {
            claimed += nextStep.toList()
            nextStep.clear()
        }
        if (target == ClaimTarget.TURN && nextTurn.firstOrNull()?.availableTurn() == true) {
            claimed += nextTurn.removeAt(0)
        }
        if (claimed.isNotEmpty()) publish()
        return claimed
    }

    // 立即档只读快照（不取走）：两段式领取（persist-then-claim）的读半段——
    // 落库成功前条目留在档，崩溃后仍在持久化队列里，不丢文本（对齐 ZCode persistUserPrompt-then-history）。
    fun peekSteers(): List<PendingInput> = nextStep.toList()

    // 两段式领取的确认半段：按 id 移除已落库条目（中途被 UI 撤回的 id 静默跳过）。
    @Synchronized
    fun confirmSteers(items: List<PendingInput>) {
        if (items.isEmpty()) return
        val ids = items.mapTo(mutableSetOf()) { it.id }
        if (nextStep.removeAll { it.id in ids }) publish()
    }

    // 取一条待送达输入（宿主送达用，逐条串行开轮）：立即档优先，其次排队档。
    @Synchronized
    fun takeNext(): PendingInput? {
        val next = when {
            nextStep.isNotEmpty() -> nextStep.removeAt(0)
            nextTurn.firstOrNull()?.availableTurn() == true -> nextTurn.removeAt(0)
            else -> return null
        }
        publish()
        return next
    }

    @Synchronized
    fun takeNextForRun(): InboxDelivery? {
        val next = nextStep.firstOrNull() ?: nextTurn.firstOrNull() ?: return null
        if (next.kind == PendingKind.RECEIPT || (next.kind == PendingKind.TURN && next.source == RunSource.USER)) {
            val receipts = claimReceipts()
            if (receipts.isNotEmpty()) return InboxDelivery(receipts.first(), receipts)
        }
        return takeNext()?.let { InboxDelivery(it) }
    }

    private fun PendingInput.availableTurn() = kind == PendingKind.TURN && handoffRunId == null

    @Synchronized
    fun reserveUserTurn(id: String, newRunId: String, onReserved: (PendingInput) -> Unit): Boolean {
        val index = nextTurn.indexOfFirst { it.id == id && it.availableTurn() && it.source == RunSource.USER }
        if (index < 0) return false
        val item = nextTurn[index]
        if (!item.hasContent()) return false
        val reserved = item.copy(handoffRunId = item.runId ?: newRunId)
        nextTurn[index] = reserved
        onReserved(reserved)
        publish()
        return true
    }

    @Synchronized
    fun finishUserTurn(item: PendingInput, started: Boolean) {
        val index = nextTurn.indexOfFirst { it.id == item.id && it.handoffRunId == item.handoffRunId }
        check(index >= 0 && item.handoffRunId != null)
        if (started) nextTurn.removeAt(index) else nextTurn[index] = item.copy(handoffRunId = null)
        publish()
    }

    // 撤下并取回一条（修改用：原文 parts 回填输入框）；已被取走 = null。
    @Synchronized
    fun removeAndGet(id: String): PendingInput? {
        val editable = { item: PendingInput -> item.id == id && item.source == RunSource.USER && item.runId == null }
        return extract(nextStep, editable) ?: extract(nextTurn, editable)
    }

    // 按内核排队号摘一条（cancel 用：busy 时 Send 经内核路由入队的项）。
    @Synchronized
    fun removeByRunId(runId: String): PendingInput? =
        extract(nextStep) { it.runId == runId } ?: extract(nextTurn) { it.runId == runId }

    private fun extract(list: MutableList<PendingInput>, matches: (PendingInput) -> Boolean): PendingInput? {
        val index = list.indexOfFirst { it.handoffRunId == null && matches(it) }
        if (index < 0) return null
        val item = list.removeAt(index)
        publish()
        return item
    }

    @Synchronized
    fun dropIf(predicate: (PendingInput) -> Boolean): List<PendingInput> {
        val dropped = nextTurn.filter { it.handoffRunId == null && predicate(it) }
        if (dropped.isNotEmpty()) {
            nextTurn.removeAll(dropped.toSet())
            publish()
        }
        return dropped
    }

    // 是否还有任一档待发。
    fun hasPending(): Boolean = nextStep.isNotEmpty() || nextTurn.isNotEmpty()

    fun hasSteer(): Boolean = nextStep.isNotEmpty()

    fun hasTurn(): Boolean = nextTurn.isNotEmpty()

    // 启动恢复：按 kind 放回原档位，保留原条目 id 以维持重启后重投幂等。
    @Synchronized
    fun restore(items: List<PendingInput>, handoffStarted: (PendingInput) -> Boolean = { false }) {
        if (items.isEmpty()) return
        items.forEach { saved ->
            val item = if (saved.handoffRunId != null) {
                if (handoffStarted(saved)) return@forEach
                saved.copy(handoffRunId = null)
            } else if (saved.kind == PendingKind.TURN && saved.source == RunSource.SUBAGENT) {
                saved.copy(kind = PendingKind.RECEIPT)
            } else saved
            if (item.kind == PendingKind.STEER) nextStep.add(item) else nextTurn.add(item)
        }
        publish()
    }

    @Synchronized
    fun offerReceipt(id: String, parts: List<ChatMessagePart>, context: com.mine.mio.core.model.RunContext = com.mine.mio.core.model.RunContext()) {
        if (nextTurn.any { it.id == id }) return
        nextTurn.add(PendingInput(id, PendingKind.RECEIPT, pendingInputPreview(parts),
            pendingInputMessage(parts), parts, RunSource.SUBAGENT, context = context.continuation()))
        publish()
    }

    // 已领取的条目留在持久化快照，写入消息链后才确认。
    @Synchronized
    fun claimReceipts(all: Boolean = false, context: com.mine.mio.core.model.RunContext? = null,
        requiredIds: Set<String> = emptySet()): List<PendingInput> {
        if (nextTurn.isEmpty()) return emptyList()
        val receipts = nextTurn.filter { it.kind == PendingKind.RECEIPT }
        val expected = context ?: receipts.firstOrNull()?.context ?: return emptyList()
        claimedReceipts = if (all) receipts else {
            val prefix = receipts.takeWhile { it.context.compatible(expected) }
            // 前方若有其他任务的回执，只允许当前 run 明确依赖的执行越过它。
            if (requiredIds.isEmpty() || prefix.size == receipts.size) prefix else {
                prefix + receipts.subList(prefix.size, receipts.size).filter { it.id in requiredIds && it.context.compatible(expected) }
            }
        }
        if (claimedReceipts.isNotEmpty()) _pending.value = _pending.value - claimedReceipts.toSet()
        return claimedReceipts
    }

    @Synchronized
    fun finishReceipts(persisted: Boolean): Boolean {
        if (claimedReceipts.isEmpty()) return false
        if (persisted) nextTurn.removeAll(claimedReceipts.toSet())
        claimedReceipts = emptyList()
        publish()
        return true
    }

    private fun publish() {
        val all = nextStep.toList() + nextTurn.toList()
        onMutated?.invoke(all)
        _steers.value = nextStep.map { InboxSteer(it.id, it.preview) }
        _turns.value = nextTurn.map { InboxTurn(it.id, it.preview) }
        _pending.value = all - claimedReceipts.toSet()
    }

    companion object {
        const val MAX_PENDING_ITEMS = 64
    }
}
