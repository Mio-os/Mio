package com.mine.minechat.navigation

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeZoomMathTest {

    private val pill = Rect(left = 300f, top = 1800f, right = 700f, bottom = 1900f)
    private val width = 1000f
    private val height = 2200f

    @Test
    fun `progress 0 matches pill bounds and proportional pill-width scale`() {
        val frame = computeHomeZoomFrame(pill, width, height, progress = 0f)
        assertEquals(pill.left, frame.left, 0.01f)
        assertEquals(pill.top, frame.top, 0.01f)
        assertEquals(pill.right, frame.right, 0.01f)
        assertEquals(pill.bottom, frame.bottom, 0.01f)
        assertEquals(pill.height / 2f, frame.radius, 0.01f)
        assertEquals(0.4f, frame.scale, 0.001f)
        // x=0 映射到 pill.left，x=width 映射到 pill.right
        assertEquals(pill.left, frame.translateX, 0.01f)
        assertEquals(pill.right, frame.translateX + width * frame.scale, 0.01f)
        // 内容垂直中心映射到 pill 垂直中心
        assertEquals(pill.center.y, frame.translateY + (height / 2f) * frame.scale, 0.01f)
    }

    @Test
    fun `progress 0_5 scales proportionally and centers inside interpolated rect`() {
        val frame = computeHomeZoomFrame(pill, width, height, progress = 0.5f)
        assertEquals(150f, frame.left, 0.01f)
        assertEquals(850f, frame.right, 0.01f)
        assertEquals(0.7f, frame.scale, 0.001f)
        assertTrue(frame.scale > 0.4f && frame.scale < 1f)
        assertEquals(frame.left, frame.translateX, 0.01f)
        assertEquals(frame.right, frame.translateX + width * frame.scale, 0.01f)
        val rectCenterY = (frame.top + frame.bottom) / 2f
        assertEquals(rectCenterY, frame.translateY + (height / 2f) * frame.scale, 0.01f)
    }

    @Test
    fun `progress 1 is exact identity with zero radius`() {
        val frame = computeHomeZoomFrame(pill, width, height, progress = 1f)
        assertEquals(0f, frame.left, 0.01f)
        assertEquals(0f, frame.top, 0.01f)
        assertEquals(width, frame.right, 0.01f)
        assertEquals(height, frame.bottom, 0.01f)
        assertEquals(0f, frame.radius, 0.01f)
        assertEquals(1f, frame.scale, 0.0001f)
        assertEquals(0f, frame.translateX, 0.01f)
        assertEquals(0f, frame.translateY, 0.01f)
    }
}
