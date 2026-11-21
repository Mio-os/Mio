package com.mine.minechat.core.designsystem.theme.style

import androidx.compose.ui.geometry.Offset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// 渐变材质端点数学（CSS 语义角度）：中心对称张成，纯函数单测
class GradientEndpointsTest {

    private val eps = 1e-4f

    @Test
    fun `0度 - 左到右水平`() {
        val (start, end) = gradientEndpoints(100f, 40f, 0f)
        assertEquals(Offset(0f, 20f), start)
        assertEquals(Offset(100f, 20f), end)
    }

    @Test
    fun `90度 - 上到下垂直`() {
        val (start, end) = gradientEndpoints(100f, 40f, 90f)
        assertEquals(Offset(50f, 0f), start)
        assertEquals(Offset(50f, 40f), end)
    }

    @Test
    fun `180度 - 右到左`() {
        val (start, end) = gradientEndpoints(100f, 40f, 180f)
        assertEquals(Offset(100f, 20f), start)
        assertEquals(Offset(0f, 20f), end)
    }

    @Test
    fun `45度 - 对角且中心对称`() {
        val (start, end) = gradientEndpoints(100f, 60f, 45f)
        assertEquals(50f, (start.x + end.x) / 2f, eps)
        assertEquals(30f, (start.y + end.y) / 2f, eps)
        // 起点在左上象限、终点在右下象限
        assertEquals(true, start.x < 50f && start.y < 30f)
        assertEquals(true, end.x > 50f && end.y > 30f)
    }
}
