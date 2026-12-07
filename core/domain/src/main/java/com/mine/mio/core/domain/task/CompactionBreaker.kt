package com.mine.mio.core.domain.task

// 自动压缩熔断（第三层保障，对齐 ZCode 的刹车思路；进程级、按会话隔离、不落库）：
// ① 自动档连续失败 N 次 → 暂停本会话自动压缩；
// ② 压缩后连续 N 次仍越线（压不动）→ 暂停并提示（不再反复空转）。
// 手动 /compact 不受熔断限制。
class CompactionBreaker(
    private val maxConsecutiveFailures: Int = 3,
    private val maxConsecutiveStillOver: Int = 3,
) {
    private val failures = HashMap<String, Int>()
    private val stillOver = HashMap<String, Int>()
    private val paused = HashSet<String>()

    fun isPaused(sessionId: String): Boolean = sessionId in paused

    fun pausedReason(sessionId: String): String? = when {
        sessionId !in paused -> null
        (failures[sessionId] ?: 0) >= maxConsecutiveFailures -> "自动压缩连续失败 $maxConsecutiveFailures 次，已暂停本会话自动压缩"
        else -> "压缩后连续 $maxConsecutiveStillOver 次仍越线，已暂停本会话自动压缩"
    }

    fun noteAutoFailure(sessionId: String) {
        val next = (failures[sessionId] ?: 0) + 1
        failures[sessionId] = next
        if (next >= maxConsecutiveFailures) paused += sessionId
    }

    fun noteAutoSuccess(sessionId: String) {
        failures.remove(sessionId)
        stillOver.remove(sessionId)
    }

    // 一次成功压缩后，估算仍越线：累计「压不动」次数
    fun noteStillOver(sessionId: String) {
        val next = (stillOver[sessionId] ?: 0) + 1
        stillOver[sessionId] = next
        if (next >= maxConsecutiveStillOver) paused += sessionId
    }

    fun clear(sessionId: String) {
        failures.remove(sessionId)
        stillOver.remove(sessionId)
        paused.remove(sessionId)
    }
}
