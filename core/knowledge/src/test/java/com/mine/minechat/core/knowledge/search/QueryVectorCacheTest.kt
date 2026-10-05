package com.mine.minechat.core.knowledge.search

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

/**
 * 查询向量缓存判据单测（[QueryVectorCache]，性能债务 #9）。
 *
 * 为什么值一条测试：它的三条判据（TTL / 封顶 / 键）**写错都不报错**——只表现为「多打一次嵌入接口」或
 * 「拿到别的问句的向量」（后者是静默错检索，最难发现）。时钟注入，故不依赖真实等待。
 */
class QueryVectorCacheTest {

    private fun vector(vararg v: Float) = floatArrayOf(*v)

    @Test
    fun `未过期命中同一实例`() {
        var now = 0L
        val cache = QueryVectorCache(ttlNanos = 100, clock = { now })
        val v = vector(1f, 2f)
        cache.put("q", v)

        now = 100 // 恰好在阈值上：判定用 `>`，故仍算命中
        assertSame(v, cache.get("q"))

        now = 101 // 越过阈值 ⇒ 过期
        assertNull(cache.get("q"))
        assertNull(cache.get("q"), "过期项应被顺手移除，第二次仍为空")
    }

    @Test
    fun `键含问句全文而不是哈希`() {
        val cache = QueryVectorCache(clock = { 0L })
        cache.put("kb1|p1|m|3072|今天天气怎么样", vector(1f))
        // 换个问句 / 换个维度配置 / 换个库，都不该命中（否则会把别的问句的向量当成这个问句的）
        assertNull(cache.get("kb1|p1|m|3072|今天天气如何"))
        assertNull(cache.get("kb1|p1|m|1536|今天天气怎么样"))
        assertNull(cache.get("kb2|p1|m|3072|今天天气怎么样"))
    }

    @Test
    fun `封顶后丢取得最早的一条而非全部`() {
        var now = 0L
        val cache = QueryVectorCache(ttlNanos = Long.MAX_VALUE, cap = 2, clock = { now })

        cache.put("a", vector(1f)); now = 10
        cache.put("b", vector(2f)); now = 20
        cache.put("c", vector(3f)) // 触发淘汰：丢 a，留下 b、c

        assertNull(cache.get("a"))
        assertArrayEquals(vector(2f), cache.get("b"))
        assertArrayEquals(vector(3f), cache.get("c"))
    }

    @Test
    fun `封顶时优先清过期项而不是丢活条目`() {
        var now = 0L
        val cache = QueryVectorCache(ttlNanos = 100, cap = 2, clock = { now })

        cache.put("stale", vector(9f)) // t=0
        now = 500 // 该条已过期
        cache.put("fresh", vector(1f)) // t=500（未触发淘汰：size 2 > cap 2 为假，先填满）
        cache.put("third", vector(2f)) // 触发淘汰：过期项被清，fresh 与 third 都留下

        assertNull(cache.get("stale"))
        assertArrayEquals(vector(1f), cache.get("fresh"))
        assertArrayEquals(vector(2f), cache.get("third"))
    }

    @Test
    fun `默认上限与默认时长是本文件声明的值`() {
        // 只钉住「默认值没被改小」：容量按 3072 维 float 算约 200KB，TTL 10 分钟；改小会静默削收益
        assertEquals(16, QueryVectorCache.DEFAULT_CAP)
        assertEquals(600L * 1_000_000_000L, QueryVectorCache.DEFAULT_TTL_NANOS)
    }
}