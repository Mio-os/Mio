package com.mine.mio.core.remote

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.LivePartBuffer
import com.mine.mio.core.model.PartDelta
import com.mine.mio.core.server.api.PartPatch
import com.mine.mio.core.server.api.PartPatchCodec
import com.mine.mio.core.server.api.ServerEvent

// 远端客户端流式分片重建器（LivePartBuffer StringBuilder 零整串拷贝）：
// - O(delta) 将 DisplayPartsDelta 原地追加到 StringBuilder 并透传 PartDelta，不再每包 existing.content + delta 拷整串；
// - 校验 baseRev == localRev 连续性，幂等吞掉断点续传重复帧（rev <= localRev）；
// - 遇 Reset 无条件重置，遇跳号或索引异常返回 NeedSnapshot 触发快照自愈。
internal class RemotePartsReconstructor {

    sealed interface DeltaResult {
        data class Applied(val deltas: List<PartDelta>) : DeltaResult
        data object Duplicate : DeltaResult
        data object NeedSnapshot : DeltaResult
    }

    private class Entry(
        val buffer: LivePartBuffer,
        var rev: Long,
    )

    private val lock = Any()
    private val byKey = HashMap<String, Entry>()

    fun applyFull(sessionId: String, replyId: String?, parts: List<ChatMessagePart>): List<ChatMessagePart> {
        val key = keyOf(sessionId, replyId)
        synchronized(lock) {
            val cur = byKey[key]
            if (cur == null) {
                byKey[key] = Entry(LivePartBuffer(parts), rev = 0L)
            } else {
                cur.buffer.reset(parts)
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
            val deltas = PartPatchCodec.toDeltas(delta.ops)
            val entry = if (cur == null) {
                Entry(LivePartBuffer(), rev = 0L).also { byKey[key] = it }
            } else {
                if (startsWithReset) cur.buffer.clear()
                cur
            }
            if (!entry.buffer.apply(deltas)) {
                return DeltaResult.NeedSnapshot
            }
            entry.rev = delta.rev
            return DeltaResult.Applied(deltas)
        }
    }

    fun hydrate(sessionId: String, replyId: String, parts: List<ChatMessagePart>, rev: Long): List<ChatMessagePart>? {
        val key = keyOf(sessionId, replyId)
        synchronized(lock) {
            val cur = byKey[key]
            if (cur != null && cur.rev >= rev) {
                return null
            }
            if (cur == null) {
                byKey[key] = Entry(LivePartBuffer(parts), rev)
            } else {
                cur.buffer.reset(parts)
                cur.rev = rev
            }
            return parts
        }
    }

    fun snapshot(sessionId: String, replyId: String?): List<ChatMessagePart>? = synchronized(lock) {
        byKey[keyOf(sessionId, replyId)]?.buffer?.snapshot()
    }

    fun consumeLatest(sessionId: String, replyId: String?): List<ChatMessagePart> = synchronized(lock) {
        byKey.remove(keyOf(sessionId, replyId))?.buffer?.snapshot().orEmpty()
    }

    fun clear(sessionId: String, replyId: String?) {
        synchronized(lock) { byKey.remove(keyOf(sessionId, replyId)) }
    }

    fun clearSession(sessionId: String) {
        val prefix = "$sessionId|"
        synchronized(lock) { byKey.keys.removeAll { it.startsWith(prefix) } }
    }

    fun clearAll() {
        synchronized(lock) { byKey.clear() }
    }

    private fun keyOf(sessionId: String, replyId: String?): String = "$sessionId|${replyId.orEmpty()}"
}
