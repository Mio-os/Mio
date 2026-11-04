package com.mine.minechat.core.agent

import com.mine.minechat.core.model.PromptMessage
import kotlinx.coroutines.flow.StateFlow

/**
 * Agent 的**输入邮箱**（对齐 DSH `ReactLoopInbox` 双档）：
 *
 * - **立即插话（steer）** → `nextStep`：**步边界**被循环取走并并入本步输入，不等整轮；
 * - **排队（followup）**  → `nextTurn`：本轮**完整收口**后取一条，作为新用户消息开新一轮。
 *
 * 为什么必须分档（DSH 源码实证）：两条档位是「立即」与「等整轮」的唯一分水岭；
 * 合成一条队列 ⇒ 两者时机等同 ⇒ 立即插话名存实亡。
 *
 * 无共享会话队列时（单测 / 独立使用）本类自带一条，行为一致。
 */
class AgentInbox<I>(
    /**
     * 会话级共享队列（内核持有、跨 run 存活）：撤回/改写/领取读的都是这一份。
     * null = 测试/独立使用，落到本类自带的那条。
     */
    private val sharedQueue: SessionInbox? = null,
) {

    private val local = SessionInbox()
    private val pending: SessionInbox get() = sharedQueue ?: local

    /** 排队档快照（输入区排队栏数据源）。 */
    val turns: StateFlow<List<InboxTurn>> = pending.turns

    /** 立即档快照（输入区「已就绪」标记数据源）。 */
    val steers: StateFlow<List<InboxSteer>> = pending.steers

    /** 投一条**立即插话**：当前轮下一个步边界生效。返回 id 供撤回。 */
    fun offerSteer(message: PromptMessage, preview: String): String = pending.offerSteer(message, preview)

    /** 投一条**排队**：本轮收口后作为下一条用户消息送达。返回 id 供撤回。 */
    fun offerTurn(message: PromptMessage, preview: String): String = pending.offerTurn(message, preview)

    /** 撤回一条尚未被取走的输入；已被取走返回 false。 */
    fun removeSteer(id: String): Boolean = pending.removeSteer(id)

    fun removeTurn(id: String): Boolean = pending.removeTurn(id)

    /** 原位改写一条尚未被取走的输入（不动档位与顺序）。 */
    fun replace(id: String, message: PromptMessage, preview: String): Boolean =
        pending.replace(id, message, preview)

    /** 把排队项升级为立即插话（下一步生效）。 */
    fun promote(id: String): Boolean = pending.promote(id)

    /** 领取（步边界 / 整轮收口）。 */
    fun claim(target: ClaimTarget): List<PendingInput> = pending.claim(target)

    /** 取一条待送达输入（立即档优先；宿主逐条送达用）。 */
    fun takeNext(): PendingInput? = pending.takeNext()

    /** P2：启动恢复——按 kind 还原到各自档位。 */
    fun restore(items: List<PendingInput>) = pending.restore(items)

    /** 是否还有任一档待发。 */
    fun hasPending(): Boolean = pending.hasPending()

    fun hasSteer(): Boolean = pending.hasSteer()

    fun hasTurn(): Boolean = pending.hasTurn()
}
