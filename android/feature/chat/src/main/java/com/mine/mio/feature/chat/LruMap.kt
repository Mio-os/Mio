package com.mine.mio.feature.chat

// 有界 LRU 映射：采用私有组合封装 LinkedHashMap（accessOrder = true），封死 putAll/putIfAbsent/compute 等
// 绕过权重记账的 MutableMap 后门；同时支持条目数上限（maxEntries）与估算字节预算（maxWeightBytes），
// 驱逐时同步回调 onEvict；get 也算访问，反复读的键自动保活。
// 刻意不加锁、仅限主线程访问（读写点都在 viewModelScope/组合内）；不用 android.util.LruCache（纯 JVM 可直接进单测）。
internal class LruMap<K, V>(
    private val maxEntries: Int,
    private val maxWeightBytes: Long = Long.MAX_VALUE,
    private val weigh: ((K, V) -> Long)? = null,
    private val onEvict: ((K, V) -> Unit)? = null,
) {
    private val store = LinkedHashMap<K, V>(maxEntries + 1, 0.75f, true)
    private val weights = HashMap<K, Long>()

    var totalWeightBytes: Long = 0L
        private set

    init {
        require(maxEntries > 0) { "maxEntries 必须为正数：$maxEntries" }
        require(maxWeightBytes > 0L) { "maxWeightBytes 必须为正数：$maxWeightBytes" }
    }

    val size: Int get() = store.size
    val keys: Set<K> get() = store.keys.toSet()

    fun isEmpty(): Boolean = store.isEmpty()
    fun isNotEmpty(): Boolean = store.isNotEmpty()
    fun containsKey(key: K): Boolean = store.containsKey(key)
    operator fun contains(key: K): Boolean = store.containsKey(key)

    operator fun get(key: K): V? = store[key]

    fun weightOf(key: K): Long? = weights[key]

    operator fun set(key: K, value: V) {
        put(key, value)
    }

    fun put(key: K, value: V): V? {
        val cost = weigh?.invoke(key, value)?.coerceAtLeast(0L) ?: 0L
        return putWithWeight(key, value, cost)
    }

    fun putWithWeight(key: K, value: V, weightBytes: Long): V? {
        val old = store.put(key, value)
        weights.remove(key)?.let { totalWeightBytes -= it }
        val cost = weightBytes.coerceAtLeast(0L)
        weights[key] = cost
        totalWeightBytes += cost
        evictToLimit(maxEntriesLimit = maxEntries, maxWeightLimit = maxWeightBytes, keepKey = key)
        return old
    }

    fun remove(key: K): V? {
        val removed = store.remove(key)
        weights.remove(key)?.let { totalWeightBytes -= it }
        return removed
    }

    fun clear() {
        val evicted = if (onEvict != null && store.isNotEmpty()) store.entries.map { it.key to it.value } else null
        store.clear()
        weights.clear()
        totalWeightBytes = 0L
        evicted?.forEach { (k, v) -> onEvict?.invoke(k, v) }
    }

    fun trimToFraction(fraction: Float, keepKey: K? = null) {
        val clamped = fraction.coerceIn(0f, 1f)
        val entryCap = (maxEntries * clamped).toInt().coerceAtLeast(if (keepKey != null) 1 else 0)
        val weightCap = if (maxWeightBytes == Long.MAX_VALUE) {
            Long.MAX_VALUE
        } else {
            (maxWeightBytes * clamped).toLong().coerceAtLeast(0L)
        }
        evictToLimit(maxEntriesLimit = entryCap, maxWeightLimit = weightCap, keepKey = keepKey)
    }

    fun retainOnly(keepKey: K?) {
        if (store.isEmpty()) return
        val iter = store.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (keepKey != null && entry.key == keepKey) continue
            val k = entry.key
            val v = entry.value
            iter.remove()
            weights.remove(k)?.let { totalWeightBytes -= it }
            onEvict?.invoke(k, v)
        }
    }

    private fun evictToLimit(maxEntriesLimit: Int, maxWeightLimit: Long, keepKey: K?) {
        if (store.size <= maxEntriesLimit && totalWeightBytes <= maxWeightLimit) return
        val iter = store.entries.iterator()
        while ((store.size > maxEntriesLimit || totalWeightBytes > maxWeightLimit) && iter.hasNext()) {
            val entry = iter.next()
            if (keepKey != null && entry.key == keepKey) continue
            val k = entry.key
            val v = entry.value
            iter.remove()
            weights.remove(k)?.let { totalWeightBytes -= it }
            onEvict?.invoke(k, v)
        }
    }
}
