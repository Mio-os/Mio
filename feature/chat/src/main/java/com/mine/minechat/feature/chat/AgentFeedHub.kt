package com.mine.minechat.feature.chat

import com.mine.minechat.core.agent.InboxTurn
import com.mine.minechat.core.model.ChatMessagePart
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.StateFlow

/**
 * 「生成中插话 / 排队」的接线面（宿主侧）：按会话登记**当前在飞循环**的投递口与排队快照。
 *
 * 为什么需要它：循环对象活在 `runner.generate()` 内部（per-generate），而 UI/宿主在外部——
 * 没有登记表，输入栏就够不着「正在跑的那一轮」。
 *
 * 两层语义（与 `core:agent` 的 [com.mine.minechat.core.agent.AgentInbox] 一一对应）：
 * - [steer] = **步内**插入：当前回合的下一个步边界生效；已到收口点则循环重读后再跑一步。
 * - [followUp] = **回合后**插入：本回合收口后自动开新一轮（正常落库）；[queuedOf] 给出排队快照，
 *   UI 在输入框上方显示「N 条排队消息」并可逐条 [removeQueued]——排队消息**不进 Chat**（对齐 DSH）。
 *
 * 没有登记（没在生成）= 全部返回 false/null，调用方回退普通发送。
 */
internal class AgentFeedHub {

    private val steerSinks = ConcurrentHashMap<String, (List<ChatMessagePart>) -> Unit>()
    private val followSinks = ConcurrentHashMap<String, (List<ChatMessagePart>) -> String>()
    private val queues = ConcurrentHashMap<String, StateFlow<List<InboxTurn>>>()
    private val removers = ConcurrentHashMap<String, (String) -> Boolean>()

    fun attach(
        sessionId: String,
        steer: (List<ChatMessagePart>) -> Unit,
        followUp: (List<ChatMessagePart>) -> String,
        queued: StateFlow<List<InboxTurn>>,
        removeQueued: (String) -> Boolean,
    ) {
        steerSinks[sessionId] = steer
        followSinks[sessionId] = followUp
        queues[sessionId] = queued
        removers[sessionId] = removeQueued
    }

    fun detach(sessionId: String) {
        steerSinks.remove(sessionId)
        followSinks.remove(sessionId)
        queues.remove(sessionId)
        removers.remove(sessionId)
    }

    fun canSteer(sessionId: String?): Boolean = sessionId != null && steerSinks.containsKey(sessionId)

    fun steer(sessionId: String?, parts: List<ChatMessagePart>): Boolean {
        val sink = sessionId?.let { steerSinks[it] } ?: return false
        sink(parts)
        return true
    }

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