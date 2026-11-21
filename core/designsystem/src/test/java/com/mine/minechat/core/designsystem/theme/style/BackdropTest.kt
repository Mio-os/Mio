package com.mine.minechat.core.designsystem.theme.style

import dev.chrisbanes.haze.HazeState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

// Backdrop 作用域契约（D15/D16）：环境采样源提取——无背景降颗粒、页内可采、嵌套一层可采、深度超预算降颗粒
class BackdropTest {

    @Test
    fun `无背景 - 玻璃降颗粒`() {
        assertNull(backdropHazeFor(null))
    }

    @Test
    fun `页面背景 depth0 - 可采样`() {
        val state = HazeState()
        assertEquals(state, backdropHazeFor(Backdrop(state, 0)))
    }

    @Test
    fun `嵌套一层 depth1 - 可采样（侧边栏条目场景）`() {
        val state = HazeState()
        assertEquals(state, backdropHazeFor(Backdrop(state, 1)))
    }

    @Test
    fun `深度超预算 depth2 - 玻璃降颗粒（D16 上限=2 层离屏）`() {
        assertNull(backdropHazeFor(Backdrop(HazeState(), 2)))
        assertNull(backdropHazeFor(Backdrop(HazeState(), 3)))
    }
}
