package com.mine.minechat.core.designsystem.component

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// 分段页签条「滑动窗口」契约（纯函数）：整套落法逐条钉死，
// 边界写错在界面上「看着像卡了」不像 bug，靠表格定位
class SegmentTabWindowTest {

    @Test
    fun `four tabs show the first three then the last three`() {
        val visible = segmentVisibleCount(4, 3)
        assertEquals(3, visible)
        listOf(0, 0, 1, 1).forEachIndexed { selected, start ->
            assertEquals(start, segmentWindowStart(selected, 4, visible))
            assertEquals(start.toFloat(), segmentWindowStartContinuous(selected.toFloat(), 4, visible))
        }
    }

    @Test
    fun `不足一窗时窗口恒为 0（与旧的全部铺开形态一致）`() {
        assertEquals(2, segmentVisibleCount(count = 2, maxVisible = 3))
        assertEquals(0, segmentWindowStart(selected = 0, count = 2, visible = 2))
        assertEquals(0, segmentWindowStart(selected = 1, count = 2, visible = 2))
        // 恰好一窗（3/3）同样不滑
        assertEquals(0, segmentWindowStart(selected = 2, count = 3, visible = 3))
    }

    @Test
    fun `十段三档的整张表（用户口述逐行）`() {
        val expected = mapOf(
            0 to 0, 1 to 0, 2 to 1, 3 to 2, 4 to 3,
            5 to 4, 6 to 5, 7 to 6, 8 to 7, 9 to 7,
        )
        expected.forEach { (selected, start) ->
            assertEquals(
                start,
                segmentWindowStart(selected = selected, count = 10, visible = 3),
                "选中第 ${selected + 1} 段时窗口起点",
            )
        }
    }

    @Test
    fun `奇数档与偶数档都取偏左`() {
        // 3 档：半宽 1 ⇒ 选中项停在窗口第 2 格（索引 1）
        assertEquals(1, segmentWindowStart(selected = 2, count = 10, visible = 3))
        // 4 档：半宽 1 ⇒ 选中项停在窗口第 2 格（不是正中的第 2.5 格，向下取整 = 偏左）
        assertEquals(1, segmentWindowStart(selected = 2, count = 10, visible = 4))
        assertEquals(2, segmentWindowStart(selected = 3, count = 10, visible = 4))
    }

    @Test
    fun `单档与非法入参`() {
        assertEquals(1, segmentVisibleCount(count = 10, maxVisible = 1))
        assertEquals(5, segmentWindowStart(selected = 5, count = 10, visible = 1))
        assertEquals(1, segmentVisibleCount(count = 10, maxVisible = 0))
        assertEquals(1, segmentVisibleCount(count = 10, maxVisible = -4))
        assertEquals(0, segmentVisibleCount(count = 0, maxVisible = 3))
        assertEquals(0, segmentWindowStart(selected = 0, count = 0, visible = 0))
    }

    @Test
    fun `窗口起点永不越界`() {
        for (count in 1..12) {
            for (maxVisible in 1..5) {
                val visible = segmentVisibleCount(count, maxVisible)
                for (selected in 0 until count) {
                    val start = segmentWindowStart(selected, count, visible)
                    val ok = start >= 0 && start + visible <= count && selected >= start && selected < start + visible
                    assertEquals(true, ok, "count=$count max=$maxVisible selected=$selected start=$start")
                }
            }
        }
    }
}
