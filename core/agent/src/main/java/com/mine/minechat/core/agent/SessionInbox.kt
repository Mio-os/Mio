package com.mine.minechat.core.agent

import com.mine.minechat.core.model.PromptMessage
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 排队条目（对外快照）：id + 预览文本（供输入区渲染排队栏）。 */
data class InboxTurn(val id: String, val preview: String)

/** 待发插话（对外快照，= `nextStep` 档）：输入区据此显示「已就绪，下一步插入」。 */
data class InboxSteer(val id: String, val preview: String)

/** 待送达输入的类别：插话（立即，步边界生效）/ 排队（等整轮收口）。 */
enum class PendingKind { STEER, TURN }

/**
 * 领取口径（对齐 DSH `ReactLoopInbox.claim(target)`）：
 * - [STEP]：只取 `nextStep`（步边界，当前轮内立即生效）；
 * - [TURN]：取全部 `nextStep` + `nextTurn` 的**一条**（整轮收口边界）。
 */
enum class ClaimTarget { STEP, TURN }

/** 待送达的一条输入：同一条持久化通道，但住在两个档位之一。 */
data class PendingInput(
    val id: String,
    val kind: PendingKind,
    val preview: String,
    val message: PromptMessage,
)

/**
 * 会话级**双档待送达队列**（对齐 DSH `ReactLoopInbox` 的 `next-step` / `next-turn`）：
 *
 * - **`nextStep`（立即插话）**：每个**步边界**被循环取走、并入本步输入 ⇒ 不等整轮；
 * - **`nextTurn`（排队）**：本轮**完整**收口后由宿主取**一条**，作为新用户消息开新一轮。
 *
 * 两者是**两个独立档位**（不是一条队列的两个 kind）——这正是「立即」与「等整轮」的分水岭。
 * DSH 原文：`claim(target)` 永远清空 `next-step`，只有 `target === "next-turn"` 才多取一条
 * `next-turn`（`dsh-agent-loop/lib/index.js:102-110`）。
 *
 * 由内核持有、按会话常驻：还在档位里 = 可撤回/可改；已被 `claim` 取走 = 已生效。
 */
class SessionInbox(
    /** P2：每次变更后的全量快照回调（内核用于落盘）；null = 不持久化。 */
    private val onMutated: ((List<PendingInput>) -> Unit)? = null,
) {

    /** 立即档：步边界生效（FIFO）。 */
    private val nextStep = CopyOnWriteArrayList<PendingInput>()

    /** 排队档：整轮收口后逐条生效（FIFO）。 */
    private val nextTurn = CopyOnWriteArrayList<PendingInput>()

    private val seq = AtomicLong(0)
    private val _steers = MutableStateFlow<List<InboxSteer>>(emptyList())
    private val _turns = MutableStateFlow<List<InboxTurn>>(emptyList())

    /** 立即档快照（`nextStep`）。 */
    val steers: StateFlow<List<InboxSteer>> = _steers.asStateFlow()

    /** 排队档快照（`nextTurn`）。 */
    val turns: StateFlow<List<InboxTurn>> = _turns.asStateFlow()

    /** 投一条**立即插话**（步边界生效）。 */
    fun offerSteer(message: PromptMessage, preview: String): String =
        offer(PendingKind.STEER, nextStep, message, preview)

    /** 投一条**排队**（整轮收口后生效）。 */
    fun offerTurn(message: PromptMessage, preview: String): String =
        offer(PendingKind.TURN, nextTurn, message, preview)

    private fun offer(
        kind: PendingKind,
        target: MutableList<PendingInput>,
        message: PromptMessage,
        preview: String,
    ): String {
        val id = (if (kind == PendingKind.STEER) "s" else "t") + seq.incrementAndGet()
        target.add(PendingInput(id, kind, preview, message))
        publish()
        return id
    }

    /** 撤回一条；false = 已被取走（收不回来）。 */
    fun removeSteer(id: String): Boolean = remove(id)

    fun removeTurn(id: String): Boolean = remove(id)

    private fun remove(id: String): Boolean {
        val removed = nextStep.removeAll { it.id == id } or nextTurn.removeAll { it.id == id }
        if (removed) publish()
        return removed
    }

    /**
     * **原位改写**一条尚未被取走的输入（DSH `replace`）：改文案/附件而不动档位与顺序。
     * false = 已被取走。
     */
    fun replace(id: String, message: PromptMessage, preview: String): Boolean {
        val indexStep = nextStep.indexOfFirst { it.id == id }
        if (indexStep >= 0) {
            nextStep[indexStep] = nextStep[indexStep].copy(message = message, preview = preview)
            publish()
            return true
        }
        val indexTurn = nextTurn.indexOfFirst { it.id == id }
        if (indexTurn >= 0) {
            nextTurn[indexTurn] = nextTurn[indexTurn].copy(message = message, preview = preview)
            publish()
            return true
        }
        return false
    }

    /**
     * **升级为立即插话**（栏上点 ↑）：把一条排队项从 `nextTurn` 挪到 `nextStep`，
     * 在**当前轮的下一个步边界**生效。位置 = `nextStep` 尾部（保持既有顺序语义）。
     * false = 不在排队档里。
     */
    fun promote(id: String): Boolean {
        val index = nextTurn.indexOfFirst { it.id == id }
        if (index < 0) return false
        val item = nextTurn.removeAt(index)
        nextStep.add(item.copy(kind = PendingKind.STEER))
        publish()
        return true
    }

    /**
     * 领取待送达输入（对齐 DSH `claim`）：
     * - [ClaimTarget.STEP]  → 取走**全部** `nextStep`（步边界：立即插话当场生效）；
     * - [ClaimTarget.TURN]  → 同上，再**多取一条** `nextTurn`（整轮收口：开新一轮）。
     *
     * 返回顺序 = `nextStep` 在前、`nextTurn` 那条在后（与 DSH 逐字一致）。
     */
    fun claim(target: ClaimTarget): List<PendingInput> {
        val claimed = mutableListOf<PendingInput>()
        // 先全取立即档（CopyOnWriteArrayList：取出后整体清空）
        if (nextStep.isNotEmpty()) {
            claimed += nextStep.toList()
            nextStep.clear()
        }
        if (target == ClaimTarget.TURN && nextTurn.isNotEmpty()) {
            claimed += nextTurn.removeAt(0)
        }
        if (claimed.isNotEmpty()) publish()
        return claimed
    }

    /**
     * 取**一条**待送达输入（宿主送达用）：立即档优先，其次排队档。
     *
     * 为什么不是一次取光：每条各自成为一条用户消息、各开一轮——同时发出会并发开多轮
     * （第二条会被当成新轮的插话）。逐条送达由「每一轮收口后再取一条」保证串行。
     */
    fun takeNext(): PendingInput? {
        val next = when {
            nextStep.isNotEmpty() -> nextStep.removeAt(0)
            nextTurn.isNotEmpty() -> nextTurn.removeAt(0)
            else -> return null
        }
        publish()
        return next
    }

    /** 是否还有任一档待发。 */
    fun hasPending(): Boolean = nextStep.isNotEmpty() || nextTurn.isNotEmpty()

    fun hasSteer(): Boolean = nextStep.isNotEmpty()

    fun hasTurn(): Boolean = nextTurn.isNotEmpty()

    /**
     * P2：启动恢复——按原档位放回，并把 [seq] 抬到已恢复 id 之后（防新入队 id 撞车）。
     * 持久化只有一份扁平快照，档位由 [PendingInput.kind] 复原。
     */
    fun restore(items: List<PendingInput>) {
        if (items.isEmpty()) return
        items.forEach { item ->
            if (item.kind == PendingKind.STEER) nextStep.add(item) else nextTurn.add(item)
            val n = item.id.drop(1).toLongOrNull()
            if (n != null) seq.updateAndGet { current -> maxOf(current, n) }
        }
        publish()
    }

    private fun publish() {
        val all = nextStep.toList() + nextTurn.toList()
        _steers.value = nextStep.map { InboxSteer(it.id, it.preview) }
        _turns.value = nextTurn.map { InboxTurn(it.id, it.preview) }
        onMutated?.invoke(all)
    }
}
