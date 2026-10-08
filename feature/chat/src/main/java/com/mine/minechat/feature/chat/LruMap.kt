package com.mine.minechat.feature.chat

/**
 * 有界 LRU 映射（2026-09-25 性能整改 Phase 4）：容量满则逐出**最久未用**键，内存有界。
 *
 * 形态与 [com.mine.minechat.core.model.cache.SynchronizedLruCache] 同源（`LinkedHashMap(accessOrder = true)`
 * + `removeEldestEntry`），差别在**本类刻意不加锁**（理由见下「仅限主线程」段）。
 * **刻意不用 `android.util.LruCache`**：① 风格与既有缓存一致，团队只有一种心智模型；② 纯 JVM 类，
 * 可直接进本模块 JUnit 单测（`android.util.LruCache` 在本地单测里是空壳 stub，测不了逐出行为）。
 *
 * ⚠ **仅限主线程访问**（不加锁，也不做并发容器）：全部读写点都在 viewModelScope（默认 Main.immediate）
 * 与组合/snapshotFlow 内，`withContext(NonCancellable)` 只影响取消语义、**不换调度器**。
 * 加锁会掩盖「调用点跑到了别的线程」这一契约破坏，反而不如让它当场暴露。
 *
 * `accessOrder = true` 的关键语义：`get` 也算一次访问 ⇒ 反复读的键自动保活、**永不被逐出**
 * （`ChatSessionManager` 里「当前会话每次读都触碰」正是靠这条保证当前会话不被驱逐）。
 */
internal class LruMap<K, V>(private val maxEntries: Int) :
    LinkedHashMap<K, V>(maxEntries + 1, 0.75f, true) {

    init {
        require(maxEntries > 0) { "maxEntries 必须为正数：$maxEntries" }
    }

    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>): Boolean = size > maxEntries
}