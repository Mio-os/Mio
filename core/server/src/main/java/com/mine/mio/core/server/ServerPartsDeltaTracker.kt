package com.mine.mio.core.server

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.server.api.PartPatchCodec
import com.mine.mio.core.server.api.ServerEvent

// 服务端在飞回复差量编码器（按 sessionId 索引，支持单会话多段切分与快照水合）：
// - 将高频 AgentDisplayEvent.Parts 全量快照转为极小 DisplayPartsDelta(baseRev -> rev)；
// - 为 SessionLiveBridge.snapshot 提供当前活跃回复的 (replyId, parts, rev)，让中途接入或断线超窗端无缝续接；
// - 在 Ended / Failed / Terminal / Invalidate(MESSAGES) 时自动清理，杜绝内存泄漏。
internal class ServerPartsDeltaTracker {

    data class ActiveSnapshot(
        val replyId: String,
        val parts: List<ChatMessagePart>,
        val rev: Long,
    )

    private class Entry(
        val replyId: String,
        var parts: List<ChatMessagePart> = emptyList(),
        var rev: Long = 0L,
    )

    private val lock = Any()
    private val bySession = HashMap<String, Entry>()

    fun onStarted(sessionId: String, replyId: String?) {
        val rid = replyId?.takeIf(String::isNotBlank) ?: return
        synchronized(lock) {
            val existing = bySession[sessionId]
            if (existing == null || existing.replyId != rid) {
                bySession[sessionId] = Entry(replyId = rid)
            }
        }
    }

    fun encode(sessionId: String, replyId: String?, nextParts: List<ChatMessagePart>): ServerEvent.DisplayPartsDelta? {
        val rid = replyId?.takeIf(String::isNotBlank)
        synchronized(lock) {
            val existing = bySession[sessionId]
            val resolvedId = rid ?: existing?.replyId ?: return null
            val entry = if (existing != null && existing.replyId == resolvedId) {
                existing
            } else {
                Entry(replyId = resolvedId).also { bySession[sessionId] = it }
            }
            val ops = PartPatchCodec.compute(entry.parts, nextParts)
            if (ops.isEmpty()) return null
            val baseRev = entry.rev
            val nextRev = baseRev + 1L
            entry.parts = nextParts
            entry.rev = nextRev
            return ServerEvent.DisplayPartsDelta(
                sessionId = sessionId,
                replyId = resolvedId,
                baseRev = baseRev,
                rev = nextRev,
                ops = ops,
            )
        }
    }

    fun activeSnapshot(sessionId: String): ActiveSnapshot? = synchronized(lock) {
        val entry = bySession[sessionId] ?: return null
        if (entry.rev <= 0L) return null
        ActiveSnapshot(entry.replyId, entry.parts, entry.rev)
    }

    fun clear(sessionId: String, replyId: String? = null) {
        synchronized(lock) {
            val existing = bySession[sessionId] ?: return
            if (replyId.isNullOrBlank() || existing.replyId == replyId) {
                bySession.remove(sessionId)
            }
        }
    }

    fun clearAll() {
        synchronized(lock) { bySession.clear() }
    }
}
