package com.mine.minechat.feature.chat

import com.mine.minechat.core.agent.InboxSteer
import com.mine.minechat.core.agent.InboxTurn
import com.mine.minechat.core.model.ChatMessagePart
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.StateFlow

/**
 * 「生成中插话 / 排队」的接线面（宿主侧）：按会话登记**当前在飞循环**的投递口与队列快照。
 *
 * 为什么需要它：循环对象活在 `runner.generate()` 内部（per-generate），而 UI/宿主在外部——
 * 没有登记表，输入栏就够不着「正在跑的那一轮」。
 *
 * 两条入口，**一条队列**（与 `core:agent` 的 [com.mine.minechat.core.agent.AgentInbox] 一一对应）：
 * - [steer] = 插话（↑）：只入队、不注入当前回合；
 * - [followUp] = 排队（长按）：同样入队；
 * - 本轮完整收口后，由宿主从**会话队列**逐条取（[com.mine.minechat.core.agent.SessionInbox.takeNext]），
 *   作为新用户消息发出（每条各开一轮）。UI 侧：插话显示临时气泡，排队显示「N 条排队消息」卡片。
 *
 * 没有登记（没在生成）= 全部返回 false/null，调用方回退普通发送。
 */
internal class AgentFeedHub {

    private val steerSinks = ConcurrentHashMap<String, (List<ChatMessagePart>) -> String?>()
    private val followSinks = ConcurrentHashMap<String, (List<ChatMessagePart>) -> String>()
    private val queues = ConcurrentHashMap<String, StateFlow<List<InboxTurn>>>()
    private val removers = ConcurrentHashMap<String, (String) -> Boolean>()
    private val steers = ConcurrentHashMap<String, StateFlow<List<InboxSteer>>>()
    private val steerRemovers = ConcurrentHashMap<String, (String) -> Boolean>()

    fun attach(
        sessionId: String,
        steer: (List<ChatMessagePart>) -> String?,
        followUp: (List<ChatMessagePart>) -> String,
        queued: StateFlow<List<InboxTurn>>,
        removeQueued: (String) -> Boolean,
        steers_: StateFlow<List<InboxSteer>>,
        removeSteer: (String) -> Boolean,
    ) {
        steerSinks[sessionId] = steer
        followSinks[sessionId] = followUp
        queues[sessionId] = queued
        removers[sessionId] = removeQueued
        steers[sessionId] = steers_
        steerRemovers[sessionId] = removeSteer
    }

    fun detach(sessionId: String) {
        steerSinks.remove(sessionId)
        followSinks.remove(sessionId)
        queues.remove(sessionId)
        removers.remove(sessionId)
        steers.remove(sessionId)
        steerRemovers.remove(sessionId)
    }

    fun canSteer(sessionId: String?): Boolean = sessionId != null && steerSinks.containsKey(sessionId)

    /** 插话；返回条目 id（供撤回），没有在飞循环 = null。 */
    fun steer(sessionId: String?, parts: List<ChatMessagePart>): String? =
        sessionId?.let { steerSinks[it] }?.invoke(parts)

    /** 撤回一条尚未送达的插话。 */
    fun removeSteer(sessionId: String?, id: String): Boolean =
        sessionId?.let { steerRemovers[it] }?.invoke(id) ?: false

    /** 尚未送达的插话快照；null = 没有在生成。 */
    fun steersOf(sessionId: String?): StateFlow<List<InboxSteer>>? = sessionId?.let { steers[it] }

    /** 该条插话是否仍在队列里（未被送达）。 */
    fun hasSteer(sessionId: String?, id: String): Boolean =
        sessionId?.let { steers[it]?.value?.any { s -> s.id == id } } ?: false

    fun followUp(sessionId: String?, parts: List<ChatMessagePart>): Boolean {
        val sink = sessionId?.let { followSinks[it] } ?: return false
        sink(parts)
        return true
    }

    /** 当前在飞循环的排队快照；null = 没有在生成。 */
    fun queuedOf(sessionId: String?): StateFlow<List<InboxTurn>>? = sessionId?.let { queues[it] }

    fun removeQueued(sessionId: String?, id: String): Boolean =
        sessionId?.let { removers[it] }?.invoke(id) ?: false
}
