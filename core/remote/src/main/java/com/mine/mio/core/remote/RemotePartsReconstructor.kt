package com.mine.mio.core.remote

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.server.api.PartPatch
import com.mine.mio.core.server.api.PartPatchCodec
import com.mine.mio.core.server.api.ServerEvent

// 远端客户端流式分片重建器：
// - O(1) 应用 DisplayPartsDelta 并校验 baseRev == localRev 连续性；
// - 幂等吞掉断点续传重复帧（rev <= localRev）；
// - 遇 Reset 无条件重置，遇跳号或索引异常返回 NeedSnapshot 触发快照自愈；
// - 同步支持旧版全量 DisplayParts 与 SessionSnapshotDto 中途水合。
internal class RemotePartsReconstructor {

    sealed interface DeltaResult {
        data class Applied(val parts: List<ChatMessagePart>) : DeltaResult
        data object Duplicate : DeltaResult
        data object NeedSnapshot : DeltaResult
    }

    private class Entry(
        var parts: List<ChatMessagePart>,
        var rev: Long,
    )

    private val lock = Any()
    private val byKey = HashMap<String, Entry>()

    fun applyFull(sessionId: String, replyId: String?, parts: List<ChatMessagePart>): List<ChatMessagePart> {
        val key = keyOf(sessionId, replyId)
        synchronized(lock) {
            val cur = byKey[key]
            if (cur == null) {
                byKey[key] = Entry(parts, rev = 0L)
            } else {
                cur.parts = parts
            }
        }
        return parts
    }

    fun applyDelta(delta: ServerEvent.DisplayPartsDelta): DeltaResult {
        val key = keyOf(delta.sessionId, delta.replyId)
        synchronized(lock) {
            val cur = byKey[key]
            val localRev = cur?.rev ?: 0L
            if (delta.rev <= localRev && localRev > 0L) {
                return DeltaResult.Duplicate
            }
            val startsWithReset = delta.ops.firstOrNull() is PartPatch.Reset
            if (!startsWithReset && delta.baseRev != localRev) {
                return DeltaResult.NeedSnapshot
            }
            val base = if (startsWithReset) emptyList() else cur?.parts.orEmpty()
            val next = PartPatchCodec.apply(base, delta.ops) ?: return DeltaResult.NeedSnapshot
            if (cur == null) {
                byKey[key] = Entry(next, delta.rev)
            } else {
                cur.parts = next
                cur.rev = delta.rev
            }
            return DeltaResult.Applied(next)
        }
    }

    fun hydrate(sessionId: String, replyId: String, parts: List<ChatMessagePart>, rev: Long): List<ChatMessagePart>? {
        val key = keyOf(sessionId, replyId)
        synchronized(lock) {
            val cur = byKey[key]
            if (cur != null && rev > 0L && cur.rev >= rev) {
                return null
            }
            byKey[key] = Entry(parts, rev)
            return parts
        }
    }

    fun consumeLatest(sessionId: String, replyId: String?): List<ChatMessagePart> {
        val key = keyOf(sessionId, replyId)
        return synchronized(lock) { byKey.remove(key)?.parts.orEmpty() }
    }

    fun clear(sessionId: String, replyId: String?) {
        val key = keyOf(sessionId, replyId)
        synchronized(lock) { byKey.remove(key) }
    }

    fun clearSession(sessionId: String) {
        val prefix = "$sessionId:"
        synchronized(lock) {
            byKey.keys.removeAll { it.startsWith(prefix) }
        }
    }

    private fun keyOf(sessionId: String, replyId: String?): String = "$sessionId:${replyId.orEmpty()}"
}
