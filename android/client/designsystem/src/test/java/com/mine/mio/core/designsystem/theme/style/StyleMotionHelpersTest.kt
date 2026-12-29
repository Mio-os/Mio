package com.mine.mio.core.designsystem.theme.style

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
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
import com.mine.mio.core.designsystem.theme.ProvideMioStyleHost
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.ThemeSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain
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

    private val bootstrap = DesignSystemFakeBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

    @Test
    fun `tweenSpec and springSpec cover Smooth Expressive Stepped Instant and reducedMotion with zero delay`() {
        val smooth = DesignSystemTestFixtures.fakeMotion(paradigm = MotionParadigm.Smooth)
        val expressive = DesignSystemTestFixtures.fakeMotion(paradigm = MotionParadigm.Expressive)
        val stepped = DesignSystemTestFixtures.fakeMotion(paradigm = MotionParadigm.Stepped)
        val instant = DesignSystemTestFixtures.fakeMotion(paradigm = MotionParadigm.Instant)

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

        // Expressive：在 Smooth 基础上适度降低阻尼比，保留 stiffness 与 visibilityThreshold
        val expressiveSpring = expressive.springSpec<Float>(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium,
            visibilityThreshold = 0.005f,
            reducedMotion = false,
        ) as SpringSpec<Float>
        assertTrue(
            "Expressive 阻尼比应低于 Smooth 1.0f，实际=${expressiveSpring.dampingRatio}",
            expressiveSpring.dampingRatio < Spring.DampingRatioNoBouncy,
        )
        assertEquals(Spring.StiffnessMedium, expressiveSpring.stiffness)
        assertEquals(0.005f, expressiveSpring.visibilityThreshold)
        // 高弹性入参（< ExpressiveMinDamping=0.45f）不得被反向抬高削弱弹性
        val highBouncyExpressive = expressive.springSpec<Float>(
            dampingRatio = Spring.DampingRatioHighBouncy,
            reducedMotion = false,
        ) as SpringSpec<Float>
        assertTrue(
            "Expressive 不得将高弹性阻尼比反向抬高，实际=${highBouncyExpressive.dampingRatio}",
            highBouncyExpressive.dampingRatio <= Spring.DampingRatioHighBouncy,
        )

        // Stepped：tween 与 spring 均须转为离散步进量化曲线，不得退回连续插值
        val steppedTween = stepped.tweenSpec<Float>(
            durationMillis = 240,
            delayMillis = 20,
            easing = LinearEasing,
            reducedMotion = false,
        ) as TweenSpec<Float>
        assertEquals(240, steppedTween.durationMillis)
        assertEquals(20, steppedTween.delay)
        assertEquals(0.0f, steppedTween.easing.transform(0.10f), 0.0001f)
        assertEquals(0.25f, steppedTween.easing.transform(0.30f), 0.0001f)
        assertEquals(0.50f, steppedTween.easing.transform(0.60f), 0.0001f)
        assertEquals(0.75f, steppedTween.easing.transform(0.90f), 0.0001f)
        assertEquals(1.0f, steppedTween.easing.transform(1.0f), 0.0001f)

        val steppedSpring = stepped.springSpec<Float>(reducedMotion = false)
        assertTrue("Stepped springSpec 须退化为离散步进 TweenSpec，实际=$steppedSpring", steppedSpring is TweenSpec)
        val steppedSpringEasing = (steppedSpring as TweenSpec<Float>).easing
        assertEquals(0.25f, steppedSpringEasing.transform(0.35f), 0.0001f)
        assertEquals(1.0f, steppedSpringEasing.transform(1.0f), 0.0001f)

        // Instant / reducedMotion / 非正时长：必须严格等于 snap(delayMillis = 0)（杀死透传非零 delayMillis 变异）
        assertEquals(snap<Float>(delayMillis = 0), instant.tweenSpec<Float>(220, delayMillis = 40, reducedMotion = false))
        assertEquals(snap<Float>(delayMillis = 0), instant.springSpec<Float>(reducedMotion = false))
        assertEquals(snap<Float>(delayMillis = 0), smooth.tweenSpec<Float>(220, delayMillis = 40, reducedMotion = true))
        assertEquals(snap<Float>(delayMillis = 0), stepped.tweenSpec<Float>(220, delayMillis = 40, reducedMotion = true))
        assertEquals(snap<Float>(delayMillis = 0), smooth.springSpec<Float>(reducedMotion = true))
        assertEquals(snap<Float>(delayMillis = 0), smooth.tweenSpec<Float>(0, delayMillis = 40, reducedMotion = false))
        assertEquals(snap<Float>(delayMillis = 0), smooth.tweenSpec<Float>(-10, delayMillis = 40, reducedMotion = false))
    }

    @Test
    fun `mioTween mioSpring mioDurationMillis degrade to snap and zero under Instant or LocalReducedMotion`() {
        val smoothPack = DesignSystemTestFixtures.fakeFloatingPack.copy(
            id = "test_smooth_motion",
            tokens = DesignSystemTestFixtures.fakeFloatingPack.tokens.copy(
                motion = DesignSystemTestFixtures.fakeMotion(paradigm = MotionParadigm.Smooth),
            ),
        )
        val instantPack = DesignSystemTestFixtures.fakeFloatingPack.copy(
            id = "test_instant_motion",
            tokens = DesignSystemTestFixtures.fakeFloatingPack.tokens.copy(
                motion = DesignSystemTestFixtures.fakeMotion(paradigm = MotionParadigm.Instant),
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

        // 切到 MotionParadigm.Instant（即使系统未开减动效）：一律退化为零延迟 snap() 与 0ms
        compose.runOnIdle { activePack = instantPack }
        compose.waitForIdle()
        assertEquals("Instant 下 mioTween 须严格为 snap(0)（零延迟）", snap<Float>(delayMillis = 0), capturedTween)
        assertEquals("Instant 下 mioSpring 须严格为 snap(0)", snap<Float>(delayMillis = 0), capturedSpring)
        assertEquals(0, capturedDuration)

        // 切回 Smooth 但开启 LocalReducedMotion：仍一律退化为零延迟 snap() 与 0ms
        compose.runOnIdle {
            activePack = smoothPack
            reducedMotion = true
        }
        compose.waitForIdle()
        assertEquals("LocalReducedMotion 下 mioTween 须严格为 snap(0)（零延迟）", snap<Float>(delayMillis = 0), capturedTween)
        assertEquals("LocalReducedMotion 下 mioSpring 须严格为 snap(0)", snap<Float>(delayMillis = 0), capturedSpring)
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
        val softShapes = DesignSystemTestFixtures.fakeShapes().copy(
            container = RoundedCornerShape(24.dp),
            control = RoundedCornerShape(14.dp),
            pill = CircleShape,
            avatar = CircleShape,
            bubble = RoundedCornerShape(20.dp),
            overlay = RoundedCornerShape(24.dp),
        )
        val sharpShapes = DesignSystemTestFixtures.fakeShapes().copy(
            container = RectangleShape,
            control = RoundedCornerShape(2.dp),
            pill = RectangleShape,
            avatar = RectangleShape,
            bubble = RectangleShape,
            overlay = RoundedCornerShape(4.dp),
        )
        val packA = DesignSystemTestFixtures.fakeFloatingPack.copy(
            id = "test_pack_soft",
            tokens = DesignSystemTestFixtures.fakeFloatingPack.tokens.copy(
                shapes = softShapes,
                typography = DesignSystemTestFixtures.fakeTypography(codeFontFamily = JetBrainsMono),
                motion = DesignSystemTestFixtures.fakeMotion(paradigm = MotionParadigm.Smooth),
            ),
        )
        val packB = DesignSystemTestFixtures.fakeFloatingPack.copy(
            id = "test_pack_sharp",
            tokens = DesignSystemTestFixtures.fakeFloatingPack.tokens.copy(
                shapes = sharpShapes,
                typography = DesignSystemTestFixtures.fakeTypography(codeFontFamily = FontFamily.Serif),
                motion = DesignSystemTestFixtures.fakeMotion(paradigm = MotionParadigm.Instant),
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

    @Test
    fun `t09 ProvideMioStyleHost exposes unified MaterialTheme mioShapes across Squircle and sharp packs`() {
        val sharpPack = DesignSystemTestFixtures.fakeFloatingPack.copy(
            id = "test_t09_host_sharp",
            tokens = DesignSystemTestFixtures.fakeFloatingPack.tokens.copy(
                shapes = StyleShapeTokens.fromGeometry(
                    xsCorner = 0.dp,
                    smallCorner = 0.dp,
                    mediumCorner = 0.dp,
                    largeCorner = 0.dp,
                    groupOuterCorner = 0.dp,
                    groupInnerCorner = 0.dp,
                    groupItemSpacing = 4.dp,
                    bubbleTailCorner = 0.dp,
                    cornerCurve = CornerCurve.Circular,
                ),
            ),
        )
        try {
            StylePackRegistry.register(sharpPack)
            var activeId by mutableStateOf(DesignSystemTestFixtures.SQUIRCLE_PACK_ID)
            var capturedShapes: StyleShapeTokens? = null
            var capturedMaterialMedium: Any? = null

            compose.setContent {
                ProvideMioStyleHost(
                    themeSettings = ThemeSettings(),
                    effectSettings = EffectSettings(styleKitId = activeId),
                    isDark = false,
                ) {
                    capturedShapes = MaterialTheme.mioShapes
                    capturedMaterialMedium = MaterialTheme.shapes.medium
                }
            }
            compose.waitForIdle()

            val lg = requireNotNull(capturedShapes)
            assertFalse(lg.isSharpGeometry)
            assertTrue(capturedMaterialMedium is RoundedCornerShape)
            assertTrue(lg.shapeFor(16.dp) is ContinuousRoundedCornerShape)
            assertEquals(CircleShape, lg.pill)

            compose.runOnIdle { activeId = sharpPack.id }
            compose.waitForIdle()

            val sharp = requireNotNull(capturedShapes)
            assertTrue(sharp.isSharpGeometry)
            assertEquals(RectangleShape, sharp.container)
            assertEquals(RectangleShape, sharp.control)
            assertEquals(RectangleShape, sharp.pill)
            assertEquals(RectangleShape, sharp.avatar)
            assertEquals(RectangleShape, sharp.bubble)
            assertEquals(RectangleShape, sharp.overlay)
            assertEquals(RoundedCornerShape(0.dp), capturedMaterialMedium)
        } finally {
            StylePackRegistry.unregister(sharpPack.id)
        }
    }
}
