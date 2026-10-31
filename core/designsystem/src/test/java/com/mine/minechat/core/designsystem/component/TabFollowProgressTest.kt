package com.mine.minechat.core.designsystem.component

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 页签「位置 → 形状」的**公式契约**（[SegmentTabMath]）。
 *
 * ⚠ 调用的是**生产实现**，不是在测试里重抄公式——后者是假测试：改坏生产代码它照样绿。
 *
 * 这一组钉的是 2026-10-30 重写的核心不变式：
 * **指示器只由「唯一位置 + 速度」决定**，没有第二套状态，也就不存在交接缝
 * （旧双通道写法在落定那刻掉回上一页基线 ⇒ 同一段路走两遍）。
 */
class TabFollowProgressTest {

    private fun emphasis(progress: Float, index: Int) = SegmentTabMath.emphasis(progress, index)

    private fun left(progress: Float, stride: Float, stretch: Float = 0f) =
        SegmentTabMath.indicatorLeft(progress, stride, stretch)

    private fun right(progress: Float, stride: Float, slot: Float, stretch: Float = 0f) =
        SegmentTabMath.indicatorRight(progress, stride, slot, stretch)

    @Test
    fun `停在整页时只有该页高亮，其余全暗`() {
        assertEquals(1f, emphasis(0f, 0))
        assertEquals(0f, emphasis(0f, 1))
        assertEquals(0f, emphasis(0f, 2))

        assertEquals(1f, emphasis(1f, 1))
        assertEquals(0f, emphasis(1f, 0))
        assertEquals(0f, emphasis(1f, 2))
    }

    @Test
    fun `拖到两页正中间时两格各半亮`() {
        assertEquals(0.5f, emphasis(0.5f, 0))
        assertEquals(0.5f, emphasis(0.5f, 1))
        // 第三格在中间位置距离 1.5 > 1，夹到 0
        assertEquals(0f, emphasis(0.5f, 2))
    }

    @Test
    fun `权重永远夹在 0 到 1，不会因超出范围变负或溢出`() {
        assertEquals(0f, emphasis(2f, 0))
        assertEquals(0f, emphasis(2f, 1))
        assertEquals(1f, emphasis(2f, 2))
        assertEquals(0f, emphasis(-1f, 2))
    }

    @Test
    fun `静止时指示器正好覆盖当前格`() {
        val stride = 100f
        val slot = 90f
        // 第 2 格：左沿 = 位置×格距，右沿 = 左沿 + 一格宽
        assertEquals(200f, left(2f, stride))
        assertEquals(290f, right(2f, stride, slot))
        // 格与格之间没有空档/重叠：宽度恒等于一格
        assertEquals(slot, right(2f, stride, slot) - left(2f, stride))
    }

    @Test
    fun `位置在两格之间时指示器也停在两格之间`() {
        val stride = 100f
        val slot = 90f
        val p = 0.5f
        assertEquals(50f, left(p, stride))
        assertEquals(140f, right(p, stride, slot))
    }

    @Test
    fun `速度为零时不形变，速度越大形变越大`() {
        val stride = 100f
        val slot = 90f
        assertEquals(0f, SegmentTabMath.stretchPx(0f, stride, slot))

        val slow = SegmentTabMath.stretchPx(0.01f, stride, slot)
        val fast = SegmentTabMath.stretchPx(0.05f, stride, slot)
        assertTrue(slow > 0f) { "慢速拖动也应该有一点点形变，实际 $slow" }
        assertTrue(fast > slow) { "速度越大形变必须越大：slow=$slow fast=$fast" }
    }

    @Test
    fun `形变有上限，不会把胶囊拉成条状`() {
        val slot = 90f
        val max = slot * SegmentTabMath.StretchMaxSlotRatio
        // 极端速度（10 页/帧）也只到上限
        assertEquals(max, SegmentTabMath.stretchPx(10f, 100f, slot))
    }

    @Test
    fun `形变双向对称外扩——向左向右同一套公式`() {
        val stride = 100f
        val slot = 90f
        val stretch = 12f
        // 向左拖（位置 1 → 0.5）
        assertEquals(50f - stretch, left(0.5f, stride, stretch))
        assertEquals(140f + stretch, right(0.5f, stride, slot, stretch))
        // 向右拖（位置 1 → 1.5）：同一组公式，只是位置值不同
        assertEquals(150f - stretch, left(1.5f, stride, stretch))
        assertEquals(240f + stretch, right(1.5f, stride, slot, stretch))

        // 宽度 = 一格 + 两侧各一份形变（前后缘同时被拉开，不是单侧拖尾巴）
        val width = right(1.5f, stride, slot, stretch) - left(1.5f, stride, stretch)
        assertEquals(slot + 2 * stretch, width)
    }
}
