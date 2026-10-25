package com.mine.minechat.feature.chat.composer

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.PI

/**
 * [pillRingStrip] 契约测试（2026-10-25 上下文环迁到胶囊缝上）：
 * 比例 → 胶囊（体育场形）周长分段，12 点起顺时针：①顶边右半 ②右半圆 ③底边 ④左半圆 ⑤顶边左半；
 * 跨段时逐段截断、超界比例夹取、空段不画。
 */
class PillRingStripTest {

    private val w = 130f
    private val h = 34f
    private val r = h / 2f
    private val straight = w - h
    private val arc = PI.toFloat() * r
    private val total = straight * 2f + arc * 2f

    private class Record {
        val lines = mutableListOf<FloatArray>()
        val arcs = mutableListOf<FloatArray>()
    }

    private fun record(from: Float, to: Float): Record {
        val rec = Record()
        pillRingStrip(
            width = w, height = h, from = from, to = to,
            onLine = { x1, y1, x2, y2 -> rec.lines += floatArrayOf(x1, y1, x2, y2) },
            onArc = { left, top, size, start, sweep -> rec.arcs += floatArrayOf(left, top, size, start, sweep) },
        )
        return rec
    }

    @Test
    fun `整圈拆成三段直边加两段半圆且顺序为顺时针`() {
        val rec = record(0f, 1f)
        assertEquals(3, rec.lines.size)
        assertEquals(2, rec.arcs.size)
        // ① 顶边右半：顶边中点 → 右圆角起点
        assertEquals(65f, rec.lines[0][0], 0.01f)
        assertEquals(113f, rec.lines[0][2], 0.01f)
        // ③ 底边：右 → 左
        assertEquals(113f, rec.lines[1][0], 0.01f)
        assertEquals(17f, rec.lines[1][2], 0.01f)
        // ⑤ 顶边左半：左圆角终点 → 顶边中点
        assertEquals(17f, rec.lines[2][0], 0.01f)
        assertEquals(65f, rec.lines[2][2], 0.01f)
        // ② 右半圆 -90° 起 180°，④ 左半圆 90° 起 180°
        assertEquals(-90f, rec.arcs[0][3], 0.01f)
        assertEquals(180f, rec.arcs[0][4], 0.01f)
        assertEquals(90f, rec.arcs[1][3], 0.01f)
        assertEquals(180f, rec.arcs[1][4], 0.01f)
        assertEquals(2f * r, rec.arcs[0][2], 0.01f)
    }

    @Test
    fun `半圈正好落在底边中点`() {
        val rec = record(0f, 0.5f)
        assertEquals(2, rec.lines.size)
        assertEquals(1, rec.arcs.size)
        // 49% = 顶边右半 48 + 右半圆 53.4 + 底边 48 ⇒ 收在 x = 113 - 48 = 顶边中点
        assertEquals(113f, rec.lines[1][0], 0.01f)
        assertEquals(65f, rec.lines[1][2], 0.01f)
    }

    @Test
    fun `段落在右半圆内只画一段弧`() {
        val from = (straight / 2f) / total
        val to = (straight / 2f + arc) / total
        val rec = record(from, to)
        assertTrue(rec.lines.isEmpty())
        assertEquals(1, rec.arcs.size)
        assertEquals(-90f, rec.arcs[0][3], 0.01f)
        assertEquals(180f, rec.arcs[0][4], 0.01f)
    }

    @Test
    fun `跨直边与圆角时逐段截断`() {
        val rec = record(0.1f, 0.4f)
        assertEquals(2, rec.lines.size)
        assertEquals(1, rec.arcs.size)
        // 顶边右半：从 29.88 起截到 48
        assertEquals(65f + total * 0.1f, rec.lines[0][0], 0.05f)
        assertEquals(113f, rec.lines[0][2], 0.01f)
        // 底边：从右端起只走剩下的 18.12（0.4 周长 − 48 − 弧长）
        assertEquals(113f, rec.lines[1][0], 0.01f)
        assertEquals(113f - (total * 0.4f - (straight / 2f + arc)), rec.lines[1][2], 0.05f)
    }

    @Test
    fun `比例超界夹取且空段不画`() {
        val full = record(0f, 1f)
        val clamped = record(-1f, 2f)
        assertEquals(full.lines.size, clamped.lines.size)
        assertEquals(full.arcs.size, clamped.arcs.size)
        assertEquals(0, record(0.4f, 0.4f).lines.size + record(0.4f, 0.4f).arcs.size)
        assertEquals(0, record(0.6f, 0.4f).lines.size + record(0.6f, 0.4f).arcs.size)
    }
}