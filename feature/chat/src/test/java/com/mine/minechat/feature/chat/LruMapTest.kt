package com.mine.minechat.feature.chat

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [LruMap] 单测：容量逐出 + `get` 刷新新鲜度（accessOrder=true 的核心语义）。
 * 之所以能在此纯 JVM 单测：本类刻意不用 `android.util.LruCache`（本地单测里是空壳 stub，测不了逐出）。
 */
class LruMapTest {

    @Test
    fun `容量满时逐出最久未用键`() {
        val map = LruMap<String, Int>(3)
        map["a"] = 1
        map["b"] = 2
        map["c"] = 3
        // 插入第 4 个 ⇒ 逐出最久未用的 a（b/c/d 是最近三次写）
        map["d"] = 4

        assertEquals(3, map.size)
        assertFalse(map.containsKey("a"), "最久未用的键应被逐出")
        assertEquals(listOf("b", "c", "d"), map.keys.toList(), "逐出后仍保持插入顺序（b 现为最久未用）")
    }

    @Test
    fun `get 刷新新鲜度使被读键免于逐出`() {
        val map = LruMap<String, Int>(3)
        map["a"] = 1
        map["b"] = 2
        map["c"] = 3
        // 读 a ⇒ a 成为最近使用 ⇒ 下一个被逐出的应是 b
        assertEquals(1, map["a"])
        map["d"] = 4

        assertEquals(3, map.size)
        assertTrue(map.containsKey("a"), "被 get 触碰过的键应保活")
        assertFalse(map.containsKey("b"), "未触碰的 b 才是最久未用")
    }

    @Test
    fun `重写已有键不增长容量且刷新新鲜度`() {
        val map = LruMap<String, Int>(2)
        map["a"] = 1
        map["b"] = 2
        map["a"] = 11 // 重写 = 一次访问 ⇒ a 变最新，b 变最久未用
        map["c"] = 3

        assertEquals(2, map.size)
        assertEquals(11, map["a"])
        assertFalse(map.containsKey("b"), "重写 a 后 b 应成为逐出对象")
    }

    @Test
    fun `容量为 1 时只保留最近一次写入`() {
        val map = LruMap<String, Int>(1)
        map["a"] = 1
        map["b"] = 2

        assertEquals(1, map.size)
        assertEquals(2, map["b"])
        assertFalse(map.containsKey("a"))
    }
}