package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

/**
 * **按字节预算的 LRU**（T17 第三步，2026-10-12）。
 *
 * 为什么需要新原语：房内既有的 [com.mine.minechat.core.model.cache.SynchronizedLruCache] 只支持
 * **条目数**上限，而本场景单条重量差异极大（普通卡 2–8 MiB，本卡 1024×4096 ARGB = 16.8 MiB）——
 * 按条数设 4 条 = 小卡浪费、大卡 67 MiB 超支。故预算口径必须是**字节**。
 *
 * 为什么**私有**而非扩公共原语（2026-10-12 外部评审裁决）：当前只证明了富内容快照链路有此需求，
 * 尚未证明公共缓存原语有普遍扩展需要 ⇒ 不动 `core:model`，避免影响面外溢。
 *
 * **刻意纯 Kotlin、零 Android**（与 `SynchronizedLruCache` 同款理由）：`android.util.LruCache` 在
 * 本地单测里是空壳 stub，逐出行为测不了；本类可对预算/逐出/超支拒收逐条断言。
 *
 * ## 语义
 * - [get] 命中即刷新新鲜度（`accessOrder = true` ⇒ 读即写，故读也须进锁）；
 * - [put] 一图超 [budgetBytes] ⇒ **拒收**（返回 false；调用方照常显示，只是不入缓存）；
 * - 逐出 = 从**最久未访问**端挤，直至占用回到预算内（**不是**按条数）；
 * - 逐出只丢引用，**不 recycle**——位图可能仍被 Compose 绘制节点持有（T17 裁决第 5 条）。
 */
internal class ByteBudgetLru<K : Any, V : Any>(
    budgetBytes: Int,
    private val sizeOf: (V) -> Int,
) {

    init {
        require(budgetBytes > 0) { "预算必须为正数：$budgetBytes" }
    }

    private val lock = Any()
    private val map = LinkedHashMap<K, V>(16, 0.75f, true)

    @Volatile
    private var budget: Int = budgetBytes

    private var used = 0
    private var evictedCount = 0
    private var rejectedCount = 0

    /** 当前占用（字节，账面值——非进程实际内存，见类 KDoc 与 T17 验收第 4 条）。 */
    val usedBytes: Int get() = synchronized(lock) { used }

    val size: Int get() = synchronized(lock) { map.size }

    val evicted: Int get() = synchronized(lock) { evictedCount }

    /** 超预算被拒收的条目数（单图 > 预算）。 */
    val rejected: Int get() = synchronized(lock) { rejectedCount }

    /** 命中返回值并刷新其新鲜度；未命中返 null。 */
    fun get(key: K): V? = synchronized(lock) { map[key] }

    /**
     * 写入（同键覆盖）并按字节预算逐出。返回 false = **单图超预算被拒收**（未入缓存）。
     */
    fun put(key: K, value: V): Boolean {
        val entryBytes = sizeOf(value)
        synchronized(lock) {
            if (entryBytes > budget) {
                rejectedCount++
                return false
            }
            map.remove(key)?.let { used -= sizeOf(it) } // 同键覆盖：先扣旧值
            map[key] = value
            used += entryBytes
            evictLocked()
            return true
        }
    }

    /** 预算变更（压测阶梯用）：调小即立刻逐出至新预算内。 */
    fun rebudget(newBudgetBytes: Int) {
        require(newBudgetBytes > 0) { "预算必须为正数：$newBudgetBytes" }
        synchronized(lock) {
            budget = newBudgetBytes
            evictLocked()
        }
    }

    val budgetBytes: Int get() = budget

    fun clear() = synchronized(lock) {
        map.clear()
        used = 0
    }

    /** 逐出至预算内（调用方持锁）。逐出**只丢引用**，绝不 recycle。 */
    private fun evictLocked() {
        while (used > budget) {
            val eldest = map.entries.firstOrNull() ?: break
            map.remove(eldest.key)
            used -= sizeOf(eldest.value)
            evictedCount++
        }
    }
}
