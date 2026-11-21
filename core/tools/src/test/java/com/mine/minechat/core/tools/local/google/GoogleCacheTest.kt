package com.mine.minechat.core.tools.local.google

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// GoogleCache 契约测试：TTL 过期、命中、同域冷却、清空。
class GoogleCacheTest {

    @Test
    fun `TTL 内命中过期未命中`() {
        val cache = GoogleCache(ttlMs = 10_000)
        cache.put("k", "v", now = 1_000)
        assertEquals("v", cache.get("k", now = 5_000)?.text)
        assertNull(cache.get("k", now = 11_500), "超过 TTL 应未命中")
    }

    @Test
    fun `同键覆盖取新值`() {
        val cache = GoogleCache()
        cache.put("k", "a", now = 1)
        cache.put("k", "b", now = 2)
        assertEquals("b", cache.get("k", now = 3)?.text)
    }

    @Test
    fun `从未抓取无冷却`() {
        val cache = GoogleCache()
        assertEquals(0, cache.cooldownRemaining(now = 1_000))
    }

    @Test
    fun `冷却窗口内需等待窗口外归零`() {
        val cache = GoogleCache()
        cache.markGrab(now = 10_000)
        assertEquals(GoogleCache.COOLDOWN_MS - 500, cache.cooldownRemaining(now = 10_500))
        assertEquals(0, cache.cooldownRemaining(now = 10_000 + GoogleCache.COOLDOWN_MS))
    }

    @Test
    fun `clear 重置缓存与冷却`() {
        val cache = GoogleCache()
        cache.put("k", "v", now = 1)
        cache.markGrab(now = 1)
        cache.clear()
        assertNull(cache.get("k", now = 2))
        assertEquals(0, cache.cooldownRemaining(now = 2))
    }

    @Test
    fun `命中产物带 fresh 标记`() {
        val cache = GoogleCache()
        cache.put("k", "v", now = 1)
        assertTrue(cache.get("k", now = 2)?.fresh == true)
    }

    @Test
    fun `超容量逐出最旧键`() {
        val cache = GoogleCache(ttlMs = 60_000, maxEntries = 2)
        cache.put("a", "1", now = 1)
        cache.put("b", "2", now = 2)
        cache.put("c", "3", now = 3)
        assertNull(cache.get("a", now = 4), "容量 2 时写入 c 应逐出 a")
        assertEquals("2", cache.get("b", now = 4)?.text)
        assertEquals("3", cache.get("c", now = 4)?.text)
    }
}
