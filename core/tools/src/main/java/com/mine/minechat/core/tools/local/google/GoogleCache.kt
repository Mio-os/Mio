package com.mine.minechat.core.tools.local.google

import com.mine.minechat.core.model.cache.SynchronizedLruCache

// 结果缓存 TTL + 同域冷却闸（纯 Kotlin，JVM 可测；时钟由调用方注入）。
// 缓存 = 防模型重试风暴的第一道闸；冷却 = google.com 连续两次抓取的最小间隔。
internal class GoogleCache(
    private val ttlMs: Long = DEFAULT_TTL_MS,
    maxEntries: Int = 32,
) {
    private class Entry(val text: String, val at: Long)

    private val store = SynchronizedLruCache<String, Entry>(maxEntries)

    // 上次谷歌抓取的时刻；0 = 从未。
    private var lastGrabAt = 0L

    // 命中且未过期 → 缓存文本；否则 null。
    fun get(key: String, now: Long): Cached? {
        val e = store.get(key) ?: return null
        if (now - e.at >= ttlMs) return null
        return Cached(e.text, fresh = true)
    }

    fun put(key: String, text: String, now: Long) {
        store.put(key, Entry(text, now))
    }

    // 距下次可抓的剩余毫秒（0 = 可立即抓）。
    fun cooldownRemaining(now: Long): Long {
        if (lastGrabAt == 0L) return 0
        val since = now - lastGrabAt
        return if (since >= COOLDOWN_MS) 0 else COOLDOWN_MS - since
    }

    // 记一次抓取（取页前调用）。
    fun markGrab(now: Long) {
        lastGrabAt = now
    }

    // 测试互不污染。
    fun clear() {
        store.clear()
        lastGrabAt = 0L
    }

    /** 命中产物：fresh=true 表示来自缓存（调用方在头部标注）。 */
    data class Cached(val text: String, val fresh: Boolean)

    companion object {
        // 默认 TTL：10 分钟（搜索结果是短时效数据）。
        const val DEFAULT_TTL_MS = 10 * 60 * 1000L

        // 同域冷却：google.com 连续两次抓取的最小间隔。
        const val COOLDOWN_MS = 2_000L
    }
}
