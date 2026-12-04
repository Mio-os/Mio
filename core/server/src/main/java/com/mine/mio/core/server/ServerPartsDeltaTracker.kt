package com.mine.mio.core.server

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.LivePartBuffer
import com.mine.mio.core.model.PartDelta
import com.mine.mio.core.server.api.PartPatch
import com.mine.mio.core.server.api.PartPatchCodec
import com.mine.mio.core.server.api.ServerEvent

// 服务端在飞回复差量编码器（按 sessionId 索引，支持原生 PartDelta 直通 + /watch 快照水合）：
// - 热路径 encodeDeltas 直接把上游 PartDelta 映射为 SSE DisplayPartsDelta 并 O(delta) 写入 StringBuilder 缓冲，
//   彻底消除「先拼全量再全文 startsWith 反抠 delta」的内耗；
// - 仅在外部客户端调 /watch 请求 activeSnapshot() 时才物化一次全量快照；
// - 在 Ended / Failed / Terminal / Invalidate(MESSAGES) 时自动清理，杜绝内存泄漏。
internal class ServerPartsDeltaTracker {

    data class ActiveSnapshot(
        val replyId: String,
        val parts: List<ChatMessagePart>,
        val rev: Long,
    )

    private class Entry(
        val replyId: String,
        val buffer: LivePartBuffer = LivePartBuffer(),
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

    /** O(delta) fast path: consumes native [PartDelta] directly with zero full-string diffing. */
    fun encodeDeltas(
        sessionId: String,
        replyId: String?,
        deltas: List<PartDelta>,
    ): ServerEvent.DisplayPartsDelta? {
        if (deltas.isEmpty()) return null
        val rid = replyId?.takeIf(String::isNotBlank)
        synchronized(lock) {
            val existing = bySession[sessionId]
            val resolvedId = rid ?: existing?.replyId ?: return null
            val entry = if (existing != null && existing.replyId == resolvedId) {
                existing
            } else {
                Entry(replyId = resolvedId).also { bySession[sessionId] = it }
            }
            val applied = entry.buffer.apply(deltas)
            val ops = if (applied) {
                PartPatchCodec.toPatches(deltas)
            } else {
                // Defensive recovery on mismatched index: keep server buffer authoritative.
                listOf(PartPatch.Reset(entry.buffer.snapshot()))
            }
            val baseRev = entry.rev
            val nextRev = baseRev + 1L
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

    /** Full-snapshot structural path (tool boundaries, final override, legacy callers). */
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
            val ops = PartPatchCodec.compute(entry.buffer.snapshot(), nextParts)
            if (ops.isEmpty()) return null
            val baseRev = entry.rev
            val nextRev = baseRev + 1L
            entry.buffer.reset(nextParts)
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
        ActiveSnapshot(entry.replyId, entry.buffer.snapshot(), entry.rev)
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
