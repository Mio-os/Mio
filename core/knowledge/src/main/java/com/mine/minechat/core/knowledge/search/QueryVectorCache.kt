package com.mine.minechat.core.knowledge.search

import java.util.concurrent.ConcurrentHashMap

/**
 * 查询向量的进程内缓存（2026-09-25，性能债务 #9 后半）：TTL 过期 + 条数封顶。
 *
 * 为什么值一条缓存：一次 `search_knowledge` 要**先调一次嵌入接口**才谈得上本地打分 —— 同一问句被重复检索
 * （模型连问两次 / 用户重试 / 同轮多库各搜一遍）时，那是白付的一次网络往返（几百毫秒 + 计费）。
 * 向量是 `(模型, 维度, 问句)` 的确定性函数 ⇒ 缓存不会「给旧值」。
 *
 * 键含**问句全文，不用哈希**：32 位哈希一旦撞上，就会把**另一个问句**的向量当成这个问句的，检索结果静默跑偏
 * —— 这类错没有报错、没有日志，只有「偶尔答非所问」。全文做键不可能撞，量级也只是几条短字符串。
 *
 * 时钟可注入（[clock]），测试不依赖真实时间；[get] 返回的数组**只读**，调用方不得改写（缓存与调用方共用同一实例）。
 *
 * 线程安全：调用方是工具层的并发检索，故用 [ConcurrentHashMap]，不做单飞（in-flight 去重）。
 * 姊妹实现 = `core:network` 的 `ModelListCache`（同样 TTL + 封顶 + 可注入时钟；两模块无依赖边，
 * 各自留一份是本仓「模块内自持小件」的先例，同 `feature:chat/LruMap`。**第三个出现时再谈上提**）。
 */
internal class QueryVectorCache(
    private val ttlNanos: Long = DEFAULT_TTL_NANOS,
    private val cap: Int = DEFAULT_CAP,
    private val clock: () -> Long = System::nanoTime,
) {
    private val entries = ConcurrentHashMap<String, Entry>()

    /** 命中且未过期返回向量；过期即顺手移除并返回 null。 */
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

    /** 先清过期项；仍满则丢「取得最早」的一条（键空间自然封顶，不必维护真正的 LRU 链）。 */
    private fun evict() {
        val now = clock()
        entries.entries.removeAll { now - it.value.atNanos > ttlNanos }
        if (entries.size >= cap) {
            entries.entries.minByOrNull { it.value.atNanos }?.let { entries.remove(it.key) }
        }
    }

    private class Entry(val vector: FloatArray, val atNanos: Long)

    companion object {
        /** 10 分钟：覆盖「同一轮对话里反复检索 / 重试」这段窗口；再长也只是占内存，收益不再增加。 */
        const val DEFAULT_TTL_NANOS: Long = 600L * 1_000_000_000L

        /** 16 条问句：单设备的并发检索面就这量级；每条按 3072 维 float 计约 12KB ⇒ 封顶约 200KB。 */
        const val DEFAULT_CAP: Int = 16
    }
}