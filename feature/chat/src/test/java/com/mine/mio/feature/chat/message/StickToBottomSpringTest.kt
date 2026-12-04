package com.mine.mio.feature.chat.message

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StickToBottomSpringTest {

    @Test
    fun singleBlockGrowthRampsSmoothlyAndSettlesWithoutOvershoot() {
        val spring = StickToBottomSpring()
        var overhang = 200f
        val dt = 1f / 120f
        val steps = mutableListOf<Float>()

        var frames = 0
        while (overhang > 0f && frames < 120) {
            val s = spring.step(overhang, dt)
            assertTrue("每帧步长不得为负: $s", s >= 0f)
            assertTrue("单帧步长不得超过当前余量（零过冲）: step=$s overhang=$overhang", s <= overhang + 1e-4f)
            steps += s
            overhang = (overhang - s).coerceAtLeast(0f)
            frames++
        }

        assertEquals(0f, overhang, 0.01f)
        assertEquals(0f, spring.velocityPxPerSec, 0.01f)
        // 首帧不应 1 帧硬拽完整个 200px，必须柔滑起步并加速
        assertTrue("首帧应平滑起步而非瞬间硬拽: first=${steps.first()}", steps.first() < 20f)
        assertTrue("应在 1 秒内收敛: frames=$frames", frames < 90)
        assertTrue("加速段后续帧步长应大于首帧: max=${steps.max()} first=${steps.first()}", steps.max() > steps.first() * 2f)
    }

    @Test
    fun midFlightArrivalInheritsVelocityContinuously() {
        val spring = StickToBottomSpring()
        val dt = 1f / 60f
        var overhang = 120f
        repeat(4) {
            overhang -= spring.step(overhang, dt)
        }
        val velocityBeforeNewBlock = spring.velocityPxPerSec
        assertTrue("追底途中应积累正向速度: $velocityBeforeNewBlock", velocityBeforeNewBlock > 100f)

        // 中途又来一个新块（+150px），速度必须无缝继承继续平滑加速，不重置为 0
        overhang += 150f
        val nextStep = spring.step(overhang, dt)
        assertTrue(
            "新块到达后应继承动量平滑加速: vAfter=${spring.velocityPxPerSec} vBefore=$velocityBeforeNewBlock",
            spring.velocityPxPerSec > velocityBeforeNewBlock,
        )
        assertTrue("继承动量后步长应明显大于静止起步: nextStep=$nextStep", nextStep > 5f)
    }

    @Test
    fun resetImmediatelyClearsMomentum() {
        val spring = StickToBottomSpring()
        spring.step(300f, 1f / 60f)
        spring.step(280f, 1f / 60f)
        assertTrue(spring.velocityPxPerSec > 0f)

        spring.reset()
        assertEquals(0f, spring.velocityPxPerSec, 0f)
    }

    @Test
    fun continuousStreamingMaintainsBoundedEquilibriumLagAt60And120Hz() {
        for (hz in listOf(60, 120)) {
            val spring = StickToBottomSpring()
            val dt = 1f / hz
            val growthPerSec = 360f // ~120 tok/s 对应增长速率
            var overhang = 0f
            repeat(hz * 2) {
                overhang += growthPerSec * dt
                val s = spring.step(overhang, dt)
                overhang = (overhang - s).coerceAtLeast(0f)
            }
            // 理论稳态滞后 = (damping / stiffness) * growthPerSec ≈ 45px
            assertTrue("稳态滞后应收敛在合理缓冲带内 (${hz}Hz): overhang=$overhang", overhang in 20f..80f)
            // 停止输出后应在 0.5s 内完全贴底
            repeat(hz) {
                overhang = (overhang - spring.step(overhang, dt)).coerceAtLeast(0f)
            }
            assertEquals("停流后必须归零贴底 (${hz}Hz)", 0f, overhang, 0.01f)
        }
    }
}
