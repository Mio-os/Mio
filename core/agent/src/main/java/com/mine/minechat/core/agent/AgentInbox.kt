package com.mine.minechat.core.agent

import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.RunContext
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

// Agent 的输入邮箱，双档：立即插话（steer，步边界生效）与排队（followup，整轮收口后生效）。
class AgentInbox<I>(
    // 会话级共享队列（跨 run 存活）；null = 测试/独立使用，落到本类自带的那条。
    private val sharedQueue: SessionInbox? = null,
) {

    private val local = SessionInbox()
    private val pending: SessionInbox get() = sharedQueue ?: local

    // 排队档快照（输入区排队栏数据源）。
    val turns: StateFlow<List<InboxTurn>> = pending.turns

    // 立即档快照（输入区「已就绪」标记数据源）。
    val steers: StateFlow<List<InboxSteer>> = pending.steers

    // 投一条立即插话：当前轮下一个步边界生效。返回 id 供撤回。
    fun offerSteer(message: PromptMessage, preview: String, parts: List<ChatMessagePart>? = null): String =
        pending.offerSteer(message, preview, parts)

    // 投一条排队：本轮收口后作为下一条用户消息送达。返回 id 供撤回。
    fun offerTurn(message: PromptMessage, preview: String, parts: List<ChatMessagePart>? = null): String =
        pending.offerTurn(message, preview, parts)

    // 撤回一条尚未被取走的输入；已被取走返回 false。
    fun removeSteer(id: String): Boolean = pending.removeSteer(id)

    fun removeTurn(id: String): Boolean = pending.removeTurn(id)

    // 原位改写一条尚未被取走的输入（不动档位与顺序）。
    fun replace(id: String, message: PromptMessage, preview: String, parts: List<ChatMessagePart>? = null): Boolean =
        pending.replace(id, message, preview, parts)

    // 把排队项升级为立即插话（下一步生效）。
    fun promote(id: String): Boolean = pending.promote(id)

    // 领取（步边界 / 整轮收口）。
    fun claim(target: ClaimTarget): List<PendingInput> = pending.claim(target)

    // 立即档只读快照（两段式领取的读半段——见 SessionInbox.peekSteers）。
    fun peekSteers(): List<PendingInput> = pending.peekSteers()

    // 两段式领取的确认半段（按 id 移除已落库条目——见 SessionInbox.confirmSteers）。
    fun confirmSteers(items: List<PendingInput>) = pending.confirmSteers(items)

    fun claimStepReceipts(context: RunContext, requiredIds: Set<String> = emptySet()) =
        pending.claimReceipts(context = context, requiredIds = requiredIds)

    internal suspend fun awaitRequiredInput(ids: Set<String>, context: RunContext, acceptsSteer: (PendingInput) -> Boolean) {
        pending.pending.first { queued ->
            queued.any { it.kind == PendingKind.RECEIPT && it.id in ids && it.context.compatible(context) } ||
                queued.firstOrNull { it.kind == PendingKind.STEER }?.let(acceptsSteer) == true
        }
    }

    fun finishStepReceipts(persisted: Boolean) = pending.finishReceipts(persisted)

    // 取一条待送达输入（立即档优先；宿主逐条送达用）。
    fun takeNext(): PendingInput? = pending.takeNext()

    // 启动恢复——按 kind 还原到各自档位。
    fun restore(items: List<PendingInput>) = pending.restore(items)

    // 是否还有任一档待发。
    fun hasPending(): Boolean = pending.hasPending()

    fun hasSteer(): Boolean = pending.hasSteer()

    fun hasTurn(): Boolean = pending.hasTurn()
}
