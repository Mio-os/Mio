package com.mine.mio.core.domain.task

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

// 后台预压缩候选摘要草稿：绑定精确折叠区间与模型指纹，撞线时仅指纹完全一致才零等待复用。
data class PreCompactionDraft(
    val foldedFromId: String,
    val foldedToId: String,
    val modelId: String,
    val content: String,
    val chunkCount: Int,
    val createdAt: Long = System.currentTimeMillis(),
)

// 进程级后台预压缩缓存与熔断器（纯 JVM，按会话隔离、零 Room 改动）：
// - 同一会话单槽防重入；
// - 连续失败 3 次自动熔断，避免死循环白耗后台 Token；
// - 历史分叉/编辑/删会话时自然失配或自动清空。
class PreCompactionCache(
    private val maxConsecutiveFailures: Int = DEFAULT_MAX_FAILURES,
) {
    private val drafts = ConcurrentHashMap<String, PreCompactionDraft>()
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    private val failures = ConcurrentHashMap<String, AtomicInteger>()

    fun peek(sessionId: String): PreCompactionDraft? = drafts[sessionId]

    fun put(sessionId: String, draft: PreCompactionDraft) {
        drafts[sessionId] = draft
        failures.remove(sessionId)
    }

    // 精确指纹消费：仅当折叠起止锚点与模型 ID 完全一致时消费并返回草稿；不匹配保留清除并返回 null。
    fun consumeMatching(
        sessionId: String,
        foldedFromId: String,
        foldedToId: String,
        modelId: String,
    ): PreCompactionDraft? {
        val current = drafts[sessionId] ?: return null
        val matched = current.foldedFromId == foldedFromId &&
            current.foldedToId == foldedToId &&
            current.modelId == modelId
        if (!matched) return null
        return if (drafts.remove(sessionId, current)) current else null
    }

    fun tryAcquireInFlight(sessionId: String): Boolean = inFlight.add(sessionId)

    fun releaseInFlight(sessionId: String) {
        inFlight.remove(sessionId)
    }

    fun recordFailure(sessionId: String): Int =
        failures.computeIfAbsent(sessionId) { AtomicInteger(0) }.incrementAndGet()

    fun isCircuitOpen(sessionId: String): Boolean =
        (failures[sessionId]?.get() ?: 0) >= maxConsecutiveFailures

    fun clearSession(sessionId: String) {
        drafts.remove(sessionId)
        inFlight.remove(sessionId)
        failures.remove(sessionId)
    }

    companion object {
        const val DEFAULT_MAX_FAILURES = 3
    }
}
