package com.mine.minechat.core.agent

import com.mine.minechat.core.model.PromptMessage
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 排队条目的对外快照（id + 预览文本），供输入区渲染「N 条排队消息」。 */
/** 待发插话的对外快照（id + 预览）：生成中输入区据此在「↑ 插话」与「↓ 取消插话」间切换。 */

/**
 * Agent 的**输入邮箱**（M1）：两条队列 = 两种插入语义。
 *
 * | 队列 | 语义 | 何时生效 |
 * |---|---|---|
 * | **步内**（steer） | 插进**当前回合** | 下一个步边界；若已到收口点，循环会**重读后再跑一步**（不关回合） |
 * | **回合后**（followup） | 排成**下一回合** | 本回合收口后自动开新一轮（等同用户发了下一条） |
 *
 * 为什么要有两条：一句话在「agent 正在干活」时和「agent 已经答完」时，用户期待的是两件事——
 * 前者是纠偏/补条件（要立刻影响这轮），后者是下一条消息（该新起一轮，并落库成用户消息）。
 * 合成一条队列就只能二选一。
 *
 * 排队队列额外维护 [turns]（id + 预览）：输入区要显示「排队中」并能逐条撤回——
 * 这是 DSH 的做法（排队消息**不进 Chat**，只活在输入区）。
 */
class AgentInbox<I>(
    /**
     * 会话级共享队列（甲-1，DSH 同构）：**插话走它，从而跨 run 存活**。
     *
     * 为什么不是"全交给它"：turn 队列装的是泛型输入 `I`，而会话级队列按设计存闭包；
     * 本轮先把**插话**（唯一需要"撤回"语义的那条）迁过去，turn 队列仍是本轮局部。
     * null = 测试/独立使用，行为与旧版一致。
     */
    private val sharedSteers: SessionInbox? = null,
) {

    private val stepQueue = ConcurrentLinkedQueue<Pair<String, PromptMessage>>()
    private val turnInputs = ConcurrentHashMap<String, I>()
    private val turnItems = ConcurrentLinkedQueue<InboxTurn>()
    private val _turns = MutableStateFlow<List<InboxTurn>>(emptyList())
    private val _steers = MutableStateFlow<List<InboxSteer>>(emptyList())
    private val seq = AtomicLong(0)

    /** 排队中（turn 后生效）的快照，供 UI 渲染与撤回。 */
    val turns: StateFlow<List<InboxTurn>> = _turns.asStateFlow()

    /** 已插入但**尚未被下一步消费**的插话快照（消费即消失 ⇒ 按钮自动回到「↑」）。 */
    val steers: StateFlow<List<InboxSteer>> = sharedSteers?.steers ?: _steers.asStateFlow()

    /** 步内插入（steer）：进当前回合，不落库、不新起回合；返回 id 供撤回。 */
    fun offerSteer(message: PromptMessage, preview: String): String {
        sharedSteers?.let { return it.offerSteer(message, preview) }
        val id = "s" + seq.incrementAndGet()
        stepQueue.add(id to message)
        _steers.value = _steers.value + InboxSteer(id, preview)
        return id
    }

    /** 撤回一条尚未被消费的插话；true = 撤掉了（已被消费的返回 false）。 */
    fun removeSteer(id: String): Boolean {
        sharedSteers?.let { return it.removeSteer(id) }
        val removed = stepQueue.removeIf { it.first == id }
        if (removed) _steers.value = _steers.value.filterNot { it.id == id }
        return removed
    }

    /** 回合后插入（followup）：本回合收口后自动开新一轮。 */
    fun offerTurn(input: I, preview: String): String {
        val id = "q" + seq.incrementAndGet()
        turnInputs[id] = input
        turnItems.add(InboxTurn(id, preview))
        _turns.value = turnItems.toList()
        return id
    }

    /** 撤回一条排队消息；true = 确实撤掉了。 */
    fun removeTurn(id: String): Boolean {
        val existed = turnInputs.remove(id) != null
        if (!existed) return false
        turnItems.removeIf { it.id == id }
        _turns.value = turnItems.toList()
        return true
    }

    fun drainStep(): List<PromptMessage> {
        sharedSteers?.let { return it.drainStep() }
        val drained = mutableListOf<Pair<String, PromptMessage>>()
        while (true) drained.add(stepQueue.poll() ?: break)
        if (drained.isEmpty()) return emptyList()
        val ids = drained.map { it.first }.toSet()
        _steers.value = _steers.value.filterNot { it.id in ids }
        return drained.map { it.second }
    }

    /** 取队首一条排队输入（同时从快照移除）；无 = null。 */
    fun drainTurn(): Pair<String, I>? {
        val head = turnItems.poll() ?: return null
        val input = turnInputs.remove(head.id) ?: return null
        _turns.value = turnItems.toList()
        return head.id to input
    }

    fun hasSteer(): Boolean = sharedSteers?.hasSteer() ?: stepQueue.isNotEmpty()

    fun hasTurn(): Boolean = turnItems.isNotEmpty()
}