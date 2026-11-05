package com.mine.minechat.feature.chat.composer

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Density
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sqrt

// 手势选择器几何契约（纯函数，无 Android 依赖）：
// 三图标必须按「相邻圆心两两 45°」排在扇弧上，命中判定与绘制同源（selectorCenterOffsets / zoneOf）。
// 这套数一错，观感就从扇形变回「一排三个、中间凸起」——肉眼难定位，用测试钉死。
class PillGestureSelectorGeometryTest {

    // 密度 2：1dp = 2px，方便把 dp 常量换算成 px 断言
    private val density = Density(2f, 1f)
    private val arcRadiusPx = 120f * 2f
    private val zoneRadiusPx = 40f * 2f

    @Test
    fun `三个圆心都在弧上且左右对称`() {
        val centers = selectorCenterOffsets(density)
        assertEquals(3, centers.size)
        val (left, center, right) = centers
        // 中：正上方
        assertEquals(0f, center.x, 0.01f)
        assertEquals(-arcRadiusPx, center.y, 0.01f)
        // 左右：横坐标对称、纵坐标相同
        assertEquals(-right.x, left.x, 0.01f)
        assertEquals(right.y, left.y, 0.01f)
        // 三个圆心到胶囊圆心的距离都等于弧半径
        centers.forEach { c ->
            assertEquals(arcRadiusPx, sqrt(c.x * c.x + c.y * c.y), 0.5f)
        }
    }

    @Test
    fun `相邻圆心夹角为 45 度`() {
        val (left, center, right) = selectorCenterOffsets(density)
        val cos45 = cos(Math.toRadians(45.0)).toFloat()
        // 单位向量点积 = 夹角余弦
        fun unit(o: Offset) = Offset(o.x / arcRadiusPx, o.y / arcRadiusPx)
        val l = unit(left)
        val c = unit(center)
        val r = unit(right)
        assertEquals(cos45, l.x * c.x + l.y * c.y, 0.001f)
        assertEquals(cos45, r.x * c.x + r.y * c.y, 0.001f)
        // 左右之间是 90°
        assertEquals(0f, l.x * r.x + l.y * r.y, 0.001f)
    }

    @Test
    fun `命中判定：落在圆心上方命中对应区，落在胶囊上判空`() {
        val centers = selectorCenterOffsets(density)
        assertEquals(ZoneConfig, zoneOf(centers[0], centers, zoneRadiusPx))
        assertEquals(ZoneVoice, zoneOf(centers[1], centers, zoneRadiusPx))
        assertEquals(ZonePlus, zoneOf(centers[2], centers, zoneRadiusPx))
        // 胶囊圆心（原点）距三个区圆心都是 240px > 命中半径 80px ⇒ 空区
        assertEquals(-1, zoneOf(Offset.Zero, centers, zoneRadiusPx))
        // 边界内（偏 30px）仍命中，边界外（偏 120px）判空
        assertEquals(ZoneVoice, zoneOf(Offset(30f, -arcRadiusPx), centers, zoneRadiusPx))
        assertEquals(-1, zoneOf(Offset(120f, -arcRadiusPx), centers, zoneRadiusPx))
    }

    @Test
    fun `扇弧张角常量是 45 度且左右各一`() {
        assertEquals(45f, selectorSpreadDeg, 0.001f)
        assertTrue(abs(selectorZoneRadius.value - 40f) < 0.001f)
    }
}