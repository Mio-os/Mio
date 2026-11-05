package com.mine.minechat.core.model.cache

// 有界 LRU 缓存原语：超容量逐出最久未用的一项；get 也算访问（反复读的键保活）。
// synchronized 单锁（读写双写者必须互斥）；不用 android.util.LruCache（JVM 单测里是 stub，测不了）。
// 与 feature:chat 的 LruMap（不加锁、仅限主线程）是两回事；契约不允许主线程独享时用本原语
class SynchronizedLruCache<K : Any, V : Any>(maxEntries: Int) {

    init {
        require(maxEntries > 0) { "maxEntries 必须为正数：$maxEntries" }
    }

    private val store = object : LinkedHashMap<K, V>(maxEntries + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>): Boolean = size > maxEntries
    }

    // 命中返回值并刷新其新鲜度；未命中返 null
    fun get(key: K): V? = synchronized(store) { store[key] }

    // 写入（同键覆盖）并触发逐出
    fun put(key: K, value: V) {
        synchronized(store) { store[key] = value }
    }

    // 清空全部条目（测试互不污染 / 上下文整体失效时用）
    fun clear() {
        synchronized(store) { store.clear() }
    }

    // 当前条目数（只读，供测试断言容量上界）
    val size: Int get() = synchronized(store) { store.size }
}
