package com.mine.minechat.feature.flow.component

import androidx.compose.ui.geometry.Offset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 边路由几何契约（edgeWaypoints / edgeLabelPos，smoothstep 正交折线）：
// ① 前向 x 对齐 = 直线（0 弯）② 前向偏移 = 中缝 Z（2 弯）且末段恒竖直向下（箭头与端口切线重合）
// ③ 回边 = 侧通道绕行，横移沉到两卡底之下、上翻在目标卡 x 范围之外（两卡体均不穿）
// ④ 标签落点 = 最长段中点。
class FlowEdgeRoutingTest {

    private val a = Offset(100f, 200f) // 源：卡底出点
    private val halfW = FlowNodeW.value / 2f // 74
    private val nodeH = FlowNodeH.value // 64

    @Test
    fun alignedForwardIsStraightLine() {
        val pts = edgeWaypoints(a, Offset(100f, 320f))
        assertEquals(2, pts.size)
        assertEquals(a, pts[0])
    }

    @Test
    fun offsetForwardIsMidGapZWithVerticalEntry() {
        val pts = edgeWaypoints(a, Offset(200f, 320f))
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
        val pts = edgeWaypoints(a, b)
        assertEquals(6, pts.size)
        // 深横移：沉到源底出发段与目标卡底之下
        val jogY = pts[1].y
        assertTrue(jogY >= a.y + 24f)
        assertTrue(jogY >= b.y + nodeH + 10f)
        assertEquals(a.x, pts[1].x)
        // 侧通道：在目标卡 x 范围之外上翻
        val sideX = pts[2].x
        assertTrue(sideX > b.x + halfW || sideX < b.x - halfW)
        assertEquals(sideX, pts[3].x)
        // 越顶进近段在目标卡顶之上，末段直落端口
        assertTrue(pts[4].y < b.y)
        assertEquals(b.x, pts[4].x)
        assertEquals(b, pts[5])
    }

    @Test
    fun labelSitsOnLongestSegment() {
        // 前向 Z：最长段 = 中缝横移段（100→200 @ y=260）⇒ 中点 (150, 260)
        val forward = edgeLabelPos(a, Offset(200f, 320f))
        assertEquals(150f, forward.x, 0.001f)
        assertEquals(260f, forward.y, 0.001f)
        // 回边：最长段 = 深横移（源底 → 侧通道）⇒ 落在 jogY 上
        val backward = edgeLabelPos(a, Offset(160f, 100f))
        assertEquals(maxOf(a.y + 24f, 100f + nodeH + 10f), backward.y, 0.001f)
    }
}
