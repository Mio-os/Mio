package com.mine.minechat.core.agent

import com.mine.minechat.core.model.PromptMessage
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 排队条目的对外快照（id + 预览文本），供输入区渲染「N 条排队消息」。 */
data class InboxTurn(
    val id: String,
    val preview: String,
)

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
class AgentInbox<I> {

    private val stepQueue = ConcurrentLinkedQueue<PromptMessage>()
    private val turnInputs = ConcurrentHashMap<String, I>()
    private val turnItems = ConcurrentLinkedQueue<InboxTurn>()
    private val _turns = MutableStateFlow<List<InboxTurn>>(emptyList())
    private val seq = AtomicLong(0)

    /** 排队中（turn 后生效）的快照，供 UI 渲染与撤回。 */
    val turns: StateFlow<List<InboxTurn>> = _turns.asStateFlow()

    /** 步内插入（steer）：进当前回合，不落库、不新起回合。 */
    fun offerSteer(message: PromptMessage) {
        stepQueue.add(message)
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

    fun drainStep(): List<PromptMessage> = buildList {
        while (true) add(stepQueue.poll() ?: break)
    }

    /** 取队首一条排队输入（同时从快照移除）；无 = null。 */
    fun drainTurn(): Pair<String, I>? {
        val head = turnItems.poll() ?: return null
        val input = turnInputs.remove(head.id) ?: return null
        _turns.value = turnItems.toList()
        return head.id to input
    }

    fun hasSteer(): Boolean = stepQueue.isNotEmpty()

    fun hasTurn(): Boolean = turnItems.isNotEmpty()
}