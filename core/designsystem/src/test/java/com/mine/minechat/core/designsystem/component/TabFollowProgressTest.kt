package com.mine.minechat.core.designsystem.component

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 页签「位置 → 形状」的**公式契约**（[SegmentTabMath] + [segmentWindowStartContinuous]）。
 *
 * ⚠ 调用的是**生产实现**，不是在测试里重抄公式——后者是假测试：改坏生产代码它照样绿。
 *
 * 守的是 2026-10-31 elastic 定稿的三条不变式：
 * 1. 停在整页时正好一格（静止精确对齐，不需要「到站再修」）；
 * 2. 两格之间被**拉长**（定格 + ≈41.4% 格距），到站收回；
 * 3. 窗口起点是**连续量**：跨窗口边界那一帧指示器局部位置不跳（旧「整数 + 260ms 补间」的病根）。
 */
class TabFollowProgressTest {

    private fun span(pos: Float, stride: Float = 100f, slot: Float = 90f, dir: Float = 1f) =
        SegmentTabMath.indicatorSpan(pos, stride, slot, dir)

    @Test
    fun `停在整页时只有该页高亮，其余全暗`() {
        assertEquals(1f, SegmentTabMath.emphasis(0f, 0))
        assertEquals(0f, SegmentTabMath.emphasis(0f, 1))
        assertEquals(1f, SegmentTabMath.emphasis(1f, 1))
        assertEquals(0f, SegmentTabMath.emphasis(1f, 0))
        assertEquals(0f, SegmentTabMath.emphasis(1f, 2))
    }

    @Test
    fun `拖到两页正中间时两格各半亮`() {
        assertEquals(0.5f, SegmentTabMath.emphasis(0.5f, 0))
        assertEquals(0.5f, SegmentTabMath.emphasis(0.5f, 1))
        assertEquals(0f, SegmentTabMath.emphasis(0.5f, 2))
    }

    @Test
    fun `拉伸量：两端归零、中途最大、永远非负`() {
        assertEquals(0f, SegmentTabMath.stretchFactor(0f), 1e-4f)
        assertEquals(0f, SegmentTabMath.stretchFactor(1f), 1e-4f)
        assertEquals(SegmentTabMath.MaxStretchFactor, SegmentTabMath.stretchFactor(0.5f), 0.002f)
        listOf(0f, 0.1f, 0.25f, 0.5f, 0.75f, 0.9f, 1f).forEach { u ->
            assertTrue(SegmentTabMath.stretchFactor(u) >= 0f) { "u=$u 处拉伸量不得为负" }
        }
    }

    @Test
    fun `停在整页时指示器正好覆盖当前格（与方向无关）`() {
        listOf(-1f, -0.3f, 0f, 0.7f, 1f).forEach { dir ->
            val s = span(pos = 2f, dir = dir)
            assertEquals(200f, s.left, 1e-2f)
            assertEquals(290f, s.right, 1e-2f)
            assertEquals(90f, s.width, 1e-2f)
        }
    }

    @Test
    fun `到达下一整页时也正好是整格`() {
        val s = span(pos = 1f, dir = 1f)
        assertEquals(100f, s.left, 1e-2f)
        assertEquals(190f, s.right, 1e-2f)
    }

    @Test
    fun `两格之间被拉长——宽度等于一格加四成一格距`() {
        val s = span(pos = 0.5f, dir = 1f)
        assertTrue(s.width > 90f) { "中途必须比一格宽，实际 ${s.width}" }
        assertEquals(90f + 2f * SegmentTabMath.MaxStretchFactor * 100f, s.width, 1f)
    }

    @Test
    fun `向右行进时右缘领先、左缘滞后（弹性桥接）`() {
        val s = span(pos = 0.5f, dir = 1f)
        assertTrue(s.left < 50f) { "左缘应拖在线性位置后面，实际 ${s.left}" }
        assertTrue(s.right > 140f) { "右缘应冲在线性位置前面，实际 ${s.right}" }
    }

    @Test
    fun `向左行进与向右镜像——同一物理进度、同一拉长量`() {
        // 都是「从第 1 格出发走了 25%」：向右是 1.25、向左是 0.75
        val rightward = span(pos = 1.25f, dir = 1f)
        val leftward = span(pos = 0.75f, dir = -1f)
        assertEquals(rightward.width, leftward.width, 1e-2f)
        // 各自以线性位置为中心
        assertEquals(1.25f * 100f + 45f, (rightward.left + rightward.right) / 2f, 1e-2f)
        assertEquals(0.75f * 100f + 45f, (leftward.left + leftward.right) / 2f, 1e-2f)
    }

    @Test
    fun `换向中途方向权重连续——不会横向跳半格`() {
        val p = 0.25f
        val right = span(pos = p, dir = 1f)
        val left = span(pos = p, dir = -1f)
        val mid = span(pos = p, dir = 0f)
        // 权重 0（中间态）正好是两侧的插值中点 ⇒ 换向是连续过渡，不是硬切
        assertEquals((right.width + left.width) / 2f, mid.width, 1e-2f)
        assertEquals((right.left + left.left) / 2f, mid.left, 1e-2f)
    }

    @Test
    fun `气泡拖动是拖滑块语义——手指走一格就是一页`() {
        // 手指右移 380px、格距 380px ⇒ 位置 +1 页（旧实现按 pager 像素算，只走 ~0.3 页）
        assertEquals(1f, SegmentTabMath.dragDeltaPages(380f, 380f), 1e-4f)
        assertEquals(-1f, SegmentTabMath.dragDeltaPages(-380f, 380f), 1e-4f)
        assertEquals(0.5f, SegmentTabMath.dragDeltaPages(190f, 380f), 1e-4f)
        // 格距未测出时不产生位移（防除零/雪崩）
        assertEquals(0f, SegmentTabMath.dragDeltaPages(120f, 0f), 1e-4f)
    }

    @Test
    fun `气泡松手吸附：慢放就近、快甩按方向多走一格`() {
        val stride = 380f
        // 慢：就近取整
        assertEquals(1, SegmentTabMath.settlePage(1.2f, 0f, stride))
        assertEquals(2, SegmentTabMath.settlePage(1.8f, 0f, stride))
        // 快：向右甩 → 从出发格前进一格（1.2 → 2），向左甩 → 退一格（1.8 → 1）
        assertEquals(2, SegmentTabMath.settlePage(1.2f, 2000f, stride))
        assertEquals(1, SegmentTabMath.settlePage(1.8f, -2000f, stride))
        // 阈值边界：恰好等于阈值不算甩动
        assertEquals(1, SegmentTabMath.settlePage(1.2f, SegmentTabMath.SettleFlingVelocity, stride))
    }

    @Test
    fun `连续窗口：线性、夹在两端、与整数版在两端一致`() {
        // count = 4, visible = 3 ⇒ 窗口起点 ∈ [0, 1]
        assertEquals(0f, segmentWindowStartContinuous(0f, 4, 3), 1e-4f)
        assertEquals(0f, segmentWindowStartContinuous(1f, 4, 3), 1e-4f)
        assertEquals(0.5f, segmentWindowStartContinuous(1.5f, 4, 3), 1e-4f)
        assertEquals(1f, segmentWindowStartContinuous(2f, 4, 3), 1e-4f)
        assertEquals(1f, segmentWindowStartContinuous(3f, 4, 3), 1e-4f)
        // 段数不足一窗时恒为 0（与「全部铺开」一致）
        assertEquals(0f, segmentWindowStartContinuous(2f, 3, 3), 1e-4f)
    }

    @Test
    fun `跨窗口边界的那一帧，指示器局部位置不跳（旧实现闪一格的根因）`() {
        // 位置 1.49 → 1.51：旧实现此处 start 从 0 跳到 1，胶囊一帧内左移一格
        val before = 1.49f
        val after = 1.51f
        val localBefore = before - segmentWindowStartContinuous(before, 4, 3)
        val localAfter = after - segmentWindowStartContinuous(after, 4, 3)
        assertEquals(1.0f, localBefore, 1e-3f)
        assertEquals(1.0f, localAfter, 1e-3f)
        val sBefore = span(localBefore, dir = 1f)
        val sAfter = span(localAfter, dir = 1f)
        assertEquals(sBefore.left, sAfter.left, 1e-2f)
        assertEquals(sBefore.width, sAfter.width, 1e-2f)
    }
}
