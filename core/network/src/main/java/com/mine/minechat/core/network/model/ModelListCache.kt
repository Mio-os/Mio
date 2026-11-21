package com.mine.minechat.core.network.model

import com.mine.minechat.core.model.ModelInfo
import java.util.concurrent.ConcurrentHashMap

// 模型目录的进程内结果缓存：TTL 过期 + 条数封顶；时钟可注入，线程安全（ConcurrentHashMap）
internal class ModelListCache(
    private val ttlNanos: Long = DEFAULT_TTL_NANOS,
    private val cap: Int = DEFAULT_CAP,
    private val clock: () -> Long = System::nanoTime,
) {
    private val entries = ConcurrentHashMap<String, Entry>()

    // 命中且未过期返回列表；过期即顺手移除并返回 null
    fun get(key: String): List<ModelInfo>? {
        val hit = entries[key] ?: return null
        if (clock() - hit.atNanos > ttlNanos) {
            entries.remove(key)
            return null
        }
        return hit.models
    }

    fun put(key: String, models: List<ModelInfo>) {
        if (entries.size >= cap) {
            evict()
        }
        entries[key] = Entry(models, clock())
    }

    // 先清过期项；仍满则丢「取得最早」的一条
    private fun evict() {
        val now = clock()
        entries.entries.removeAll { now - it.value.atNanos > ttlNanos }
        if (entries.size >= cap) {
            entries.entries.minByOrNull { it.value.atNanos }?.let { entries.remove(it.key) }
        }
    }

    private class Entry(val models: List<ModelInfo>, val atNanos: Long)

    companion object {
        // 5 分钟 TTL：覆盖「进模型页 ↔ 退出去」的往返
        const val DEFAULT_TTL_NANOS: Long = 300L * 1_000_000_000L

        // 8 家提供商：键 = 提供商 + 配置指纹
        const val DEFAULT_CAP: Int = 8
    }
}