package com.mine.minechat.feature.chat.composer

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [insertedSpan] 5 例（超长粘贴转文件的唯一判据）：尾部追加 / 中间插入 / 头部插入 /
 * 非插入（等长、缩短、首尾都变）/ 阈值常量。
 */
class LargePasteTest {

    @Test
    fun `尾部追加_插入段就是新增部分`() {
        val range = insertedSpan("你好", "你好世界")!!
        assertEquals(2, range.first)
        assertEquals(3, range.last)
        assertEquals("世界", "你好世界".substring(range.first, range.last + 1))
    }

    @Test
    fun `中间插入_插入段精确`() {
        val range = insertedSpan("前后", "前中前后")!!
        assertEquals("中前", "前中前后".substring(range.first, range.last + 1))
    }

    @Test
    fun `头部插入_插入段精确`() {
        val range = insertedSpan("尾", "头尾")!!
        assertEquals("头", "头尾".substring(range.first, range.last + 1))
    }

    @Test
    fun `非纯插入_返回 null`() {
        assertNull(insertedSpan("abc", "abc"), "等长无变化")
        assertNull(insertedSpan("abcd", "abc"), "缩短")
        assertNull(insertedSpan("aaa", "bbb"), "首尾全改，无法解释为一条插入")
    }

    @Test
    fun `阈值口径_超过 5 万才转文件`() {
        assertEquals(50_000, LargePasteThreshold)
        val pasted = "字".repeat(LargePasteThreshold + 1)
        val range = insertedSpan("", pasted)!!
        assertTrue(range.count() > LargePasteThreshold)
    }
}
