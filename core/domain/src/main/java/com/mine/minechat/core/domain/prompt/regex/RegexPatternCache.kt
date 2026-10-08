package com.mine.minechat.core.domain.prompt.regex

/**
 * 编译产物（[RegexEngine.parsePattern] 的结果）：正则 + g 旗标 + 命名组近似标志。
 */
internal class CompiledRegex(val rx: Regex, val global: Boolean, val hasNamed: Boolean)

/**
 * 进程级正则编译缓存（2026-10-08 显示换肤通道 v2 · D5）。
 *
 * 动因：旧形态每次 `run` 都对每条脚本 `Regex(...)` 重编译（`RegexEngine.parsePattern`），
 * 而显示通道**每帧每 part** 都会跑一遍——Android 的 `java.util.regex` 由 ICU 承载，
 * `Pattern.compile` 不是零成本（239 字符多分支模式尤甚）。键 = `findRegex` 原文即完备：
 * 解析/旗标/body 全是该字符串的纯函数（见 [RegexEngine] 的 parsePattern 语义）。
 *
 * 只缓存**编译成功**的产物（失败模式每条都抛一次异常，代价远小于 ICU 编译，且不必为
 * 「编译死」维护负缓存哨兵）；[MAX_ENTRIES] 有界，键为脚本表里的短字符串、值为编译后
 * 正则对象，内存有界。并发：冷路径（主线程）与流式路径（Dispatchers.Default）并发读写，
 * synchronized 整体加锁（同 MarkdownParseCache / HighlightCache 先例）。
 */
internal object RegexPatternCache {

    /** 条目上限：远超单份预设的脚本量（Izumi 级预设 30 条），满逐出最久未用。 */
    private const val MAX_ENTRIES = 256

    // accessOrder=true：get 也刷新新鲜度，实现真 LRU 逐出
    private val store = object : LinkedHashMap<String, CompiledRegex>(MAX_ENTRIES + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CompiledRegex>): Boolean = size > MAX_ENTRIES
    }

    fun get(pattern: String): CompiledRegex? = synchronized(store) { store[pattern] }

    fun put(pattern: String, compiled: CompiledRegex) = synchronized(store) { store[pattern] = compiled }

    /** 测试专用：清空（单测互不污染）。 */
    fun clearForTest() = synchronized(store) { store.clear() }
}