package com.mine.minechat.core.network.model

import com.mine.minechat.core.model.ModelInfo
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

/**
 * 模型目录缓存判据单测（[ModelListCache]，性能债务 #5）。
 *
 * 为什么值一条测试：TTL / 封顶 / 键失配三条判据**写错都不报错**——只表现为「多打一次网络」或
 * 「永远看不到新模型」，读代码与跑编译都发现不了。时钟注入，故不依赖真实等待。
 */
class ModelListCacheTest {

    private fun models(vararg ids: String) =
        ids.map { ModelInfo(id = it, wireId = it, name = it, providerId = "p") }

    @Test
    fun `未过期命中同一实例`() {
        var now = 0L
        val cache = ModelListCache(ttlNanos = 100, clock = { now })
        val list = models("gpt-4o")
        cache.put("k", list)

        now = 100 // 恰好在阈值上：判定用 `>`，故仍算命中
        assertSame(list, cache.get("k"))

        now = 101 // 越过阈值 ⇒ 过期
        assertNull(cache.get("k"))
        assertNull(cache.get("k"), "过期项应被顺手移除，第二次仍为空")
    }

    @Test
    fun `键失配不命中`() {
        val cache = ModelListCache(clock = { 0L })
        cache.put("providerA|OpenAI|https://a|/v1|1", models("m1"))
        assertNull(cache.get("providerA|OpenAI|https://b|/v1|1"), "只换了地址就不该命中")
        assertNull(cache.get("providerA|OpenAI|https://a|/v1|2"), "只换了密钥指纹也不该命中")
    }

    @Test
    fun `封顶后丢取得最早的一条而非全部`() {
        var now = 0L
        val cache = ModelListCache(ttlNanos = Long.MAX_VALUE, cap = 2, clock = { now })

        cache.put("a", models("m1")); now = 10
        cache.put("b", models("m2")); now = 20
        cache.put("c", models("m3")) // 触发淘汰：丢 a，留下 b、c

        assertNull(cache.get("a"))
        assertEquals("m2", cache.get("b")?.first()?.id)
        assertEquals("m3", cache.get("c")?.first()?.id)
    }

    @Test
    fun `封顶时优先清过期项而不是丢活条目`() {
        var now = 0L
        val cache = ModelListCache(ttlNanos = 100, cap = 2, clock = { now })

        cache.put("stale", models("old")) // t=0
        now = 500 // 该条已过期
        cache.put("fresh", models("new")) // t=500（未触发淘汰：size 2 > cap 2 为假，先填满）
        cache.put("third", models("x")) // 触发淘汰：过期项被清，fresh 与 third 都留下

        assertNull(cache.get("stale"))
        assertEquals("new", cache.get("fresh")?.first()?.id)
        assertEquals("x", cache.get("third")?.first()?.id)
    }

    @Test
    fun `空列表也是有效结果（不因 falsy 被当成未命中）`() {
        val cache = ModelListCache(clock = { 0L })
        cache.put("k", emptyList())
        assertEquals(emptyList<ModelInfo>(), cache.get("k"))
    }
}