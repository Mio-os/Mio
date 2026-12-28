package com.mine.mio.core.designsystem.theme.style

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.JetBrainsMono
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * `StyleMotionHelpers` 契约单测：
 * 1. 验证 `tweenSpec` / `springSpec` 与组合树入口 `mioTween` / `mioSpring` / `mioDurationMillis`
 *    在 `MotionParadigm.Instant` 与 `LocalReducedMotion` 下严格退化为 `snap()` / `0`；
 * 2. 验证在 `MotionParadigm.Smooth` 且未开减动效时返回真实 `tween` / `spring` / 原时长；
 * 3. 验证 `MaterialTheme.mioShapes` / `MaterialTheme.mioMotion` / `MaterialTheme.mioCodeFontFamily`
 *    跟随当前 `StylePack` 动态热切换。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StyleMotionHelpersTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `tweenSpec and springSpec return real specs in Smooth and snap in Instant or reducedMotion`() {
        val smooth = StyleMotionTokens(paradigm = MotionParadigm.Smooth)
        val instant = StyleMotionTokens(paradigm = MotionParadigm.Instant)

        val smoothTween = smooth.tweenSpec<Float>(
            durationMillis = 220,
            delayMillis = 15,
            easing = LinearEasing,
            reducedMotion = false,
        )
        assertTrue("Smooth 应返回真实 TweenSpec", smoothTween is TweenSpec)
        assertEquals(tween<Float>(220, 15, LinearEasing), smoothTween)

        val smoothSpring = smooth.springSpec<Float>(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow,
            visibilityThreshold = 0.01f,
            reducedMotion = false,
        )
        assertTrue("Smooth 应返回真实 SpringSpec", smoothSpring is SpringSpec)
        assertEquals(
            spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessLow,
                visibilityThreshold = 0.01f,
            ),
            smoothSpring,
        )

        assertEquals(snap<Float>(), instant.tweenSpec<Float>(220, reducedMotion = false))
        assertEquals(snap<Float>(), instant.springSpec<Float>(reducedMotion = false))
        assertEquals(snap<Float>(), smooth.tweenSpec<Float>(220, reducedMotion = true))
        assertEquals(snap<Float>(), smooth.springSpec<Float>(reducedMotion = true))
        assertEquals(snap<Float>(), smooth.tweenSpec<Float>(0, reducedMotion = false))
        assertEquals(snap<Float>(), smooth.tweenSpec<Float>(-10, reducedMotion = false))
    }

    @Test
    fun `mioTween mioSpring mioDurationMillis degrade to snap and zero under Instant or LocalReducedMotion`() {
        val smoothPack = StylePackRegistry.Default.copy(
            id = "test_smooth_motion",
            tokens = StylePackRegistry.Default.tokens.copy(
                motion = StyleMotionTokens(paradigm = MotionParadigm.Smooth),
            ),
        )
        val instantPack = StylePackRegistry.Default.copy(
            id = "test_instant_motion",
            tokens = StylePackRegistry.Default.tokens.copy(
                motion = StyleMotionTokens(paradigm = MotionParadigm.Instant),
            ),
        )

        var activePack by mutableStateOf(smoothPack)
        var reducedMotion by mutableStateOf(false)
        var capturedTween: FiniteAnimationSpec<Float>? = null
        var capturedSpring: FiniteAnimationSpec<Float>? = null
        var capturedDuration = -1
        var capturedNegativeDuration = -1

        compose.setContent {
            CompositionLocalProvider(
                LocalMioStyleKit provides activePack,
                LocalReducedMotion provides reducedMotion,
            ) {
                capturedTween = mioTween<Float>(durationMillis = 240, delayMillis = 10, easing = LinearEasing)
                capturedSpring = mioSpring<Float>(dampingRatio = 0.75f, stiffness = 400f, visibilityThreshold = 0.002f)
                capturedDuration = mioDurationMillis(240)
                capturedNegativeDuration = mioDurationMillis(-8)
            }
        }
        compose.waitForIdle()

        assertTrue("Smooth + reducedMotion=false 应返回真实 TweenSpec", capturedTween is TweenSpec)
        assertEquals(tween<Float>(240, 10, LinearEasing), capturedTween)
        assertTrue("Smooth + reducedMotion=false 应返回真实 SpringSpec", capturedSpring is SpringSpec)
        assertEquals(spring(dampingRatio = 0.75f, stiffness = 400f, visibilityThreshold = 0.002f), capturedSpring)
        assertEquals(240, capturedDuration)
        assertEquals(0, capturedNegativeDuration)

        // 切到 MotionParadigm.Instant（即使系统未开减动效）：一律退化为 snap() 与 0ms
        compose.runOnIdle { activePack = instantPack }
        compose.waitForIdle()
        assertTrue("Instant 下 mioTween 应退化为 SnapSpec", capturedTween is SnapSpec)
        assertTrue("Instant 下 mioSpring 应退化为 SnapSpec", capturedSpring is SnapSpec)
        assertEquals(0, capturedDuration)

        // 切回 Smooth 但开启 LocalReducedMotion：仍一律退化为 snap() 与 0ms
        compose.runOnIdle {
            activePack = smoothPack
            reducedMotion = true
        }
        compose.waitForIdle()
        assertTrue("LocalReducedMotion 下 mioTween 应退化为 SnapSpec", capturedTween is SnapSpec)
        assertTrue("LocalReducedMotion 下 mioSpring 应退化为 SnapSpec", capturedSpring is SnapSpec)
        assertEquals(0, capturedDuration)

        // 关闭 LocalReducedMotion：恢复真实动画规格与原时长
        compose.runOnIdle { reducedMotion = false }
        compose.waitForIdle()
        assertTrue(capturedTween is TweenSpec)
        assertTrue(capturedSpring is SpringSpec)
        assertEquals(240, capturedDuration)
    }

    @Test
    fun `mioShapes mioMotion and mioCodeFontFamily switch dynamically with active StylePack`() {
        val softShapes = StyleShapeTokens(
            container = RoundedCornerShape(24.dp),
            control = RoundedCornerShape(14.dp),
            pill = CircleShape,
            avatar = CircleShape,
            bubble = RoundedCornerShape(20.dp),
            overlay = RoundedCornerShape(24.dp),
        )
        val sharpShapes = StyleShapeTokens(
            container = RectangleShape,
            control = RoundedCornerShape(2.dp),
            pill = RectangleShape,
            avatar = RectangleShape,
            bubble = RectangleShape,
            overlay = RoundedCornerShape(4.dp),
        )
        val packA = StylePackRegistry.Default.copy(
            id = "test_pack_soft",
            tokens = StylePackRegistry.Default.tokens.copy(
                shapes = softShapes,
                typography = StyleTypographyTokens(codeFontFamily = JetBrainsMono),
                motion = StyleMotionTokens(paradigm = MotionParadigm.Smooth),
            ),
        )
        val packB = StylePackRegistry.Default.copy(
            id = "test_pack_sharp",
            tokens = StylePackRegistry.Default.tokens.copy(
                shapes = sharpShapes,
                typography = StyleTypographyTokens(codeFontFamily = FontFamily.Serif),
                motion = StyleMotionTokens(paradigm = MotionParadigm.Instant),
            ),
        )

        var activePack by mutableStateOf(packA)
        var capturedShapes: StyleShapeTokens? = null
        var capturedMotion: StyleMotionTokens? = null
        var capturedCodeFont: FontFamily? = null

        compose.setContent {
            CompositionLocalProvider(LocalMioStyleKit provides activePack) {
                capturedShapes = MaterialTheme.mioShapes
                capturedMotion = MaterialTheme.mioMotion
                capturedCodeFont = MaterialTheme.mioCodeFontFamily
            }
        }
        compose.waitForIdle()

        assertEquals(softShapes, capturedShapes)
        assertEquals(CircleShape, capturedShapes?.pill)
        assertEquals(CircleShape, capturedShapes?.avatar)
        assertEquals(MotionParadigm.Smooth, capturedMotion?.paradigm)
        assertEquals(JetBrainsMono, capturedCodeFont)

        compose.runOnIdle { activePack = packB }
        compose.waitForIdle()

        assertEquals(sharpShapes, capturedShapes)
        assertEquals(RectangleShape, capturedShapes?.pill)
        assertEquals(RectangleShape, capturedShapes?.avatar)
        assertEquals(RoundedCornerShape(2.dp), capturedShapes?.control)
        assertEquals(MotionParadigm.Instant, capturedMotion?.paradigm)
        assertEquals(FontFamily.Serif, capturedCodeFont)
    }
}
