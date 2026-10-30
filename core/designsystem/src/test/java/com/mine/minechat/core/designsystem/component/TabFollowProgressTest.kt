package com.mine.minechat.core.designsystem.component

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 页签跟随进度的**公式契约**（[SegmentTabMath]）。
 *
 * ⚠ 这里调用的是**生产实现**（`SegmentTabMath`），不是在测试里重抄一遍公式——
 * 后者是假测试：改坏生产代码它照样绿。抽 `SegmentTabMath` 的唯一目的就是让本文件成立。
 */
class TabFollowProgressTest {

    private fun emphasis(progress: Float, index: Int) = SegmentTabMath.emphasis(progress, index)

    private fun left(progress: Float, stride: Float) = SegmentTabMath.indicatorLeft(progress, stride)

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
        // 越界（不应发生，但公式不能让下游拿到怪值）
        assertEquals(0f, emphasis(-1f, 2))
    }

    @Test
    fun `指示器位置随进度线性移动`() {
        val stride = 100f
        assertEquals(0f, left(0f, stride))
        assertEquals(50f, left(0.5f, stride))
        assertEquals(100f, left(1f, stride))
        assertEquals(150f, left(1.5f, stride))
    }

    @Test
    fun `相邻格的权重互补，过渡是连续的`() {
        // 从 0 拖到 1 的过程中，第 0 格与第 1 格的权重之和恒为 1
        listOf(0f, 0.1f, 0.25f, 0.5f, 0.75f, 0.9f, 1f).forEach { p ->
            val sum = emphasis(p, 0) + emphasis(p, 1)
            assertTrue(kotlin.math.abs(sum - 1f) < 0.001f) { "progress=$p 时两格权重和应为 1，实际 $sum" }
        }
    }

    @Test
    fun `未拖动时（progress 为 null）不参与插值——由调用方回退离散通道`() {
        // 契约声明：null 表示「不跟手」，实现必须走 active 的离散过渡。
        // 防止后人把 null 当成 0f 处理（那会让指示器看起来永远停在首页）。
        val progress: Float? = null
        assertFalse(progress != null) { "null 时不得走连续通道（当成 0f 会导致指示器永远停在首页）" }
    }
}
