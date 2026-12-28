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
        while (overhang > 0f && frames < 180) {
            val s = spring.step(overhang, dt)
            assertTrue("每帧步长不得为负: $s", s >= 0f)
            assertTrue("单帧步长不得超过当前余量（零过冲）: step=$s overhang=$overhang", s <= overhang + 1e-4f)
            if (s > 0f) steps += s
            overhang = (overhang - s).coerceAtLeast(0f)
            frames++
        }

        assertEquals(0f, overhang, 0.01f)
        // 首帧不应硬拽，必须柔和起步并加速
        assertTrue("首帧应平滑起步而非瞬间硬拽: first=${steps.first()}", steps.first() < 10f)
        assertTrue("应在 1.5 秒内自然柔和收敛: frames=$frames", frames < 180)
        assertTrue("加速段后续帧步长应大于首帧: max=${steps.max()} first=${steps.first()}", steps.max() > steps.first() * 2f)
    }

    @Test
    fun subPixelAccumulatorPreservesFrameRateConsistencyAcross60And120Hz() {
        fun runForMs(hz: Int, durationMs: Int): Float {
            val spring = StickToBottomSpring()
            var overhang = 180f
            val dt = 1f / hz
            val frames = (hz * durationMs) / 1000
            repeat(frames) {
                val s = spring.step(overhang, dt)
                overhang = (overhang - s).coerceAtLeast(0f)
            }
            return overhang
        }
        // 300ms 时 60Hz 与 120Hz 剩余距离应高度一致（无 120Hz 翻倍抢跑）
        val rem60 = runForMs(60, 300)
        val rem120 = runForMs(120, 300)
        assertTrue("60Hz 与 120Hz 追底进度应一致: rem60=$rem60 rem120=$rem120", kotlin.math.abs(rem60 - rem120) < 12f)
    }

    @Test
    fun midFlightArrivalInheritsVelocityContinuously() {
        val spring = StickToBottomSpring()
        val dt = 1f / 60f
        var overhang = 120f
        repeat(6) {
            overhang -= spring.step(overhang, dt)
        }
        val velocityBeforeNewBlock = spring.velocityPxPerSec
        assertTrue("追底途中应积累正向速度: $velocityBeforeNewBlock", velocityBeforeNewBlock > 60f)

        // 中途又来一个新块（+150px），速度必须无缝继承继续平滑加速，不重置为 0
        overhang += 150f
        val nextStep = spring.step(overhang, dt)
        assertTrue(
            "新块到达后应继承动量平滑加速: vAfter=${spring.velocityPxPerSec} vBefore=$velocityBeforeNewBlock",
            spring.velocityPxPerSec > velocityBeforeNewBlock,
        )
        assertTrue("继承动量后步长应明显大于静止起步: nextStep=$nextStep", nextStep >= 3f)
    }

    @Test
    fun decaySoftlyReducesVelocityWithoutAbruptZeroCliff() {
        val spring = StickToBottomSpring()
        spring.step(200f, 1f / 60f)
        spring.step(190f, 1f / 60f)
        val v0 = spring.velocityPxPerSec
        assertTrue(v0 > 50f)

        spring.decay(1f / 60f)
        val v1 = spring.velocityPxPerSec
        assertTrue("短窗衰减后应平滑下降而非瞬间清零: v0=$v0 v1=$v1", v1 > 1f && v1 < v0)
    }

    @Test
    fun resetImmediatelyClearsMomentumAndAccumulator() {
        val spring = StickToBottomSpring()
        spring.step(10f, 1f / 120f)
        spring.reset()
        assertEquals(0f, spring.velocityPxPerSec, 0f)
        assertEquals(0f, spring.accumulatedPx, 0f)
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
            // 理论稳态滞后 = (damping / stiffness) * growthPerSec ≈ 77.5px
            assertTrue("稳态滞后应收敛在柔和缓冲带内 (${hz}Hz): overhang=$overhang", overhang in 50f..110f)
            // 停止输出后应在 1.5s 内完全柔和贴底
            repeat((hz * 1.5f).toInt()) {
                overhang = (overhang - spring.step(overhang, dt)).coerceAtLeast(0f)
            }
            assertEquals("停流后必须归零贴底 (${hz}Hz)", 0f, overhang, 0.01f)
        }
    }

    @Test
    fun fastStreaming1690PxPerSecStaysWellInsideBufferAt60And120Hz() {
        for (hz in listOf(60, 120)) {
            val spring = StickToBottomSpring()
            val dt = 1f / hz
            val growthPerSec = 1690f
            var overhang = 0f
            var maxOverhang = 0f
            repeat(hz * 3) {
                overhang += growthPerSec * dt
                val step = spring.step(overhang, dt)
                assertTrue("零过冲 (${hz}Hz): step=$step overhang=$overhang", step <= overhang + 1e-4f)
                overhang = (overhang - step).coerceAtLeast(0f)
                if (overhang > maxOverhang) maxOverhang = overhang
            }
            assertTrue(
                "1690px/s 高速吐字下最大滞后必须压在 200px 内 (${hz}Hz): maxOverhang=$maxOverhang",
                maxOverhang <= 200f,
            )
        }
    }

    @Test
    fun finalTailSettleFrom16PxCompletesWithin180MsWithoutOvershoot() {
        for (hz in listOf(60, 120)) {
            val spring = StickToBottomSpring()
            val dt = 1f / hz
            var overhang = 16f
            var frames = 0
            while (overhang > 0f && frames < hz) {
                val step = spring.step(overhang, dt)
                assertTrue("零过冲 (${hz}Hz): step=$step overhang=$overhang", step <= overhang + 1e-4f)
                overhang = (overhang - step).coerceAtLeast(0f)
                frames++
            }
            val elapsedMs = frames * 1000f / hz
            assertEquals("16px 尾段必须完全归零 (${hz}Hz)", 0f, overhang, 0.01f)
            assertTrue(
                "最后 16px 必须在 180ms 内收口，避免 500ms+ 逐像素爬行 (${hz}Hz): elapsedMs=$elapsedMs",
                elapsedMs <= 180f,
            )
            assertEquals("收口归零后速度应清零避免无谓空转滑行 (${hz}Hz)", 0f, spring.velocityPxPerSec, 0.01f)
        }
    }

    @Test
    fun boostBandRemainsMonotonicAndSmoothOnDropped25To33MsFrames() {
        for (dt in listOf(0.025f, 0.033f)) {
            val spring = StickToBottomSpring()
            var overhang = 500f
            var prevStep = -1f
            var sawZeroVelocityOscillation = false
            var maxStep = 0f
            repeat(15) { frame ->
                val step = spring.step(overhang, dt)
                if (step > maxStep) maxStep = step
                assertTrue("零过冲 (dt=$dt frame=$frame): step=$step overhang=$overhang", step <= overhang + 1e-4f)
                if (overhang > 40f && spring.velocityPxPerSec == 0f) {
                    sawZeroVelocityOscillation = true
                }
                overhang = (overhang - step).coerceAtLeast(0f)
                prevStep = step
            }
            assertTrue("掉帧期间增压带绝不可发生显式欧拉速度归零锯齿震荡 (dt=$dt)", !sawZeroVelocityOscillation)
            assertTrue("单帧 33ms 从静止追 500px 不得出现整屏瞬移 (dt=$dt maxStep=$maxStep)", maxStep < 220f)
            assertTrue("15 帧内应显著追近并收敛 (dt=$dt overhang=$overhang prevStep=$prevStep)", overhang < 120f)
        }
    }
}
