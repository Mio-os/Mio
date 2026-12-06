package com.mine.mio.feature.chat.message.parts.richtext

import com.mine.mio.feature.chat.pipeline.preheatWindowIndices

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// [preheatWindowIndices] 纯函数单测：首帧覆盖窗顺序与边界不变量（JVM 直测，无 mock）。
class MarkdownPreheatTest {

    @Test
    fun `空窗返回空`() {
        assertTrue(preheatWindowIndices(0, null).isEmpty())
        assertTrue(preheatWindowIndices(0, 3).isEmpty())
    }

    @Test
    fun `首帧窗_有效锚只含视口段`() {
        // anchor=10、size=19：窗口 = 18 往下到 8（下 8 + 上 2）
        assertEquals((18 downTo 8).toList(), preheatWindowIndices(19, 10))
    }

    @Test
    fun `首帧窗_近边界自动收口`() {
        assertEquals((9 downTo 6).toList(), preheatWindowIndices(10, 8))
        assertEquals((9 downTo 0).toList(), preheatWindowIndices(10, 1))
    }

    @Test
    fun `首帧窗_无效锚取链尾一窗`() {
        // 初始视口在链尾：49 往下 10 条（视口跨度 8 + 上方余量 2）
        assertEquals((49 downTo 40).toList(), preheatWindowIndices(50, null))
        assertEquals(preheatWindowIndices(50, null), preheatWindowIndices(50, -1))
        assertEquals(preheatWindowIndices(50, null), preheatWindowIndices(50, 99))
    }

    @Test
    fun `首帧窗下标唯一不越界且不超窗宽`() {
        for (size in 0..40) {
            for (anchor in -2..size + 1) {
                val window = preheatWindowIndices(size, anchor)
                assertEquals(window.size, window.toSet().size, "size=$size anchor=$anchor")
                assertTrue(window.all { it in 0 until size }, "size=$size anchor=$anchor window=$window")
                assertTrue(window.size <= 11, "size=$size anchor=$anchor window=$window")
            }
        }
    }
}
