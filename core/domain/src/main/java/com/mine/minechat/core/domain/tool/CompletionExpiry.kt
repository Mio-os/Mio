package com.mine.minechat.core.domain.tool

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Deadline index for completed session state. Changes and expiry run under the owner's lock. */
class CompletionExpiry(
    private val scope: CoroutineScope?,
    private val lock: Any,
    private val nowMs: () -> Long,
    private val expire: (String) -> Unit,
) {
    private val deadlines = mutableMapOf<String, Long>()
    private var scheduledAt: Long? = null
    private var timer: Job? = null

    fun update(sessionId: String, completedAt: Long?) {
        val deadline = completedAt?.plus(RETENTION_MS)
        if (deadlines[sessionId] == deadline) return
        if (deadline == null) deadlines.remove(sessionId) else deadlines[sessionId] = deadline
        schedule()
    }

    fun isExpired(completedAt: Long): Boolean = nowMs() >= completedAt + RETENTION_MS

    fun completedAt(sessionId: String): Long? = deadlines[sessionId]?.minus(RETENTION_MS)

    private fun schedule() {
        val scheduler = scope ?: return
        val next = deadlines.values.minOrNull()
        if (scheduledAt == next) return
        timer?.cancel()
        scheduledAt = next
        timer = next?.let { deadline ->
            scheduler.launch(start = CoroutineStart.LAZY) {
                delay((deadline - nowMs()).coerceAtLeast(1L))
                synchronized(lock) {
                    if (timer !== coroutineContext[Job]) return@synchronized
                    scheduledAt = null
                    timer = null
                    val now = nowMs()
                    val expired = deadlines.filterValues { it <= now }.keys
                    expired.forEach { sessionId ->
                        deadlines.remove(sessionId)
                        expire(sessionId)
                    }
                    schedule()
                }
            }
        }
        timer?.start()
    }

    companion object {
        const val RETENTION_MS = 5 * 60_000L
    }
}
