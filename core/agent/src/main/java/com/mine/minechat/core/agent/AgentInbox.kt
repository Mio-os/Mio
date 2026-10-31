package com.mine.minechat.core.agent

import com.mine.minechat.core.model.PromptMessage
import java.util.concurrent.ConcurrentLinkedQueue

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
 * 线程语义：[offerSteer]/[offerTurn] 任意线程可调（无锁队列）；drain 只由循环调用。
 */
class AgentInbox<I> {

    private val stepQueue = ConcurrentLinkedQueue<PromptMessage>()
    private val turnQueue = ConcurrentLinkedQueue<I>()

    /** 步内插入（steer）：进当前回合，不落库、不新起回合。 */
    fun offerSteer(message: PromptMessage) {
        stepQueue.add(message)
    }

    /** 回合后插入（followup）：本回合收口后自动开新一轮。 */
    fun offerTurn(input: I) {
        turnQueue.add(input)
    }

    fun drainStep(): List<PromptMessage> = buildList {
        while (true) add(stepQueue.poll() ?: break)
    }

    fun drainTurn(): I? = turnQueue.poll()

    fun hasSteer(): Boolean = stepQueue.isNotEmpty()

    fun hasTurn(): Boolean = turnQueue.isNotEmpty()
}