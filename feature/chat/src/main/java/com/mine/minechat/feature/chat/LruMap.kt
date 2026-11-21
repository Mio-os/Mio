package com.mine.minechat.feature.chat

// 有界 LRU 映射：容量满则逐出最久未用键；get 也算访问，反复读的键自动保活（当前会话靠这条不被驱逐）。
// 刻意不加锁、仅限主线程访问（读写点都在 viewModelScope/组合内）；不用 android.util.LruCache（纯 JVM 可直接进单测）。
internal class LruMap<K, V>(private val maxEntries: Int) :
    LinkedHashMap<K, V>(maxEntries + 1, 0.75f, true) {

    init {
        require(maxEntries > 0) { "maxEntries 必须为正数：$maxEntries" }
    }

    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>): Boolean = size > maxEntries
}