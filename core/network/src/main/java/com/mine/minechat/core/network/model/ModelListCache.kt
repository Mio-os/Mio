package com.mine.minechat.core.network.model

import com.mine.minechat.core.model.ModelInfo
import java.util.concurrent.ConcurrentHashMap

/**
 * 模型目录的进程内结果缓存（2026-09-25，性能债务 #5）：TTL 过期 + 条数封顶。
 *
 * 从 [RemoteModelRepositoryImpl] 抽出来单独成类，只为**可测**：TTL / 封顶 / 键失配这三条判据都是
 * 「写错也不报错、只表现为多打一次网络或永远看不到新模型」的静默失效，靠读代码不足以确信。
 * 时钟可注入（[clock]），测试里不依赖真实时间。
 *
 * 线程安全：调用方是 `Dispatchers.IO` 上的并发请求，故用 [ConcurrentHashMap]，不做单飞（in-flight 去重）。
 * 姊妹实现 = `core:knowledge` 的 `QueryVectorCache`（2026-09-25，性能债务 #9；同样 TTL + 封顶 + 可注入时钟。
 * 两模块无依赖边，各自留一份是本仓「模块内自持小件」的先例，同 `feature:chat/LruMap`。**第三个出现时再谈上提**）。
 */
internal class ModelListCache(
    private val ttlNanos: Long = DEFAULT_TTL_NANOS,
    private val cap: Int = DEFAULT_CAP,
    private val clock: () -> Long = System::nanoTime,
) {
    private val entries = ConcurrentHashMap<String, Entry>()

    /** 命中且未过期返回列表；过期即顺手移除并返回 null。 */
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

    /** 先清过期项；仍满则丢「取得最早」的一条（键空间自然封顶，不必维护真正的 LRU 链）。 */
    private fun evict() {
        val now = clock()
        entries.entries.removeAll { now - it.value.atNanos > ttlNanos }
        if (entries.size >= cap) {
            entries.entries.minByOrNull { it.value.atNanos }?.let { entries.remove(it.key) }
        }
    }

    private class Entry(val models: List<ModelInfo>, val atNanos: Long)

    companion object {
        /** 5 分钟：够短到「刚在服务商加了模型」不至于看不见，够长到覆盖「进模型页 ↔ 退出去」的往返。 */
        const val DEFAULT_TTL_NANOS: Long = 300L * 1_000_000_000L

        /** 8 家提供商：键 = 提供商 + 配置指纹，一台设备不可能同时盯着更多；每条只是一个字符串列表。 */
        const val DEFAULT_CAP: Int = 8
    }
}