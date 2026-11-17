package com.mine.minechat.feature.flow.component

import androidx.compose.ui.geometry.Offset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FlowEdgeRoutingTest {

    private val a = Offset(100f, 200f) // 源：卡底出点
    private val halfW = FlowNodeW.value / 2f // 74
    private val nodeH = FlowNodeH.value // 64

    @Test
    fun alignedForwardIsStraightLine() {
        val pts = flowEdgeRoute(a, Offset(100f, 320f)).points
        assertEquals(2, pts.size)
        assertEquals(a, pts[0])
    }

    @Test
    fun offsetForwardIsMidGapZWithVerticalEntry() {
        val pts = flowEdgeRoute(a, Offset(200f, 320f)).points
        assertEquals(4, pts.size)
        assertEquals(Offset(100f, 260f), pts[1]) // 中缝 = 间距中点
        assertEquals(Offset(200f, 260f), pts[2])
        val entry = pts[3] - pts[2]
        assertEquals(0f, entry.x, 0.001f) // 末段恒竖直 ⇒ 箭头直落端口
        assertTrue(entry.y > 0f)
    }

    @Test
    fun backwardEdgeRoutesSideChannelWithoutPiercingCards() {
        val b = Offset(160f, 100f) // 目标顶在源底之上（回边）
        val pts = flowEdgeRoute(a, b).points
        assertEquals(6, pts.size)
        // 深横移：沉到源底出发段与目标卡底之下
        val jogY = pts[1].y
        assertTrue(jogY >= a.y + 24f)
        assertTrue(jogY >= b.y + nodeH + 10f)
        assertEquals(a.x, pts[1].x)
        // 侧通道：在目标卡 x 范围之外上翻
        val sideX = pts[2].x
        assertTrue(sideX > maxOf(a.x, b.x) + halfW)
        assertEquals(sideX, pts[3].x)
        // 越顶进近段在目标卡顶之上，末段直落端口
        assertTrue(pts[4].y < b.y)
        assertEquals(b.x, pts[4].x)
        assertEquals(b, pts[5])
    }

    @Test
    fun labelsUseForwardMidpointAndReverseCorridorCenter() {
        for (x in listOf(99f, 100f, 101f, 159f, 160f, 161f, 200f)) {
            val target = Offset(x, 320f)
            assertEquals(Offset((a.x + target.x) / 2f, 260f), flowEdgeRoute(a, target).label)
        }
        val left = flowEdgeRoute(a, Offset(99f, 100f))
        val right = flowEdgeRoute(a, Offset(101f, 100f))
        assertEquals(1f, right.points[2].x - left.points[2].x, 0.001f)
        assertEquals(left.label.y, right.label.y)
        assertEquals(right.points[2].x, right.label.x)
    }

    @Test
    fun reverseCorridorIncludesActualWidthsOfBothCards() {
        val end = Offset(108f, 150f)
        val route = flowEdgeRoute(a, end, FlowNodeW.value, FlowEndW.value, FlowEndH.value)
        assertEquals(a.x + halfW + 10f, route.label.x, 0.001f)
        assertEquals(Offset(end.x, end.y - 16f), route.points[4])
    }
}
