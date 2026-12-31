package com.mine.mio.core.designsystem.component

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.StylePacksTestBootstrapRule
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.GlassLensLiftState
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LiquidGlassPack
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.rememberGlassLensLift
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 液态玻璃水滴透镜抬落与连续帧拖动弹簧回归测试：
// ① 轻点切页水滴保持鼓起滑完路程，抵达目标位再落平；
// ② 高频（8ms/120Hz）连续拖动更新目标时滑块必须持续前进绝不冻结；
// ③ 回落动画中途快速连点打断后观察协程存活、目标错位静止兜底落平。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LiquidGlassLensStateTest {

    private val bootstrap = StylePacksTestBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

    @Test
    fun `轻点切页期间透镜保持鼓起，滑到目标位后才落平`() {
        var pos by mutableFloatStateOf(0f)
        lateinit var lift: GlassLensLiftState

        compose.mainClock.autoAdvance = false
        compose.setContent {
            MioTheme(styleKit = LiquidGlassPack) {
                lift = rememberGlassLensLift(currentPos = { pos }, settledTarget = 0f)
            }
        }
        compose.mainClock.advanceTimeByFrame()

        try {
            // 模拟轻点第 4 槽（目标 = 4f）后立即松手，此时滑块仍在 0f 未抵达
            compose.runOnIdle {
                lift.onPressDown()
                lift.expectTarget(4f)
                lift.onPressRelease()
            }
            compose.mainClock.advanceTimeBy(240L)
            assertTrue(
                "透镜尚未抵达目标位（pos=$pos），水滴应保持鼓起（press=${lift.pressProgress.value}）",
                lift.pressProgress.value > 0.85f,
            )

            // 滑块滑行至中途 2.0f：仍应保持鼓起（pos 持续变化，兜底静止计时重置）
            compose.runOnIdle { pos = 2.0f }
            compose.mainClock.advanceTimeBy(160L)
            assertTrue(
                "滑行中途水滴应继续保持鼓起（press=${lift.pressProgress.value}）",
                lift.pressProgress.value > 0.85f,
            )

            // 滑块抵达目标 4.0f：水滴应自动回落至 0
            compose.runOnIdle { pos = 4.0f }
            compose.mainClock.advanceTimeBy(600L)
            assertTrue(
                "抵达目标位后水滴应落平（press=${lift.pressProgress.value}）",
                lift.pressProgress.value < 0.05f,
            )
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `高频连续拖动更新目标时滑块持续前进绝不冻结，松手后平稳落定`() {
        lateinit var follower: GlassDragFollower
        lateinit var lift: GlassLensLiftState

        compose.mainClock.autoAdvance = false
        compose.setContent {
            MioTheme(styleKit = LiquidGlassPack) {
                follower = rememberGlassDragFollower(initialPosition = 0f)
                lift = rememberGlassLensLift(currentPos = { follower.value }, settledTarget = 0f)
            }
        }
        compose.mainClock.advanceTimeByFrame()

        try {
            compose.runOnIdle {
                lift.onPressDown()
                follower.startDrag(currentPosition = 0f, initialTarget = 0.2f)
            }
            // 模拟 120Hz 手指连续向右拖动（每 8ms 更新一次 target，累计 320ms 从 0.2f 拖到 3.8f）
            var previous = 0f
            var movedSteps = 0
            for (step in 1..40) {
                val fingerTarget = 0.2f + (3.6f * step / 40f)
                compose.runOnIdle { follower.moveTo(fingerTarget) }
                compose.mainClock.advanceTimeBy(8L)
                val cur = follower.value
                assertTrue("拖动过程中位置不应反向回退：prev=$previous, cur=$cur", cur >= previous - 0.001f)
                if (cur > previous + 0.01f) movedSteps++
                previous = cur
            }
            assertTrue("高频拖动必须持续前进（movedSteps=$movedSteps, pos=${follower.value}）", movedSteps >= 12)
            assertTrue("拖至 3.8f 附近时滑块应明显跟进（pos=${follower.value}）", follower.value > 2.5f)
            assertTrue("拖动期水滴应保持鼓起（press=${lift.pressProgress.value}）", lift.pressProgress.value > 0.85f)

            // 松手落位到第 4 槽（4.0f），等动画结束水滴自动落平
            compose.runOnIdle {
                lift.expectTarget(4f)
                follower.settleTo(4f)
                lift.onPressRelease()
            }
            compose.mainClock.advanceTimeBy(900L)
            compose.waitForIdle()
            assertFalse("松手落定后不应仍处于拖动/落定态", follower.active)
            assertTrue("应落位在 4.0f（actual=${follower.value}）", kotlin.math.abs(follower.value - 4f) < 0.01f)
            assertTrue("落定后水滴应自动落平（press=${lift.pressProgress.value}）", lift.pressProgress.value < 0.05f)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `回落中途快速连点打断动画后观察协程不死，最终到位仍正常落平`() {
        var pos by mutableFloatStateOf(0f)
        lateinit var lift: GlassLensLiftState

        compose.mainClock.autoAdvance = false
        compose.setContent {
            MioTheme(styleKit = LiquidGlassPack) {
                lift = rememberGlassLensLift(currentPos = { pos }, settledTarget = 0f)
            }
        }
        compose.mainClock.advanceTimeByFrame()

        try {
            // 第一轮：切到 1f 并触发开始回落
            compose.runOnIdle {
                lift.onPressDown()
                lift.expectTarget(1f)
                lift.onPressRelease()
            }
            compose.mainClock.advanceTimeBy(160L)
            compose.runOnIdle { pos = 1f }
            // 推进 40ms，让回落动画正好跑到中途
            compose.mainClock.advanceTimeBy(40L)

            // 第二轮：在回落动画尚未结束时快速再点回 0f（旧实现会在此抛 CancellationException 杀掉 LaunchedEffect）
            compose.runOnIdle {
                lift.onPressDown()
                lift.expectTarget(0f)
                lift.onPressRelease()
            }
            compose.mainClock.advanceTimeBy(160L)
            compose.runOnIdle { pos = 0f }
            compose.mainClock.advanceTimeBy(800L)

            assertTrue(
                "回落中途被连点打断后，到位仍应正常落平，不可永久卡在撑宽态（press=${lift.pressProgress.value}）",
                lift.pressProgress.value < 0.05f,
            )
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun `目标错位且位置静止时兜底自动落平，绝不永久停在撑宽态`() {
        var pos by mutableFloatStateOf(0f)
        lateinit var lift: GlassLensLiftState

        compose.mainClock.autoAdvance = false
        compose.setContent {
            MioTheme(styleKit = LiquidGlassPack) {
                lift = rememberGlassLensLift(currentPos = { pos }, settledTarget = 0f)
            }
        }
        compose.mainClock.advanceTimeByFrame()

        try {
            // 模拟异常错位：期待目标 1f，但位置始终停在 0f 不动
            compose.runOnIdle {
                lift.onPressDown()
                lift.expectTarget(1f)
                lift.onPressRelease()
            }
            compose.mainClock.advanceTimeBy(250L)
            assertTrue("未超时前保持鼓起（press=${lift.pressProgress.value}）", lift.pressProgress.value > 0.85f)

            // 静止超过兜底阈值后应自动回落
            compose.mainClock.advanceTimeBy(900L)
            assertTrue(
                "目标错位静止超时后应兜底落平（press=${lift.pressProgress.value}）",
                lift.pressProgress.value < 0.05f,
            )
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }
}
