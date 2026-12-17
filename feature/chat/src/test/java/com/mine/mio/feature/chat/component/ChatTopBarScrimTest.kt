package com.mine.mio.feature.chat.component

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChatTopBarScrimTest {

    @Test
    fun `status bar band stays fully solid before fading across pill gap to transparent`() {
        // 典型 Android 10 设备（statusBar=28dp, floatingTopBar=54dp, fadeTail=16dp -> total=98dp）
        val stops = computeChatTopScrimStops(
            statusBarTopDp = 28f,
            topBarHeightDp = 54f,
            fadeTailDp = 16f,
        )
        assertEquals(28f / 98f, stops.statusSolidEnd, 1e-4f)
        assertTrue(stops.statusSolidEnd > 0.25f)
        assertTrue(stops.pillMid > stops.statusSolidEnd)
        assertTrue(stops.pillBottom > stops.pillMid)
        assertTrue(stops.pillBottom < 1f)
    }

    @Test
    fun `zero status bar and tall notch insets keep stops strictly ordered inside unit range`() {
        val noInset = computeChatTopScrimStops(statusBarTopDp = 0f, topBarHeightDp = 54f, fadeTailDp = 16f)
        assertEquals(0f, noInset.statusSolidEnd)
        assertTrue(noInset.pillMid in 0.1f..0.92f)
        assertTrue(noInset.pillBottom in noInset.pillMid..0.98f)

        val tallNotch = computeChatTopScrimStops(statusBarTopDp = 56f, topBarHeightDp = 54f, fadeTailDp = 16f)
        assertTrue(tallNotch.statusSolidEnd in 0.4f..0.85f)
        assertTrue(tallNotch.pillMid >= tallNotch.statusSolidEnd)
        assertTrue(tallNotch.pillBottom >= tallNotch.pillMid)
        assertTrue(tallNotch.pillBottom <= 0.98f)

        val degenerate = computeChatTopScrimStops(statusBarTopDp = -4f, topBarHeightDp = 0f, fadeTailDp = 0f)
        assertEquals(ChatTopScrimStops(0f, 0f, 0f), degenerate)
    }
}
