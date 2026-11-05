package com.mine.minechat.core.knowledge.search

import java.util.concurrent.ConcurrentHashMap

// 查询向量的进程内缓存（TTL 过期 + 条数封顶）：同一问句重复检索不再重复打嵌入接口。
// 键含问句全文不用哈希（防撞键静默错检索）；时钟可注入；get 返回的数组只读。
internal class QueryVectorCache(
    private val ttlNanos: Long = DEFAULT_TTL_NANOS,
    private val cap: Int = DEFAULT_CAP,
    private val clock: () -> Long = System::nanoTime,
) {
    private val entries = ConcurrentHashMap<String, Entry>()

    // 命中且未过期返回向量；过期即顺手移除并返回 null。
    fun get(key: String): FloatArray? {
        val hit = entries[key] ?: return null
        if (clock() - hit.atNanos > ttlNanos) {
            entries.remove(key)
            return null
        }
        return hit.vector
    }

    fun put(key: String, vector: FloatArray) {
        if (entries.size >= cap) {
            evict()
        }
        entries[key] = Entry(vector, clock())
    }

    // 先清过期项；仍满则丢取得最早的一条。
    private fun evict() {
        val now = clock()
        entries.entries.removeAll { now - it.value.atNanos > ttlNanos }
        if (entries.size >= cap) {
            entries.entries.minByOrNull { it.value.atNanos }?.let { entries.remove(it.key) }
        }
    }

    private class Entry(val vector: FloatArray, val atNanos: Long)

    companion object {
        // 10 分钟：覆盖同一轮对话里反复检索/重试的窗口。
        const val DEFAULT_TTL_NANOS: Long = 600L * 1_000_000_000L

        // 16 条问句，封顶约 200KB。
        const val DEFAULT_CAP: Int = 16
    }
}