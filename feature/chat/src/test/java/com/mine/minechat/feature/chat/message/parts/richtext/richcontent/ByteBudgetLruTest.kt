package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [ByteBudgetLru] 的预算/逐出语义单测（纯 JVM，零 Android——本类刻意不碰 `android.util.LruCache`，
 * 理由见类 KDoc）。对应 T17 验收第 4 条：预算不超、超支拒收、未命中回退。
 */
class ByteBudgetLruTest {

    /** 定长尺寸器：直接拿 Int 当"字节数"，让断言可读。 */
    private fun cache(budget: Int) = ByteBudgetLru<String, Int>(budget) { it }

    @Test
    fun `占用按字节累计而非条目数`() {
        val c = cache(100)
        c.put("a", 40)
        c.put("b", 50)
        assertEquals(90, c.usedBytes)
        assertEquals(2, c.size)
    }

    @Test
    fun `超预算时从最久未访问端逐出`() {
        val c = cache(100)
        c.put("a", 40)
        c.put("b", 40)
        c.put("c", 40) // 120 > 100 ⇒ 挤掉最旧的 a
        assertEquals(80, c.usedBytes)
        assertNull(c.get("a"), "最久未访问的 a 应被逐出")
        assertEquals(40, c.get("b"))
        assertEquals(40, c.get("c"))
        assertEquals(1, c.evicted)
    }

    @Test
    fun `get 会刷新新鲜度从而保活`() {
        val c = cache(100)
        c.put("a", 40)
        c.put("b", 40)
        c.get("a") // 触碰 a ⇒ a 变最新，b 成为最旧
        c.put("c", 40) // 120 > 100 ⇒ 应逐出 b（而非 a）
        assertEquals(40, c.get("a"), "被 get 触碰过的 a 不该被逐出")
        assertNull(c.get("b"))
    }

    @Test
    fun `单图超预算拒收但缓存继续可用`() {
        val c = cache(100)
        assertFalse(c.put("big", 200), "单图超预算应拒收")
        assertEquals(0, c.usedBytes, "拒收不得计入占用")
        assertEquals(1, c.rejected)
        assertTrue(c.put("ok", 50), "拒收之后仍应能正常写入")
        assertEquals(50, c.usedBytes)
    }

    @Test
    fun `同键覆盖先扣旧值不虚增占用`() {
        val c = cache(100)
        c.put("k", 40)
        c.put("k", 30) // 覆盖：占用应为 30，不是 70
        assertEquals(30, c.usedBytes)
        assertEquals(1, c.size)
        assertEquals(30, c.get("k"))
    }

    @Test
    fun `预算下调立即逐出至新预算内`() {
        val c = cache(100)
        c.put("a", 40)
        c.put("b", 40)
        c.rebudget(50) // 只装得下一条
        assertEquals(40, c.usedBytes)
        assertEquals(1, c.size)
        assertEquals(40, c.get("b"), "最新的一条应留下")
    }

    @Test
    fun `清空归零`() {
        val c = cache(100)
        c.put("a", 40)
        c.clear()
        assertEquals(0, c.usedBytes)
        assertEquals(0, c.size)
    }

    @Test
    fun `预算必须为正`() {
        val failed = runCatching { cache(0) }.isFailure
        assertTrue(failed, "预算 0 应被拒绝")
    }
}
