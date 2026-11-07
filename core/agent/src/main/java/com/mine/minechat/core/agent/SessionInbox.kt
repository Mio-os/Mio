package com.mine.minechat.core.agent

import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.PromptMessage
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// 排队条目对外快照：id + 预览文本（输入区渲染排队栏）。
data class InboxTurn(val id: String, val preview: String)

// 待发插话对外快照（立即档）：输入区据此显示「已就绪」。
data class InboxSteer(val id: String, val preview: String)

// 待送达输入的类别：插话（立即）/ 排队（等整轮收口）。
enum class PendingKind { STEER, TURN }

// 领取口径：STEP 只取立即档；TURN 取全部立即档 + 排队档一条。
enum class ClaimTarget { STEP, TURN }

// 待送达的一条输入：住在两个档位之一。
data class PendingInput(
    val id: String,
    val kind: PendingKind,
    val preview: String,
    val message: PromptMessage,
    // 原始 UI parts（含 Document 附件卡）；null = 送达方由 message 重建（Text+Image）。
    val parts: List<ChatMessagePart>? = null,
)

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

    private val seq = AtomicLong(0)
    private val _steers = MutableStateFlow<List<InboxSteer>>(emptyList())
    private val _turns = MutableStateFlow<List<InboxTurn>>(emptyList())

    // 立即档快照。
    val steers: StateFlow<List<InboxSteer>> = _steers.asStateFlow()

    // 排队档快照。
    val turns: StateFlow<List<InboxTurn>> = _turns.asStateFlow()

    // 投一条立即插话（步边界生效）。
    fun offerSteer(message: PromptMessage, preview: String, parts: List<ChatMessagePart>? = null): String =
        offer(PendingKind.STEER, nextStep, message, preview, parts)

    // 投一条排队（整轮收口后生效）。
    fun offerTurn(message: PromptMessage, preview: String, parts: List<ChatMessagePart>? = null): String =
        offer(PendingKind.TURN, nextTurn, message, preview, parts)

    private fun offer(
        kind: PendingKind,
        target: MutableList<PendingInput>,
        message: PromptMessage,
        preview: String,
        parts: List<ChatMessagePart>?,
    ): String {
        val id = (if (kind == PendingKind.STEER) "s" else "t") + seq.incrementAndGet()
        target.add(PendingInput(id, kind, preview, message, parts))
        publish()
        return id
    }

    // 撤回一条；false = 已被取走。
    fun removeSteer(id: String): Boolean = remove(id)

    fun removeTurn(id: String): Boolean = remove(id)

    private fun remove(id: String): Boolean {
        val removed = nextStep.removeAll { it.id == id } or nextTurn.removeAll { it.id == id }
        if (removed) publish()
        return removed
    }

    // 原位改写一条尚未被取走的输入（不动档位与顺序）；false = 已被取走。
    fun replace(id: String, message: PromptMessage, preview: String, parts: List<ChatMessagePart>? = null): Boolean {
        val indexStep = nextStep.indexOfFirst { it.id == id }
        if (indexStep >= 0) {
            nextStep[indexStep] = nextStep[indexStep].copy(message = message, preview = preview, parts = parts)
            publish()
            return true
        }
        val indexTurn = nextTurn.indexOfFirst { it.id == id }
        if (indexTurn >= 0) {
            nextTurn[indexTurn] = nextTurn[indexTurn].copy(message = message, preview = preview, parts = parts)
            publish()
            return true
        }
        return false
    }

    // 升级为立即插话：把一条排队项挪到立即档尾部，下一个步边界生效；false = 不在排队档里。
    fun promote(id: String): Boolean {
        val index = nextTurn.indexOfFirst { it.id == id }
        if (index < 0) return false
        val item = nextTurn.removeAt(index)
        nextStep.add(item.copy(kind = PendingKind.STEER))
        publish()
        return true
    }

    // 领取：STEP 取走全部立即档；TURN 再多取一条排队。顺序 = 立即档在前、排队那条在后。
    fun claim(target: ClaimTarget): List<PendingInput> {
        val claimed = mutableListOf<PendingInput>()
        // 先全取立即档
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

    // 取一条待送达输入（宿主送达用，逐条串行开轮）：立即档优先，其次排队档。
    fun takeNext(): PendingInput? {
        val next = when {
            nextStep.isNotEmpty() -> nextStep.removeAt(0)
            nextTurn.isNotEmpty() -> nextTurn.removeAt(0)
            else -> return null
        }
        publish()
        return next
    }

    // 是否还有任一档待发。
    fun hasPending(): Boolean = nextStep.isNotEmpty() || nextTurn.isNotEmpty()

    fun hasSteer(): Boolean = nextStep.isNotEmpty()

    fun hasTurn(): Boolean = nextTurn.isNotEmpty()

    // 启动恢复：按 kind 放回原档位，并把 seq 抬到已恢复 id 之后防撞车。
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
