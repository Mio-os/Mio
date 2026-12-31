package com.mine.mio.feature.home

import com.mine.mio.core.model.DailyUsagePoint
import com.mine.mio.feature.home.component.computeChartBarWidth
import com.mine.mio.feature.home.component.computeChartVerticalLayout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

class HomeDailyChartLogicTest {

    @Test
    fun `single day series backfills preceding days to full 7d and 30d window`() {
        val today = LocalDate.of(2026, 12, 14)
        val raw = listOf(
            DailyUsagePoint(
                day = "2026-12-14",
                promptTokens = 12_000,
                completionTokens = 3_000,
                userMessages = 4,
                assistantMessages = 4,
                requestCount = 4,
            ),
        )

        val series7 = normalizeDailySeries(raw, windowDays = 7, today = today)
        assertEquals(7, series7.size)
        assertEquals("2026-12-08", series7.first().day)
        assertEquals("2026-12-14", series7.last().day)
        assertTrue(series7.dropLast(1).all { it.totalTokens == 0L && it.totalMessages == 0L })
        assertEquals(15_000L, series7.last().totalTokens)

        val series30 = normalizeDailySeries(raw, windowDays = 30, today = today)
        assertEquals(30, series30.size)
        assertEquals("2026-11-15", series30.first().day)
        assertEquals("2026-12-14", series30.last().day)
        assertTrue(series30.dropLast(1).all { it.totalTokens == 0L })
        assertEquals(15_000L, series30.last().totalTokens)
    }

    @Test
    fun `sparse days fill gaps and keep trailing zero days up to today`() {
        val today = LocalDate.of(2026, 12, 14)
        val raw = listOf(
            DailyUsagePoint(day = "2026-12-10", promptTokens = 500, completionTokens = 200),
            DailyUsagePoint(day = "2026-12-12", promptTokens = 1_000, completionTokens = 400),
        )

        val series7 = normalizeDailySeries(raw, windowDays = 7, today = today)
        assertEquals(7, series7.size)
        assertEquals(
            listOf("2026-12-08", "2026-12-09", "2026-12-10", "2026-12-11", "2026-12-12", "2026-12-13", "2026-12-14"),
            series7.map { it.day },
        )
        assertEquals(700L, series7[2].totalTokens)
        assertEquals(0L, series7[3].totalTokens)
        assertEquals(1_400L, series7[4].totalTokens)
        assertEquals(0L, series7[5].totalTokens)
        assertEquals(0L, series7[6].totalTokens)
    }

    @Test
    fun `all zero series returns empty list for empty state`() {
        val today = LocalDate.of(2026, 12, 14)
        val zeros = (6 downTo 0).map { DailyUsagePoint(day = today.minusDays(it.toLong()).toString()) }
        assertEquals(emptyList<DailyUsagePoint>(), normalizeDailySeries(zeros, windowDays = 7, today = today))
    }

    @Test
    fun `chart bar width never exceeds max cap even for single day or wide canvas`() {
        val minW = 9f
        val maxW = 72f

        // 即使只有 1 天或宽屏，柱宽严格受 maxW 上限约束，绝不占满半屏
        val bar1 = computeChartBarWidth(canvasWidthPx = 900f, count = 1, minBarWidthPx = minW, maxBarWidthPx = maxW)
        assertEquals(maxW, bar1)

        val bar7 = computeChartBarWidth(canvasWidthPx = 900f, count = 7, minBarWidthPx = minW, maxBarWidthPx = maxW)
        assertEquals(maxW, bar7)

        // 30 天在正常手机宽度下按比例自然收窄，且不低于最小可见宽度
        val bar30 = computeChartBarWidth(canvasWidthPx = 900f, count = 30, minBarWidthPx = minW, maxBarWidthPx = maxW)
        assertTrue(bar30 in minW..maxW)
        assertTrue(bar30 < maxW)
    }

    @Test
    fun `chart vertical layout keeps peak label strictly above max bar cap and active dot`() {
        // 标准密度（2x）：canvas=312px(156dp), label=32px(16dp), gap=10px(5dp), dotR=6px(3dp)
        val normal = computeChartVerticalLayout(
            canvasHeightPx = 312f,
            peakLabelHeightPx = 32f,
            labelGapPx = 10f,
            dotRadiusPx = 6f,
        )
        val maxBarTop = normal.plotTopPx
        val dotCenterY = (maxBarTop - 6f * 1.8f).coerceAtLeast(normal.minDotCenterYPx)
        val dotTopEdge = dotCenterY - 6f
        val dotBottomEdge = dotCenterY + 6f
        assertTrue(dotTopEdge >= 32f + 10f - 1e-3f, "选中圆点上沿必须严格位于峰值标签下方并保留呼吸缝")
        assertTrue(dotBottomEdge < maxBarTop, "选中圆点下沿必须位于最高柱顶之上，不得压盖圆角柱帽")
        assertTrue(maxBarTop > 32f + 10f, "最高柱顶必须严格位于峰值标签下方")
        assertTrue(normal.plotHeightPx > 200f, "留白后绘图区仍保持充足高度")

        // 大字体模式（1.5x label=48px）下同样严禁重叠
        val largeFont = computeChartVerticalLayout(
            canvasHeightPx = 312f,
            peakLabelHeightPx = 48f,
            labelGapPx = 10f,
            dotRadiusPx = 6f,
        )
        val largeDotTop = (largeFont.plotTopPx - 6f * 1.8f).coerceAtLeast(largeFont.minDotCenterYPx) - 6f
        assertTrue(largeDotTop >= 48f + 10f - 1e-3f, "大字体下圆点上沿仍需严格位于峰值标签下方")

        // 边界退化：极小/零画布高度不得产生非正 plotHeight 或越界负坐标
        val zero = computeChartVerticalLayout(canvasHeightPx = 0f, peakLabelHeightPx = 32f, labelGapPx = 10f, dotRadiusPx = 6f)
        assertEquals(1f, zero.plotHeightPx)
        val tiny = computeChartVerticalLayout(canvasHeightPx = 40f, peakLabelHeightPx = 32f, labelGapPx = 10f, dotRadiusPx = 6f)
        assertTrue(tiny.plotHeightPx >= 20f)
        assertTrue(tiny.minDotCenterYPx >= 6f)
    }
}
