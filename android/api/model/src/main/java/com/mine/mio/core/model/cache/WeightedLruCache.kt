package com.mine.mio.core.model.cache

/** Shared result cache. A draft belongs to its document owner, not to this LRU. */
class WeightedLruCache<K : Any, V : Any>(
    private val maxEntries: Int,
    private val maxWeight: Long,
    private val weigh: (K, V) -> Long,
) {
    data class Stats(val hits: Long, val misses: Long, val evictions: Long, val entries: Int, val weight: Long)
    private class Entry<V>(val value: V, val weight: Long)
    private val entries = LinkedHashMap<K, Entry<V>>(16, 0.75f, true)
    private var weight = 0L
    private var hits = 0L
    private var misses = 0L
    private var evictions = 0L

    init {
        require(maxEntries > 0 && maxWeight > 0)
    }

    @Synchronized
    fun get(key: K): V? = entries[key]?.value.also {
        if (it == null) misses++ else hits++
    }

    @Synchronized
    fun put(key: K, value: V) {
        val cost = weigh(key, value).also { require(it >= 0) }
        entries.remove(key)?.let { weight -= it.weight }
        if (cost > maxWeight) return
        entries[key] = Entry(value, cost)
        weight += cost
        val iterator = entries.entries.iterator()
        while (entries.size > maxEntries || weight > maxWeight) {
            weight -= iterator.next().value.weight
            iterator.remove()
            evictions++
        }
    }

    @Synchronized
    fun remove(key: K): V? = entries.remove(key)?.also { weight -= it.weight }?.value

    @Synchronized
    fun trimTo(targetWeight: Long) {
        val cap = targetWeight.coerceAtLeast(0L)
        if (weight <= cap) return
        val iterator = entries.entries.iterator()
        while (weight > cap && iterator.hasNext()) {
            weight -= iterator.next().value.weight
            iterator.remove()
            evictions++
        }
    }

    @Synchronized
    fun trimToFraction(fraction: Float) {
        trimTo((maxWeight * fraction.coerceIn(0f, 1f)).toLong())
    }

    @Synchronized
    fun clear() {
        entries.clear()
        weight = 0
    }

    @Synchronized
    fun stats(): Stats = Stats(hits, misses, evictions, entries.size, weight)
}
