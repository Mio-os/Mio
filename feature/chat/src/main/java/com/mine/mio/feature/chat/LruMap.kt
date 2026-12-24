package com.mine.mio.feature.chat

// 有界 LRU 映射：同时支持条目数上限（maxEntries）与估算字节预算（maxWeightBytes），
// 驱逐时同步回调 onEvict；get 也算访问，反复读的键自动保活（当前会话靠这条不被驱逐）。
// 刻意不加锁、仅限主线程访问（读写点都在 viewModelScope/组合内）；不用 android.util.LruCache（纯 JVM 可直接进单测）。
internal class LruMap<K, V>(
    private val maxEntries: Int,
    private val maxWeightBytes: Long = Long.MAX_VALUE,
    private val weigh: ((K, V) -> Long)? = null,
    private val onEvict: ((K, V) -> Unit)? = null,
) : LinkedHashMap<K, V>(maxEntries + 1, 0.75f, true) {

    private val weights = HashMap<K, Long>()

    var totalWeightBytes: Long = 0L
        private set

    init {
        require(maxEntries > 0) { "maxEntries 必须为正数：$maxEntries" }
        require(maxWeightBytes > 0L) { "maxWeightBytes 必须为正数：$maxWeightBytes" }
    }

    override fun put(key: K, value: V): V? {
        val old = super.put(key, value)
        weights.remove(key)?.let { totalWeightBytes -= it }
        val cost = weigh?.invoke(key, value)?.coerceAtLeast(0L) ?: 0L
        weights[key] = cost
        totalWeightBytes += cost
        evictToLimit(maxEntriesLimit = maxEntries, maxWeightLimit = maxWeightBytes, keepKey = key)
        return old
    }

    override fun remove(key: K): V? {
        val removed = super.remove(key)
        weights.remove(key)?.let { totalWeightBytes -= it }
        return removed
    }

    override fun remove(key: K, value: V): Boolean {
        val removed = super.remove(key, value)
        if (removed) {
            weights.remove(key)?.let { totalWeightBytes -= it }
        }
        return removed
    }

    override fun clear() {
        val evicted = if (onEvict != null && isNotEmpty()) entries.map { it.key to it.value } else null
        super.clear()
        weights.clear()
        totalWeightBytes = 0L
        evicted?.forEach { (k, v) -> onEvict?.invoke(k, v) }
    }

    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>): Boolean = false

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
        if (isEmpty()) return
        val iter = entries.iterator()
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
        if (size <= maxEntriesLimit && totalWeightBytes <= maxWeightLimit) return
        val iter = entries.iterator()
        while ((size > maxEntriesLimit || totalWeightBytes > maxWeightLimit) && iter.hasNext()) {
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
