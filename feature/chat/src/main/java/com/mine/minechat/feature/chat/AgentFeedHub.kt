package com.mine.minechat.feature.chat

import com.mine.minechat.core.model.ChatMessagePart
import java.util.concurrent.ConcurrentHashMap

/**
 * 「生成中插话」的接线面（两层入口的宿主侧）：按会话登记**当前在飞循环**的两个投递口。
 *
 * 为什么需要它：循环对象活在 `runner.generate()` 内部（per-generate），而 UI/宿主在外部——
 * 没有一个登记表，输入栏就够不着「正在跑的那一轮」。
 *
 * 两层语义（与 `core:agent` 的 [com.mine.minechat.core.agent.AgentInbox] 一一对应）：
 * - [steer] = **步内**插入：当前回合的下一个步边界生效；已到收口点则循环重读后再跑一步（不关回合、不落库成用户消息）。
 * - [followUp] = **回合后**插入：本回合收口后自动开新一轮（等同用户发下一条，由发送链路正常落库）。
 *
 * 没有登记（没在生成）= 两个方法都返回 false，调用方回退到普通发送路径。
 */
internal class AgentFeedHub {

    private val steerSinks = ConcurrentHashMap<String, (List<ChatMessagePart>) -> Unit>()
    private val followSinks = ConcurrentHashMap<String, (List<ChatMessagePart>) -> Unit>()

    fun attach(
        sessionId: String,
        steer: (List<ChatMessagePart>) -> Unit,
        followUp: (List<ChatMessagePart>) -> Unit,
    ) {
        steerSinks[sessionId] = steer
        followSinks[sessionId] = followUp
    }

    fun detach(sessionId: String) {
        steerSinks.remove(sessionId)
        followSinks.remove(sessionId)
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
}