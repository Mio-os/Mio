package com.mine.mio.core.tools.local.google

import com.mine.mio.core.model.cache.SynchronizedLruCache

// 结果缓存 TTL + 同域冷却闸（纯 Kotlin，三端共用）。
internal class GoogleCache(
    private val ttlMs: Long = DEFAULT_TTL_MS,
    maxEntries: Int = 32,
) {
    private class Entry(val text: String, val at: Long)

    private val store = SynchronizedLruCache<String, Entry>(maxEntries)
    private var lastGrabAt = 0L

    fun get(key: String, now: Long): Cached? {
        val e = store.get(key) ?: return null
        if (now - e.at >= ttlMs) return null
        return Cached(e.text, fresh = true)
    }

    fun put(key: String, text: String, now: Long) {
        store.put(key, Entry(text, now))
    }

    fun cooldownRemaining(now: Long): Long {
        if (lastGrabAt == 0L) return 0
        val since = now - lastGrabAt
        return if (since >= COOLDOWN_MS) 0 else COOLDOWN_MS - since
    }

    fun markGrab(now: Long) {
        lastGrabAt = now
    }

    fun clear() {
        store.clear()
        lastGrabAt = 0L
    }

    data class Cached(val text: String, val fresh: Boolean)

    companion object {
        const val DEFAULT_TTL_MS = 10 * 60 * 1000L
        const val COOLDOWN_MS = 2_000L
    }
}
