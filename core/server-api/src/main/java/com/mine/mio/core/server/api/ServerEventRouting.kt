package com.mine.mio.core.server.api

// 服务端与客户端共用的 SSE 事件路由与队列合并纯规则（单一真相源，防多处复制漂移）：
// - sessionIdOrNull / replyIdOrNull / isLifecycleBarrier：严格穷举 ServerEvent，新增事件编译期兜底；
// - coalesceServerEventTail：同会话/同回复在同一生命周期段内就地合并高频增量帧，绝不跨越任何屏障。

fun ServerEvent.sessionIdOrNull(): String? = when (this) {
    is ServerEvent.DisplayStarted -> sessionId
    is ServerEvent.DisplayEnded -> sessionId
    is ServerEvent.DisplayFailed -> sessionId
    is ServerEvent.DisplayParts -> sessionId
    is ServerEvent.DisplayPartsDelta -> sessionId
    is ServerEvent.DisplayStats -> sessionId
    is ServerEvent.Terminal -> sessionId
    is ServerEvent.LiveState -> sessionId
    is ServerEvent.InteractionsSnapshot -> sessionId
    is ServerEvent.PermissionState -> sessionId
    is ServerEvent.PendingQueueState -> sessionId
    is ServerEvent.TodoState -> sessionId
    is ServerEvent.SessionSnapshot -> snapshot.sessionId
    is ServerEvent.HookExecuted -> sessionId
    is ServerEvent.Invalidate -> if (scope == InvalidateScopes.MESSAGES || scope == InvalidateScopes.SESSIONS) id else null
    is ServerEvent.Heartbeat -> null
}

fun ServerEvent.replyIdOrNull(): String? = when (this) {
    is ServerEvent.DisplayParts -> replyId
    is ServerEvent.DisplayPartsDelta -> replyId
    is ServerEvent.DisplayStats -> replyId
    else -> null
}

fun ServerEvent.isLifecycleBarrier(): Boolean = when (this) {
    is ServerEvent.DisplayStarted,
    is ServerEvent.DisplayEnded,
    is ServerEvent.DisplayFailed,
    is ServerEvent.Terminal,
    is ServerEvent.Invalidate,
    is ServerEvent.SessionSnapshot,
    -> true
    else -> false
}

fun coalesceServerEventTail(queue: ArrayDeque<ServerEventEnvelope>, incoming: ServerEventEnvelope): Boolean {
    val ev = incoming.event
    if (ev !is ServerEvent.DisplayParts &&
        ev !is ServerEvent.DisplayPartsDelta &&
        ev !is ServerEvent.DisplayStats
    ) {
        return false
    }
    val sessionId = ev.sessionIdOrNull() ?: return false
    val replyId = ev.replyIdOrNull()
    for (i in queue.lastIndex downTo 0) {
        val existing = queue[i].event
        if (existing is ServerEvent.Invalidate && existing.scope == InvalidateScopes.ALL) return false
        if (existing.sessionIdOrNull() != sessionId) continue
        if (existing.isLifecycleBarrier()) return false
        when {
            ev is ServerEvent.DisplayPartsDelta &&
                existing is ServerEvent.DisplayPartsDelta &&
                existing.replyId == replyId &&
                existing.rev == ev.baseRev -> {
                val merged = incoming.copy(
                    event = ServerEvent.DisplayPartsDelta(
                        sessionId = sessionId,
                        replyId = replyId,
                        baseRev = existing.baseRev,
                        rev = ev.rev,
                        ops = PartPatchCodec.merge(existing.ops, ev.ops),
                    ),
                )
                queue.removeAt(i)
                queue.addLast(merged)
                return true
            }
            ev is ServerEvent.DisplayParts &&
                existing is ServerEvent.DisplayParts &&
                existing.replyId == replyId -> {
                queue.removeAt(i)
                queue.addLast(incoming)
                return true
            }
            ev is ServerEvent.DisplayStats &&
                existing is ServerEvent.DisplayStats &&
                existing.replyId == replyId -> {
                queue.removeAt(i)
                queue.addLast(incoming)
                return true
            }
        }
    }
    return false
}
