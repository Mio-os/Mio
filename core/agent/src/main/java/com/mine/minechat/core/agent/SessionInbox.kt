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

/**
 * 一条待跑的「下一轮」（甲-1：**存闭包而不是泛型输入**）。
 *
 * 为什么是闭包：队列要跨 run 存活，而 run 的输入类型是消费方定义的（聊天 = TurnJob）。
 * 把"怎么跑这一轮"封在闭包里，队列就不必泛型化，内核也就不耦合业务输入类型。
 * 代价：内核只知道"要跑一个动作"——这正是甲-3（内核知道 turn/step）以后要补的。
 */
data class PendingTurn(
    val id: String,
    val preview: String,
    val run: suspend () -> Unit,
)

/**
 * 会话级**消息队列**（甲-1，非泛型）：
 *
 * | 队列 | 装什么 | 何时生效 |
 * |---|---|---|
 * | steer | [PromptMessage] | 当前回合的下一个步边界（收口前到达则再跑一步） |
 * | turn | [PendingTurn]（闭包） | 本回合收口后自动开下一轮 |
 *
 * 由内核持有、按会话常驻 —— **不随单轮循环死亡**，所以撤回有权威状态：
 * 还在 [steers] 里 = 可撤；已被 [drainStep] 取走 = 已发出、收不回来。
 */
class SessionInbox {

    private val stepQueue = ConcurrentLinkedQueue<Pair<String, PromptMessage>>()
    private val turnQueue = ConcurrentLinkedQueue<PendingTurn>()
    private val seq = AtomicLong(0)
    private val _steers = MutableStateFlow<List<InboxSteer>>(emptyList())
    private val _turns = MutableStateFlow<List<InboxTurn>>(emptyList())

    /** 尚未被消费的插话快照。 */
    val steers: StateFlow<List<InboxSteer>> = _steers.asStateFlow()

    /** 排队中的下一轮快照。 */
    val turns: StateFlow<List<InboxTurn>> = _turns.asStateFlow()

    fun offerSteer(message: PromptMessage, preview: String): String {
        val id = "s" + seq.incrementAndGet()
        stepQueue.add(id to message)
        _steers.value = _steers.value + InboxSteer(id, preview)
        return id
    }

    /** 撤回；false = 已被取走（收不回来）。 */
    fun removeSteer(id: String): Boolean {
        val removed = stepQueue.removeIf { it.first == id }
        if (removed) _steers.value = _steers.value.filterNot { it.id == id }
        return removed
    }

    fun drainStep(): List<PromptMessage> {
        val drained = mutableListOf<Pair<String, PromptMessage>>()
        while (true) drained.add(stepQueue.poll() ?: break)
        if (drained.isEmpty()) return emptyList()
        val ids = drained.map { it.first }.toSet()
        _steers.value = _steers.value.filterNot { it.id in ids }
        return drained.map { it.second }
    }

    fun offerTurn(preview: String, run: suspend () -> Unit): String {
        val id = "t" + seq.incrementAndGet()
        turnQueue.add(PendingTurn(id, preview, run))
        _turns.value = turnQueue.map { InboxTurn(it.id, it.preview) }
        return id
    }

    fun removeTurn(id: String): Boolean {
        val removed = turnQueue.removeIf { it.id == id }
        if (removed) _turns.value = turnQueue.map { InboxTurn(it.id, it.preview) }
        return removed
    }

    fun drainTurn(): PendingTurn? {
        val head = turnQueue.poll() ?: return null
        _turns.value = turnQueue.map { InboxTurn(it.id, it.preview) }
        return head
    }

    fun hasSteer(): Boolean = stepQueue.isNotEmpty()

    fun hasTurn(): Boolean = turnQueue.isNotEmpty()
}