package com.mine.minechat.core.model.cache

/**
 * 有界 LRU 缓存原语：条目数超过 [maxEntries] 即逐出**最久未用**的一项，内存有界。
 *
 * `get` 也算一次访问（`accessOrder = true`）⇒ 反复读的键自动保活、在后续 [put] 下不被逐出；
 * 这正是「当前会话 / 当前屏内 part 每次读都触碰，因而不会被新条目挤掉」这类调用点所依赖的语义。
 * 键与值必须非空（[K] / [V] 上界为 `Any`），缓存里不存在 null 槽位。
 *
 * **为什么 `synchronized` 单锁**：这类缓存的读写方天然分布在两处——主线程的组合期（首帧初值 /
 * 同步 best-effort 命中查询）与 `Dispatchers.Default` 的现算回写路径。两侧都会写 ⇒ 是双写者，
 * 必须互斥；`LinkedHashMap` 本身非线程安全，且 `accessOrder = true` 下连 [get] 都会改内部链表
 * （读即写），所以**读也必须进锁**。单锁即够：临界区只碰一个 map 的指针操作，无阻塞调用、
 * 无嵌套加锁，锁竞争代价远低于被它保护的那次重算。
 *
 * **为什么不用 `android.util.LruCache`**：它在本地 JVM 单测里是空壳 stub——
 * `android.jar` 的方法体在单测运行时全部抛 `RuntimeException` 或返回默认值，逐出行为
 * **测不了**；本原语的容量 / 逐出顺序 / `get` 保活全部可断言（见本包单测）。
 *
 * **位置理由**：`core:model` 是全层可见的**零依赖叶子**（纯 Kotlin `java-library`，零 Android），
 * core 侧与 feature 侧都能直接依赖它，故共享原语放这里，不必为一个工具类单开模块。
 *
 * 与 `feature:chat` 的 `LruMap` 的关系：那是不加锁版，**另有其事**——它的全部读写点都在
 * viewModelScope（Main.immediate）与组合 / snapshotFlow 内，明写「仅限主线程访问」契约，
 * 加锁反而会掩盖「调用点跑到了别的线程」这一契约破坏。契约不允许主线程独享时用本原语。
 */
class SynchronizedLruCache<K : Any, V : Any>(maxEntries: Int) {

    init {
        require(maxEntries > 0) { "maxEntries 必须为正数：$maxEntries" }
    }

    private val store = object : LinkedHashMap<K, V>(maxEntries + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>): Boolean = size > maxEntries
    }

    /** 命中返回值并刷新其新鲜度；未命中返 null。 */
    fun get(key: K): V? = synchronized(store) { store[key] }

    /** 写入（同键覆盖）并触发逐出。 */
    fun put(key: K, value: V) {
        synchronized(store) { store[key] = value }
    }

    /** 清空全部条目（测试互不污染 / 上下文整体失效时用）。 */
    fun clear() {
        synchronized(store) { store.clear() }
    }

    /** 当前条目数（只读，供测试断言容量上界）。 */
    val size: Int get() = synchronized(store) { store.size }
}