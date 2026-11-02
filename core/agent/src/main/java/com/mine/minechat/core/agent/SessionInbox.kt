package com.mine.minechat.core.agent

import com.mine.minechat.core.model.PromptMessage
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 排队条目（对外快照）：id + 预览文本（供输入区渲染「N 条排队消息」）。 */
data class InboxTurn(val id: String, val preview: String)

/** 待发插话（对外快照）：生成中输入区据此在「↑ 插话」与「↓ 取消插话」间切换。 */
data class InboxSteer(val id: String, val preview: String)

/** 待送达输入的类别：插话（↑）/ 排队（长按）。两者**同一条队列**，按入队顺序逐条送达。 */
enum class PendingKind { STEER, TURN }

/** 待送达的一条输入（消息 2 的原料）：同一条队列、同一个消费者（宿主送达口）。 */
data class PendingInput(
    val id: String,
    val kind: PendingKind,
    val preview: String,
    val message: PromptMessage,
)

/**
 * 会话级**待送达队列**（next-turn 语义，用户拍板 2026-11-02 二拍）：
 *
 * - 插话（[offerSteer]）与排队（[offerTurn]）**同一条队列**：入队顺序 = 送达顺序；
 * - 循环**只入不出**（绝不注入当前回合）；宿主在本轮完整收口后 [takeNext] **一条**，
 *   走正常发送链路变成新用户消息（＝消息 2 新开一轮）；
 * - 由内核持有、按会话常驻 —— 不随单轮循环死亡，撤回有权威状态：
 *   还在 [steers]/[turns] 里 = 可撤；已被 [takeNext] 取走 = 已送达、收不回来。
 */
class SessionInbox(
    /** P2：每次队列变更后的全量快照回调（内核用于落盘）；null = 不持久化。 */
    private val onMutated: ((List<PendingInput>) -> Unit)? = null,
) {

    private val queue = ConcurrentLinkedQueue<PendingInput>()
    private val seq = AtomicLong(0)
    private val _steers = MutableStateFlow<List<InboxSteer>>(emptyList())
    private val _turns = MutableStateFlow<List<InboxTurn>>(emptyList())

    /** 尚未送达的插话快照（输入区「↑/↓」状态机数据源）。 */
    val steers: StateFlow<List<InboxSteer>> = _steers.asStateFlow()

    /** 排队中的快照（输入框上方「N 条排队消息」数据源）。 */
    val turns: StateFlow<List<InboxTurn>> = _turns.asStateFlow()

    fun offerSteer(message: PromptMessage, preview: String): String = offer(PendingKind.STEER, message, preview)

    fun offerTurn(message: PromptMessage, preview: String): String = offer(PendingKind.TURN, message, preview)

    private fun offer(kind: PendingKind, message: PromptMessage, preview: String): String {
        val id = (if (kind == PendingKind.STEER) "s" else "t") + seq.incrementAndGet()
        queue.add(PendingInput(id, kind, preview, message))
        publish()
        return id
    }

    /** 撤回；false = 已被送达（收不回来）。 */
    fun removeSteer(id: String): Boolean = remove(id)

    fun removeTurn(id: String): Boolean = remove(id)

    private fun remove(id: String): Boolean {
        val removed = queue.removeIf { it.id == id }
        if (removed) publish()
        return removed
    }

    /** 取**一条**待送达输入（FIFO；插话与排队同一顺序）；null = 空。 */
    fun takeNext(): PendingInput? {
        val next = queue.poll() ?: return null
        publish()
        return next
    }

    /**
     * P2：启动恢复——把落盘的待送达项按原序放回队列。
     * 同时把 [seq] 抬到已恢复 id 之后，避免新入队 id 撞车（否则撤回会命中错条目）。
     */
    fun restore(items: List<PendingInput>) {
        if (items.isEmpty()) return
        items.forEach { item ->
            queue.add(item)
            val n = item.id.drop(1).toLongOrNull()
            if (n != null) seq.updateAndGet { current -> maxOf(current, n) }
        }
        publish()
    }

    fun hasSteer(): Boolean = queue.any { it.kind == PendingKind.STEER }

    fun hasTurn(): Boolean = queue.any { it.kind == PendingKind.TURN }

    private fun publish() {
        val snapshot = queue.toList()
        _steers.value = snapshot.filter { it.kind == PendingKind.STEER }.map { InboxSteer(it.id, it.preview) }
        _turns.value = snapshot.filter { it.kind == PendingKind.TURN }.map { InboxTurn(it.id, it.preview) }
        onMutated?.invoke(snapshot)
    }
}
