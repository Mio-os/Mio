package com.mine.minechat.feature.chat.message.parts.richtext

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** [preheatIndices] 纯函数单测：顺序语义 + 「每下标恰好一次」不变量（JVM 直测，无 mock，同 MarkdownParseCacheTest 惯例）。 */
class MarkdownPreheatTest {

    @Test
    fun `空窗返回空`() {
        assertTrue(preheatIndices(0, null).isEmpty())
        assertTrue(preheatIndices(0, 3).isEmpty())
    }

    @Test
    fun `无记忆位整窗新者先行`() {
        assertEquals(listOf(4, 3, 2, 1, 0), preheatIndices(5, null))
    }

    @Test
    fun `Bottom 哨兵负索引归入新者先行`() {
        // SavedScroll.Bottom = index -1：与 null 同义（收敛钉底 ⇒ 视口在链尾）
        assertEquals(preheatIndices(5, null), preheatIndices(5, -1))
    }

    @Test
    fun `越界锚点归入新者先行`() {
        assertEquals(preheatIndices(5, null), preheatIndices(5, 5))
        assertEquals(preheatIndices(5, null), preheatIndices(5, 99))
    }

    @Test
    fun `中段锚点视口窗优先`() {
        // anchor=10、窗口 = 18 往下到 8：先可见体（18..11）后上方余量（10..8），其余新者先行（7..0）
        assertEquals(
            listOf(18, 17, 16, 15, 14, 13, 12, 11, 10, 9, 8, 7, 6, 5, 4, 3, 2, 1, 0),
            preheatIndices(19, 10),
        )
    }

    @Test
    fun `锚点近链尾窗口向下收口`() {
        // anchor=8、size=10：bottom = min(8+8, 9) = 9 —— 窗口 9..6，其余 5..0 新者先行
        assertEquals(
            listOf(9, 8, 7, 6, 5, 4, 3, 2, 1, 0),
            preheatIndices(10, 8),
        )
    }

    @Test
    fun `锚点近链首窗口向上收口`() {
        // anchor=1：窗口 = 9..0 整窗（top = max(1-2, 0) = 0 起点低到收满），余量空
        assertEquals(
            listOf(9, 8, 7, 6, 5, 4, 3, 2, 1, 0),
            preheatIndices(10, 1),
        )
    }

    @Test
    fun `每个下标恰好出现一次`() {
        for (size in 0..64) {
            for (anchor in -2..size + 1) {
                val order = preheatIndices(size, anchor)
                assertEquals(size, order.size, "size=$size anchor=$anchor")
                assertEquals((0 until size).toSet(), order.toSet(), "size=$size anchor=$anchor")
            }
        }
    }

    @Test
    fun `首帧窗_有效锚只含视口段`() {
        // anchor=10、size=19：窗口 = 18 往下到 8（下 8 + 上 2）
        assertEquals((18 downTo 8).toList(), preheatWindowIndices(19, 10))
    }

    @Test
    fun `首帧窗_无效锚取链尾一窗`() {
        // 初始视口在链尾：49 往下 10 条（视口跨度 8 + 上方余量 2）
        assertEquals((49 downTo 40).toList(), preheatWindowIndices(50, null))
        assertEquals(preheatWindowIndices(50, null), preheatWindowIndices(50, -1))
        assertEquals(preheatWindowIndices(50, null), preheatWindowIndices(50, 99))
    }

    @Test
    fun `首帧窗是预热顺序的前缀子集且不超窗宽`() {
        for (size in 0..40) {
            for (anchor in -2..size + 1) {
                val window = preheatWindowIndices(size, anchor)
                assertTrue(
                    preheatIndices(size, anchor).toSet().containsAll(window),
                    "size=$size anchor=$anchor",
                )
                assertTrue(window.size <= 11, "size=$size anchor=$anchor window=$window")
            }
        }
    }
}
