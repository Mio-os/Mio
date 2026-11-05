package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

// 按字节预算的 LRU：供富内容快照缓存使用，单条重量差异大故以字节为预算口径。
// 语义：get 命中刷新新鲜度；单图超预算拒收；逐出从最久未访问端挤、只丢引用不 recycle。纯 Kotlin 便于单测。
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

    // 当前占用（字节，账面值）。
    val usedBytes: Int get() = synchronized(lock) { used }

    val size: Int get() = synchronized(lock) { map.size }

    val evicted: Int get() = synchronized(lock) { evictedCount }

    // 超预算被拒收的条目数（单图 > 预算）。
    val rejected: Int get() = synchronized(lock) { rejectedCount }

    // 命中返回值并刷新其新鲜度；未命中返 null。
    fun get(key: K): V? = synchronized(lock) { map[key] }

    // 写入（同键覆盖）并按字节预算逐出；返回 false = 单图超预算被拒收。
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

    // 预算变更：调小即立刻逐出至新预算内。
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

    // 逐出至预算内（调用方持锁）；只丢引用，绝不 recycle。
    private fun evictLocked() {
        while (used > budget) {
            val eldest = map.entries.firstOrNull() ?: break
            map.remove(eldest.key)
            used -= sizeOf(eldest.value)
            evictedCount++
        }
    }
}
