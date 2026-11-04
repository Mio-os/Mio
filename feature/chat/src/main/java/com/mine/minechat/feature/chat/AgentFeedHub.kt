package com.mine.minechat.feature.chat

import com.mine.minechat.core.agent.InboxSteer
import com.mine.minechat.core.agent.InboxTurn
import com.mine.minechat.core.model.ChatMessagePart
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.StateFlow

/**
 * 「生成中待发送输入」的接线面（宿主侧）：按会话登记**当前在飞循环**的投递口与两个档位的快照。
 *
 * 为什么需要它：循环对象活在 `runner.generate()` 内部（per-generate），而 UI/宿主在外部——
 * 没有登记表，输入栏就够不着「正在跑的那一轮」。
 *
 * 两个档位（对齐 DSH `next-step` / `next-turn`）：
 * - [steer] = 立即插话（`nextStep`）：当前轮**下一个步边界**生效；
 * - [followUp] = 排队（`nextTurn`）：本轮**完整**收口后送达。
 *
 * 没有登记（没在生成）= 全部返回 false/null，调用方回退普通发送。
 */
internal class AgentFeedHub {

    /** 投递口：立即（nextStep）/ 排队（nextTurn）。 */
    private val steerSinks = ConcurrentHashMap<String, (List<ChatMessagePart>) -> String?>()
    private val followSinks = ConcurrentHashMap<String, (List<ChatMessagePart>) -> String?>()
    private val queues = ConcurrentHashMap<String, StateFlow<List<InboxTurn>>>()
    private val readies = ConcurrentHashMap<String, StateFlow<List<InboxSteer>>>()
    /** 队列操作：撤回 / 改写 / 升级（宿主侧统一入口）。 */
    private val removeById = ConcurrentHashMap<String, (String) -> Boolean>()
    private val promoteById = ConcurrentHashMap<String, (String) -> Boolean>()
    private val replaceById = ConcurrentHashMap<String, (String, List<ChatMessagePart>) -> Boolean>()
    /** 留底：id → 原始 parts（修改时原样还回输入框，含附件）。 */
    private val partsById = ConcurrentHashMap<String, List<ChatMessagePart>>()

    fun attach(
        sessionId: String,
        steer: (List<ChatMessagePart>) -> String?,
        followUp: (List<ChatMessagePart>) -> String?,
        queued: StateFlow<List<InboxTurn>>,
        ready: StateFlow<List<InboxSteer>>,
        remove: (String) -> Boolean,
        promote: (String) -> Boolean,
        replace: (String, List<ChatMessagePart>) -> Boolean,
    ) {
        steerSinks[sessionId] = steer
        followSinks[sessionId] = followUp
        queues[sessionId] = queued
        readies[sessionId] = ready
        removeById[sessionId] = remove
        promoteById[sessionId] = promote
        replaceById[sessionId] = replace
    }

    fun detach(sessionId: String) {
        steerSinks.remove(sessionId)
        followSinks.remove(sessionId)
        queues.remove(sessionId)
        readies.remove(sessionId)
        removeById.remove(sessionId)
        promoteById.remove(sessionId)
        replaceById.remove(sessionId)
        partsById.keys.removeAll { it.startsWith("$sessionId|") }
    }

    fun canSteer(sessionId: String?): Boolean = sessionId != null && steerSinks.containsKey(sessionId)

    /** 立即插话；返回条目 id，没有在飞循环 = null。 */
    fun steer(sessionId: String?, parts: List<ChatMessagePart>): String? {
        val id = sessionId?.let { steerSinks[it] }?.invoke(parts) ?: return null
        sessionId.let { partsById[key(it, id)] = parts }
        return id
    }

    /** 排队（等整轮收口）；返回条目 id，没有在飞循环 = null。 */
    fun followUp(sessionId: String?, parts: List<ChatMessagePart>): String? {
        val id = sessionId?.let { followSinks[it] }?.invoke(parts) ?: return null
        sessionId.let { partsById[key(it, id)] = parts }
        return id
    }

    /** 撤回一条；已生效返回 false。 */
    fun removePending(sessionId: String?, id: String): Boolean =
        sessionId?.let { removeById[it] }?.invoke(id) ?: false

    /** 撤回并取回原文（修改用）；已被取走 = null。 */
    fun removePendingParts(sessionId: String?, id: String): List<ChatMessagePart>? {
        val sid = sessionId ?: return null
        val removed = removeById[sid]?.invoke(id) ?: return null
        if (!removed) return null
        return partsById.remove(key(sid, id))
    }

    /** 把排队项升级为立即插话（下一步生效）。 */
    fun promote(sessionId: String?, id: String): Boolean =
        sessionId?.let { promoteById[it] }?.invoke(id) ?: false

    /** 原位改写一条待发输入。 */
    fun replace(sessionId: String?, id: String, parts: List<ChatMessagePart>): Boolean {
        val sid = sessionId ?: return false
        val ok = replaceById[sid]?.invoke(id, parts) ?: return false
        if (ok) partsById[key(sid, id)] = parts
        return ok
    }

    /** 排队档快照；null = 没有在生成。 */
    fun queuedOf(sessionId: String?): StateFlow<List<InboxTurn>>? = sessionId?.let { queues[it] }

    /** 立即档快照；null = 没有在生成。 */
    fun readyOf(sessionId: String?): StateFlow<List<InboxSteer>>? = sessionId?.let { readies[it] }

    private fun key(sessionId: String, id: String) = "$sessionId|$id"
}
