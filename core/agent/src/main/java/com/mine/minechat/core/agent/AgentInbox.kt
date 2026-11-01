package com.mine.minechat.core.agent

import com.mine.minechat.core.model.PromptMessage
import kotlinx.coroutines.flow.StateFlow

/**
 * Agent 的**输入邮箱**（M1，2026-11-02 二拍：双队列合一）：
 *
 * 插话（steer）与排队（followup）**同一条待送达队列**——循环只入不出，宿主在本轮收口后
 * 逐条 `takeNext`，走正常发送链路变成新用户消息（每条各开一轮）。
 *
 * 为什么合一：两条队列 = 两个消费者（循环 / 宿主）= 两套顺序，插话与排队交错时无法排序，
 * 且 followup 走循环内续跑会撞同一个 replyId（第二轮覆盖第一轮）。合一后只有一个消费者、一种顺序。
 *
 * 无共享会话队列时（单测 / 独立使用）本类自带一条，行为一致。
 */
class AgentInbox<I>(
    /**
     * 会话级共享队列（甲-1，DSH 同构）：两个消费面（撤回状态 / 送达）都读它。
     * null = 测试/独立使用，落到本类自带的那条。
     */
    private val sharedSteers: SessionInbox? = null,
) {

    private val local = SessionInbox()
    private val pending: SessionInbox get() = sharedSteers ?: local

    /** 排队中快照（输入区「N 条排队消息」数据源）。 */
    val turns: StateFlow<List<InboxTurn>> = pending.turns

    /** 尚未送达的插话快照（「↑ 插话 / ↓ 取消插话」数据源）。 */
    val steers: StateFlow<List<InboxSteer>> = pending.steers

    /** 插话入队：只入队、不注入当前回合；返回 id 供撤回。 */
    fun offerSteer(message: PromptMessage, preview: String): String = pending.offerSteer(message, preview)

    /** 排队入队：本轮收口后作为下一条用户消息送达。 */
    fun offerTurn(message: PromptMessage, preview: String): String = pending.offerTurn(message, preview)

    /** 撤回一条尚未送达的插话；已被送达的返回 false。 */
    fun removeSteer(id: String): Boolean = pending.removeSteer(id)

    /** 撤回一条排队消息；true = 确实撤掉了。 */
    fun removeTurn(id: String): Boolean = pending.removeTurn(id)

    /** 取一条待送达输入（FIFO，插话与排队同序）；null = 空。 */
    fun takeNext(): PendingInput? = pending.takeNext()

    fun hasSteer(): Boolean = pending.hasSteer()

    fun hasTurn(): Boolean = pending.hasTurn()
}
