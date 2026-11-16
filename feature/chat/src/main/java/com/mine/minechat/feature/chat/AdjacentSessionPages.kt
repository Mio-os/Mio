package com.mine.minechat.feature.chat

import com.mine.minechat.core.model.TimelineWindow
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

internal data class SessionPageEdge(val session: String, val message: String, val older: Boolean)

// 两侧各缓存一份相邻页，只在列表边缘实际改变后才会读下一份。
internal class AdjacentSessionPages(
    private val scope: CoroutineScope,
    private val read: suspend (SessionPageEdge) -> TimelineWindow?,
) {
    private data class Pending(val edge: SessionPageEdge, val result: Deferred<TimelineWindow?>)
    private val pending = mutableMapOf<Boolean, Pending>()
    private var order: Job? = null

    fun warm(first: SessionPageEdge?, other: SessionPageEdge?) {
        val lead = first?.let(::request)
        val second = other?.let(::request)
        order?.cancel()
        order = scope.launch {
            lead?.await()
            second?.start()
        }
    }

    fun request(edge: SessionPageEdge): Deferred<TimelineWindow?> {
        val previous = pending[edge.older]
        if (previous?.edge == edge) return previous.result
        previous?.result?.cancel()
        val result = scope.async(start = CoroutineStart.LAZY) {
            try {
                read(edge)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w("SessionPage", "读取相邻页失败", e)
                null
            }
        }
        pending[edge.older] = Pending(edge, result)
        return result
    }

    fun forget(edge: SessionPageEdge) {
        if (pending[edge.older]?.edge == edge) pending.remove(edge.older)?.result?.cancel()
    }

    fun clear() {
        order?.cancel()
        order = null
        pending.values.forEach { it.result.cancel() }
        pending.clear()
    }
}
