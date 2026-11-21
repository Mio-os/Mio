package com.mine.minechat.core.domain.prompt.regex

import com.mine.minechat.core.model.cache.SynchronizedLruCache

// 编译产物：正则 + g 旗标 + 命名组近似标志
internal class CompiledRegex(val rx: Regex, val global: Boolean, val hasNamed: Boolean)

// 进程级正则编译缓存：键 = findRegex 原文，只缓存编译成功的产物；并发由 SynchronizedLruCache 单锁互斥。
internal object RegexPatternCache {

    // 条目上限：远超单份预设脚本量，满逐出最久未用
    private const val MAX_ENTRIES = 256

    private val store = SynchronizedLruCache<String, CompiledRegex>(MAX_ENTRIES)

    fun get(pattern: String): CompiledRegex? = store.get(pattern)

    fun put(pattern: String, compiled: CompiledRegex) = store.put(pattern, compiled)

    // 测试专用：清空缓存
    fun clearForTest() = store.clear()
}