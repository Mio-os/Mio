package com.mine.mio.core.designsystem.component

import android.graphics.Matrix
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop as KyantBackdrop
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.motion.mioPressFeedback
import com.mine.mio.core.designsystem.motion.pressScale
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.Backdrop as StyleBackdrop
import com.mine.mio.core.designsystem.theme.style.ChromeBlurTarget
import com.mine.mio.core.designsystem.theme.style.ClassicPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.DefaultControlRenderer
import com.mine.mio.core.designsystem.theme.style.DelegatingPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.FloatingPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.LocalBackdrop
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioHomeNavCenterAction
import com.mine.mio.core.designsystem.theme.style.MioHomeNavTabItem
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.PressFeedback
import com.mine.mio.core.designsystem.theme.style.StyleMotionTokens
import com.mine.mio.core.designsystem.theme.style.StyleNavTransitions
import com.mine.mio.core.designsystem.theme.style.StylePackRegistry
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LIQUID_GLASS_SEGMENT_TRACK_TAG
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import dev.chrisbanes.haze.rememberHazeState
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TopLevelChromeRoutingTest {

    @get:Rule
    val compose = createComposeRule()

    private fun collectAncestorModifierNames(node: SemanticsNode): List<String> =
        generateSequence(node.layoutInfo) { it.parentInfo }
            .flatMap { info -> info.getModifierInfo().asSequence().map { it.modifier::class.java.name } }
            .toList()

    private fun hasLiquidGlassBackdropModifier(node: SemanticsNode): Boolean =
        collectAncestorModifierNames(node).any { it.startsWith("com.kyant.backdrop.") }

    private fun assertColorNear(label: String, expected: Color, actual: Color, tolerance: Float = 0.03f) {
        assertTrue(
            "$label: expected=$expected actual=$actual",
            abs(expected.red - actual.red) <= tolerance &&
                abs(expected.green - actual.green) <= tolerance &&
                abs(expected.blue - actual.blue) <= tolerance,
        )
    }

    @Test
    fun t04_topLevelFloatingBarRoutesByNavUsesGlassAndMatchesSettingsFloatingTopBar() {
        var scenario by mutableIntStateOf(0)
        var observedIsGlass = false
        var observedNavUsesGlass = false

        compose.setContent {
            val pack = if (scenario == 0) StylePackRegistry.Original else StylePackRegistry.LiquidGlass
            val allowGlass = scenario != 2
            val titleTop = when (scenario) {
                0 -> "原风顶层"
                1 -> "液态顶层"
                else -> "降级顶层"
            }
            val titleSettings = when (scenario) {
                0 -> "原风设置"
                1 -> "液态设置"
                else -> "降级设置"
            }
            MioTheme(styleKit = pack, allowGlass = allowGlass) {
                val haze = rememberHazeState()
                val engine = LocalSurfaceEngine.current
                val settingsBackdrop = if (engine.navUsesGlass) {
                    rememberCanvasBackdrop { drawRect(Color.White) }
                } else {
                    null
                }
                SideEffect {
                    observedIsGlass = engine.isGlass
                    observedNavUsesGlass = engine.navUsesGlass
                }
                CompositionLocalProvider(LocalBackdrop provides StyleBackdrop(haze)) {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f)) {
                            TopLevelPage(title = titleTop) { _, _ ->
                                Text("内容区")
                            }
                        }
                        SettingsFloatingTopBar(
                            title = titleSettings,
                            onBack = {},
                            collapseProgress = { 1f },
                            topBarActions = {},
                            glassBackdrop = settingsBackdrop,
                        )
                    }
                }
            }
        }
        compose.waitForIdle()

        // 场景 0：MioOriginalPack (Route B BackgroundOnly, allowGlass = true + LocalBackdrop)
        assertTrue("MioOriginalPack(allowGlass=true) 应保持 isGlass=true", observedIsGlass)
        assertFalse("MioOriginalPack(Route B) 必须保持 navUsesGlass=false", observedNavUsesGlass)
        val origTopLevelFloating = compose.onAllNodesWithText("原风顶层").fetchSemanticsNodes()[1]
        val origSettingsFloating = compose.onNodeWithText("原风设置").fetchSemanticsNode()
        assertFalse(
            "SettingsFloatingTopBar 在 MioOriginalPack 下不得命中 liquidGlassNavBar: ${collectAncestorModifierNames(origSettingsFloating)}",
            hasLiquidGlassBackdropModifier(origSettingsFloating),
        )
        assertFalse(
            "T04: TopLevelFloatingBar 在 MioOriginalPack(Route B) 下不得误入 liquidGlassNavBar，须与 SettingsFloatingTopBar 一致: ${collectAncestorModifierNames(origTopLevelFloating)}",
            hasLiquidGlassBackdropModifier(origTopLevelFloating),
        )

        // 场景 1：LiquidGlassPack (Route A LiveContent, allowGlass = true)
        compose.runOnIdle { scenario = 1 }
        compose.waitForIdle()
        assertTrue("LiquidGlassPack(allowGlass=true) 必须满足 navUsesGlass=true", observedNavUsesGlass)
        val lgTopLevelFloating = compose.onAllNodesWithText("液态顶层").fetchSemanticsNodes()[1]
        val lgSettingsFloating = compose.onNodeWithText("液态设置").fetchSemanticsNode()
        assertTrue(
            "LiquidGlassPack 下 TopLevelFloatingBar 必须命中 liquidGlassNavBar: ${collectAncestorModifierNames(lgTopLevelFloating)}",
            hasLiquidGlassBackdropModifier(lgTopLevelFloating),
        )
        assertTrue(
            "LiquidGlassPack 下 SettingsFloatingTopBar 必须命中 liquidGlassNavBar: ${collectAncestorModifierNames(lgSettingsFloating)}",
            hasLiquidGlassBackdropModifier(lgSettingsFloating),
        )

        // 场景 2：LiquidGlassPack (allowGlass = false) -> navUsesGlass == false，退回普通 surface。
        compose.runOnIdle { scenario = 2 }
        compose.waitForIdle()
        assertFalse("LiquidGlassPack(allowGlass=false) 必须满足 navUsesGlass=false", observedNavUsesGlass)
        val lgNoGlassFloating = compose.onAllNodesWithText("降级顶层").fetchSemanticsNodes()[1]
        assertFalse(
            "LiquidGlassPack(allowGlass=false) 不得进入 liquidGlassNavBar: ${collectAncestorModifierNames(lgNoGlassFloating)}",
            hasLiquidGlassBackdropModifier(lgNoGlassFloating),
        )
    }

    @Test
    fun styleNavTransitionsReturnsNoneForInstantAndReducedMotionAndNonEmptyForStandard() {
        val instant = StyleMotionTokens(paradigm = MotionParadigm.Instant)
            .resolveNavTransitions(reducedMotion = false)
        assertEquals(EnterTransition.None, instant.push.targetContentEnter)
        assertEquals(ExitTransition.None, instant.push.initialContentExit)
        assertEquals(EnterTransition.None, instant.pop.targetContentEnter)
        assertEquals(ExitTransition.None, instant.pop.initialContentExit)
        assertEquals(EnterTransition.None, instant.fade.targetContentEnter)
        assertEquals(ExitTransition.None, instant.fade.initialContentExit)

        val smoothReduced = StyleMotionTokens(paradigm = MotionParadigm.Smooth)
            .resolveNavTransitions(reducedMotion = true)
        assertEquals(EnterTransition.None, smoothReduced.push.targetContentEnter)
        assertEquals(ExitTransition.None, smoothReduced.push.initialContentExit)
        assertEquals(EnterTransition.None, smoothReduced.pop.targetContentEnter)
        assertEquals(ExitTransition.None, smoothReduced.pop.initialContentExit)
        assertEquals(EnterTransition.None, smoothReduced.fade.targetContentEnter)
        assertEquals(ExitTransition.None, smoothReduced.fade.initialContentExit)

        val expressiveReduced = StyleMotionTokens(paradigm = MotionParadigm.Expressive)
            .resolveNavTransitions(reducedMotion = true)
        assertEquals(EnterTransition.None, expressiveReduced.push.targetContentEnter)
        assertEquals(ExitTransition.None, expressiveReduced.push.initialContentExit)

        val smooth = StyleMotionTokens(paradigm = MotionParadigm.Smooth)
            .resolveNavTransitions(reducedMotion = false)
        assertNotEquals(EnterTransition.None, smooth.push.targetContentEnter)
        assertNotEquals(ExitTransition.None, smooth.push.initialContentExit)
        assertNotEquals(EnterTransition.None, smooth.pop.targetContentEnter)
        assertNotEquals(ExitTransition.None, smooth.pop.initialContentExit)
        assertNotEquals(EnterTransition.None, smooth.fade.targetContentEnter)
        assertNotEquals(ExitTransition.None, smooth.fade.initialContentExit)

        val expressive = StyleMotionTokens(paradigm = MotionParadigm.Expressive)
            .resolveNavTransitions(reducedMotion = false)
        assertNotEquals(EnterTransition.None, expressive.push.targetContentEnter)
        assertNotEquals(ExitTransition.None, expressive.pop.initialContentExit)

        val customFade = fadeIn() togetherWith fadeOut()
        val customPackMotion = StyleMotionTokens(
            paradigm = MotionParadigm.Smooth,
            navTransitions = StyleNavTransitions(push = customFade, pop = customFade, fade = customFade),
        )
        assertEquals(customFade, customPackMotion.resolveNavTransitions(reducedMotion = false).push)
        assertEquals(EnterTransition.None, customPackMotion.resolveNavTransitions(reducedMotion = true).push.targetContentEnter)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun mioPressFeedbackSupportsAllFiveProtocolsRoundedAlphaSafetyAndReducedMotion() {
        val source = MutableInteractionSource()
        val parentBg = Color(0xFFCCE8FF)
        var activeFeedback by mutableStateOf<PressFeedback>(PressFeedback.Scale(0.92f))
        var reducedMotion by mutableStateOf(false)
        var lastScaleX = Float.NaN
        var lastScaleY = Float.NaN
        var lastTransX = Float.NaN
        var lastTransY = Float.NaN
        var expectedDxPx = 0f
        var expectedDyPx = 0f
        val matrix = Matrix()
        val values = FloatArray(9)

        compose.setContent {
            val density = LocalDensity.current
            expectedDxPx = with(density) { 4.dp.toPx() }
            expectedDyPx = with(density) { 6.dp.toPx() }
            val pack = StylePackRegistry.Original.copy(
                id = "test_press_feedback_pack",
                tokens = StylePackRegistry.Original.tokens.copy(
                    motion = StyleMotionTokens(
                        paradigm = MotionParadigm.Smooth,
                        pressFeedback = activeFeedback,
                    ),
                ),
            )
            MioTheme(styleKit = pack) {
                CompositionLocalProvider(LocalReducedMotion provides reducedMotion) {
                    Box(
                        modifier = Modifier
                            .size(80.dp)
                            .background(parentBg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .testTag("press-feedback-target")
                                .size(48.dp)
                                .mioPressFeedback(interactionSource = source, durationMs = 120)
                                .drawWithContent {
                                    drawContext.canvas.nativeCanvas.getMatrix(matrix)
                                    matrix.getValues(values)
                                    lastScaleX = values[Matrix.MSCALE_X]
                                    lastScaleY = values[Matrix.MSCALE_Y]
                                    lastTransX = values[Matrix.MTRANS_X]
                                    lastTransY = values[Matrix.MTRANS_Y]
                                    drawContent()
                                }
                                .background(Color.White, RoundedCornerShape(16.dp)),
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureToImage()
        val baselineTransX = lastTransX
        val baselineTransY = lastTransY
        assertEquals(1f, lastScaleX, 0.001f)
        assertEquals(1f, lastScaleY, 0.001f)

        // 1) PressFeedback.Scale(0.92f)
        val p1 = PressInteraction.Press(Offset.Zero)
        compose.runOnUiThread { source.tryEmit(p1) }
        compose.mainClock.advanceTimeBy(180)
        compose.waitForIdle()
        compose.onRoot().captureToImage()
        assertEquals("Scale(0.92f) 应缩放到 0.92x", 0.92f, lastScaleX, 0.01f)
        compose.runOnUiThread { source.tryEmit(PressInteraction.Release(p1)) }
        compose.mainClock.advanceTimeBy(180)
        compose.waitForIdle()
        compose.onRoot().captureToImage()
        assertEquals("Scale 松手后应归位 1.0x", 1f, lastScaleX, 0.005f)

        // 2) PressFeedback.FlipInset：内部轻微压暗 + 下沉微缩，圆角外透明角严格保留父背景色零黑框外溢
        compose.runOnIdle { activeFeedback = PressFeedback.FlipInset }
        compose.waitForIdle()
        val p2 = PressInteraction.Press(Offset.Zero)
        compose.runOnUiThread { source.tryEmit(p2) }
        compose.mainClock.advanceTimeBy(180)
        compose.waitForIdle()
        val flipPixels = compose.onNodeWithTag("press-feedback-target").captureToImage().toPixelMap()
        val flipCenter = flipPixels[flipPixels.width / 2, flipPixels.height / 2]
        val flipCorner = flipPixels[1, 1]
        assertTrue(
            "FlipInset 按压态应产生微沉形变 (scale=$lastScaleX, dy=${lastTransY - baselineTransY})",
            lastScaleX < 0.998f && lastTransY > baselineTransY + 0.1f,
        )
        assertTrue(
            "FlipInset 圆角内部白块应按矩阵轻微压暗 (center=$flipCenter)",
            flipCenter.red in 0.85f..0.97f && flipCenter.green in 0.85f..0.97f && flipCenter.blue in 0.85f..0.97f,
        )
        assertColorNear("FlipInset 圆角外透明角严禁黑框外溢", parentBg, flipCorner)
        compose.runOnUiThread { source.tryEmit(PressInteraction.Release(p2)) }
        compose.mainClock.advanceTimeBy(180)
        compose.waitForIdle()
        compose.onRoot().captureToImage()
        assertEquals(1f, lastScaleX, 0.005f)

        // 3) PressFeedback.HardOffset(4.dp, 6.dp) — 0ms 瞬时硬偏移、零缩放，Release 与 Cancel 均立即复位
        compose.runOnIdle { activeFeedback = PressFeedback.HardOffset(dx = 4.dp, dy = 6.dp) }
        compose.waitForIdle()
        val p3 = PressInteraction.Press(Offset.Zero)
        compose.runOnUiThread { source.tryEmit(p3) }
        compose.waitForIdle()
        compose.onRoot().captureToImage()
        assertEquals("HardOffset 不得缩放", 1f, lastScaleX, 0.001f)
        assertEquals("HardOffset X 偏移应等于 4.dp", expectedDxPx, lastTransX - baselineTransX, 0.5f)
        assertEquals("HardOffset Y 偏移应等于 6.dp", expectedDyPx, lastTransY - baselineTransY, 0.5f)
        compose.runOnUiThread { source.tryEmit(PressInteraction.Release(p3)) }
        compose.waitForIdle()
        compose.onRoot().captureToImage()
        assertEquals("HardOffset 松手应瞬时复位 X", baselineTransX, lastTransX, 0.5f)
        assertEquals("HardOffset 松手应瞬时复位 Y", baselineTransY, lastTransY, 0.5f)

        val p3Cancel = PressInteraction.Press(Offset.Zero)
        compose.runOnUiThread { source.tryEmit(p3Cancel) }
        compose.waitForIdle()
        compose.onRoot().captureToImage()
        assertEquals(expectedDxPx, lastTransX - baselineTransX, 0.5f)
        compose.runOnUiThread { source.tryEmit(PressInteraction.Cancel(p3Cancel)) }
        compose.waitForIdle()
        compose.onRoot().captureToImage()
        assertEquals("HardOffset Cancel 应瞬时复位 X", baselineTransX, lastTransX, 0.5f)
        assertEquals("HardOffset Cancel 应瞬时复位 Y", baselineTransY, lastTransY, 0.5f)

        // 4) PressFeedback.InvertFlash — 0ms 保留 Alpha 通道反相、圆角外透明角零反相方块，Release/Cancel 均复原
        compose.runOnIdle { activeFeedback = PressFeedback.InvertFlash }
        compose.waitForIdle()
        val idlePixels = compose.onNodeWithTag("press-feedback-target").captureToImage().toPixelMap()
        assertColorNear("InvertFlash 静止态中心应为白", Color.White, idlePixels[idlePixels.width / 2, idlePixels.height / 2])
        assertColorNear("InvertFlash 静止态透明角应为父背景", parentBg, idlePixels[1, 1])

        val p4 = PressInteraction.Press(Offset.Zero)
        compose.runOnUiThread { source.tryEmit(p4) }
        compose.waitForIdle()
        val pressedPixels = compose.onNodeWithTag("press-feedback-target").captureToImage().toPixelMap()
        val pressedCenter = pressedPixels[pressedPixels.width / 2, pressedPixels.height / 2]
        val pressedCorner = pressedPixels[1, 1]
        assertEquals("InvertFlash 不得缩放", 1f, lastScaleX, 0.001f)
        assertEquals("InvertFlash 不得位移 X", baselineTransX, lastTransX, 0.5f)
        assertEquals("InvertFlash 不得位移 Y", baselineTransY, lastTransY, 0.5f)
        assertColorNear("InvertFlash 按压态圆角内部白块应反相为纯黑", Color.Black, pressedCenter, tolerance = 0.05f)
        assertColorNear("InvertFlash 圆角外透明角严禁反相方块外溢", parentBg, pressedCorner)

        compose.runOnUiThread { source.tryEmit(PressInteraction.Release(p4)) }
        compose.waitForIdle()
        val releasedPixels = compose.onNodeWithTag("press-feedback-target").captureToImage().toPixelMap()
        assertColorNear("InvertFlash Release 后中心应复原为白", Color.White, releasedPixels[releasedPixels.width / 2, releasedPixels.height / 2])
        assertColorNear("InvertFlash Release 后透明角仍为父背景", parentBg, releasedPixels[1, 1])

        val p4Cancel = PressInteraction.Press(Offset.Zero)
        compose.runOnUiThread { source.tryEmit(p4Cancel) }
        compose.waitForIdle()
        val cancelledBefore = compose.onNodeWithTag("press-feedback-target").captureToImage().toPixelMap()
        assertColorNear("InvertFlash 再次按压应反相为黑", Color.Black, cancelledBefore[cancelledBefore.width / 2, cancelledBefore.height / 2], tolerance = 0.05f)
        compose.runOnUiThread { source.tryEmit(PressInteraction.Cancel(p4Cancel)) }
        compose.waitForIdle()
        val cancelledAfter = compose.onNodeWithTag("press-feedback-target").captureToImage().toPixelMap()
        assertColorNear("InvertFlash Cancel 后中心应复原为白", Color.White, cancelledAfter[cancelledAfter.width / 2, cancelledAfter.height / 2])

        // 5) PressFeedback.None — 零缩放零位移
        compose.runOnIdle { activeFeedback = PressFeedback.None }
        compose.waitForIdle()
        val p5 = PressInteraction.Press(Offset.Zero)
        compose.runOnUiThread { source.tryEmit(p5) }
        compose.mainClock.advanceTimeBy(180)
        compose.waitForIdle()
        compose.onRoot().captureToImage()
        assertEquals("None 必须保持 1.0x", 1f, lastScaleX, 0.001f)
        assertEquals("None 必须保持 0 位移 X", baselineTransX, lastTransX, 0.5f)
        assertEquals("None 必须保持 0 位移 Y", baselineTransY, lastTransY, 0.5f)
        compose.runOnUiThread { source.tryEmit(PressInteraction.Release(p5)) }
        compose.waitForIdle()

        // 6) LocalReducedMotion = true — 强制覆盖 HardOffset 为零形变
        compose.runOnIdle {
            activeFeedback = PressFeedback.HardOffset(dx = 4.dp, dy = 6.dp)
            reducedMotion = true
        }
        compose.waitForIdle()
        val p6 = PressInteraction.Press(Offset.Zero)
        compose.runOnUiThread { source.tryEmit(p6) }
        compose.mainClock.advanceTimeBy(180)
        compose.waitForIdle()
        compose.onRoot().captureToImage()
        assertEquals("ReducedMotion=true 必须保持 1.0x", 1f, lastScaleX, 0.001f)
        assertEquals("ReducedMotion=true 必须保持 0 位移 X", baselineTransX, lastTransX, 0.5f)
        assertEquals("ReducedMotion=true 必须保持 0 位移 Y", baselineTransY, lastTransY, 0.5f)
        compose.runOnUiThread { source.tryEmit(PressInteraction.Release(p6)) }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun mioPressFeedbackDynamicOverrideUpdatesMidPressAndMidReleaseImmediately() {
        val source = MutableInteractionSource()
        var overrideFeedback by mutableStateOf<PressFeedback>(PressFeedback.Scale(0.90f))
        var lastScaleX = Float.NaN
        var lastTransX = Float.NaN
        var lastTransY = Float.NaN
        var expectedDxPx = 0f
        var expectedDyPx = 0f
        val matrix = Matrix()
        val values = FloatArray(9)

        compose.setContent {
            val density = LocalDensity.current
            expectedDxPx = with(density) { 4.dp.toPx() }
            expectedDyPx = with(density) { 6.dp.toPx() }
            MioTheme(styleKit = StylePackRegistry.Original) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .mioPressFeedback(
                            interactionSource = source,
                            durationMs = 200,
                            feedbackOverride = overrideFeedback,
                        )
                        .drawWithContent {
                            drawContext.canvas.nativeCanvas.getMatrix(matrix)
                            matrix.getValues(values)
                            lastScaleX = values[Matrix.MSCALE_X]
                            lastTransX = values[Matrix.MTRANS_X]
                            lastTransY = values[Matrix.MTRANS_Y]
                            drawContent()
                        },
                )
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureToImage()
        val baselineTransX = lastTransX
        val baselineTransY = lastTransY

        // 1) 按住期间从 Scale(0.90f) 动态切换至 HardOffset(4.dp, 6.dp)，无需松手立即重绘生效
        val holdPress = PressInteraction.Press(Offset.Zero)
        compose.runOnUiThread { source.tryEmit(holdPress) }
        compose.mainClock.advanceTimeBy(260)
        compose.waitForIdle()
        compose.onRoot().captureToImage()
        assertEquals(0.90f, lastScaleX, 0.01f)

        compose.runOnIdle { overrideFeedback = PressFeedback.HardOffset(dx = 4.dp, dy = 6.dp) }
        compose.waitForIdle()
        compose.onRoot().captureToImage()
        assertEquals("按住期间切至 HardOffset 应立即取消缩放", 1f, lastScaleX, 0.001f)
        assertEquals("按住期间切至 HardOffset 应立即生效 X 偏移", expectedDxPx, lastTransX - baselineTransX, 0.5f)
        assertEquals("按住期间切至 HardOffset 应立即生效 Y 偏移", expectedDyPx, lastTransY - baselineTransY, 0.5f)

        // 2) 按住期间继续切至 None，立即归零
        compose.runOnIdle { overrideFeedback = PressFeedback.None }
        compose.waitForIdle()
        compose.onRoot().captureToImage()
        assertEquals(1f, lastScaleX, 0.001f)
        assertEquals(baselineTransX, lastTransX, 0.5f)
        assertEquals(baselineTransY, lastTransY, 0.5f)
        compose.runOnUiThread { source.tryEmit(PressInteraction.Release(holdPress)) }
        compose.waitForIdle()

        // 3) 松手回弹途中切为 PressFeedback.None，progressAnim 必须立即归零而不拖尾
        compose.runOnIdle { overrideFeedback = PressFeedback.Scale(0.88f) }
        compose.waitForIdle()
        val tailPress = PressInteraction.Press(Offset.Zero)
        compose.runOnUiThread { source.tryEmit(tailPress) }
        compose.mainClock.advanceTimeBy(260)
        compose.waitForIdle()
        compose.onRoot().captureToImage()
        assertEquals(0.88f, lastScaleX, 0.01f)

        compose.mainClock.autoAdvance = false
        try {
            compose.runOnUiThread { source.tryEmit(PressInteraction.Release(tailPress)) }
            compose.mainClock.advanceTimeByFrame()
            compose.mainClock.advanceTimeBy(16)
            compose.onRoot().captureToImage()
            assertTrue("松手 32ms 时应仍处于回弹途中 (scale=$lastScaleX)", lastScaleX < 0.995f)

            compose.runOnIdle {
                overrideFeedback = PressFeedback.None
                Snapshot.sendApplyNotifications()
            }
            compose.mainClock.advanceTimeByFrame()
            compose.onRoot().captureToImage()
            assertEquals("回弹途中切为 PressFeedback.None 必须立即归零到 1.0x", 1f, lastScaleX, 0.001f)

            // 切回 Scale(0.88f)（不重新按压），验证 progressAnim 本身已真实归零而非被 None 掩盖
            compose.runOnIdle {
                overrideFeedback = PressFeedback.Scale(0.88f)
                Snapshot.sendApplyNotifications()
            }
            compose.mainClock.advanceTimeByFrame()
            compose.onRoot().captureToImage()
            assertEquals("progressAnim 已真实归零，切回 Scale 不得闪回缩小态", 1f, lastScaleX, 0.001f)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun legacyPressScaleDelegatesToActiveStylePackPressFeedback() {
        val source = MutableInteractionSource()
        var lastScaleX = Float.NaN
        var lastTransX = Float.NaN
        var expectedDxPx = 0f
        val matrix = Matrix()
        val values = FloatArray(9)

        compose.setContent {
            expectedDxPx = with(LocalDensity.current) { 5.dp.toPx() }
            val brutalPack = StylePackRegistry.Original.copy(
                id = "test_brutal_press_scale_compat",
                tokens = StylePackRegistry.Original.tokens.copy(
                    motion = StyleMotionTokens(
                        paradigm = MotionParadigm.Instant,
                        pressFeedback = PressFeedback.HardOffset(dx = 5.dp, dy = 0.dp),
                    ),
                ),
            )
            MioTheme(styleKit = brutalPack) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .pressScale(interactionSource = source)
                        .drawWithContent {
                            drawContext.canvas.nativeCanvas.getMatrix(matrix)
                            matrix.getValues(values)
                            lastScaleX = values[Matrix.MSCALE_X]
                            lastTransX = values[Matrix.MTRANS_X]
                            drawContent()
                        },
                )
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureToImage()
        val baselineTransX = lastTransX

        val press = PressInteraction.Press(Offset.Zero)
        compose.runOnUiThread { source.tryEmit(press) }
        compose.waitForIdle()
        compose.onRoot().captureToImage()
        assertEquals("pressScale 兼容签名在 HardOffset 风格包下应委派到 mioPressFeedback（零缩放）", 1f, lastScaleX, 0.001f)
        assertEquals("pressScale 兼容签名在 HardOffset 风格包下应产出确定 X 偏移", expectedDxPx, lastTransX - baselineTransX, 0.5f)
        compose.runOnUiThread { source.tryEmit(PressInteraction.Release(press)) }
    }

    @Test
    fun liquidGlassChromeRendererOwnsChromaticHomeBottomBarAndCustomChromeReplacesShell() {
        var scenario by mutableIntStateOf(0)
        var homeClicks = 0
        var settingsClicks = 0
        var chatClicks = 0

        val customChrome = object : DelegatingPageChromeRenderer(FloatingPageChromeRenderer) {
            @Composable
            override fun HomeBottomBar(
                tabs: List<MioHomeNavTabItem>,
                selectedTabIndex: Int,
                centerAction: MioHomeNavCenterAction,
                pagerPosition: (() -> Float)?,
                glassBackdrop: KyantBackdrop?,
                modifier: Modifier,
                defaultContent: @Composable () -> Unit,
            ) {
                Text("自定义底栏壳体", modifier = modifier.testTag("custom_chrome_home_bar"))
            }
        }
        val customPack = StylePackRegistry.Original.copy(
            id = "test_custom_chrome_home_bar_pack",
            chromeRenderer = customChrome,
        )

        compose.setContent {
            val activePack = when (scenario) {
                0, 1 -> StylePackRegistry.LiquidGlass
                else -> customPack
            }
            val allowGlass = scenario != 1
            MioTheme(styleKit = activePack, allowGlass = allowGlass) {
                val backdrop = if (allowGlass) rememberCanvasBackdrop { drawRect(Color.White) } else null
                val tabs = listOf(
                    MioHomeNavTabItem("Home", MioIconKey.HomeTab, "主页", "mio_home_tab_home") { homeClicks++ },
                    MioHomeNavTabItem("Pets", MioIconKey.HomePets, "桌宠", "mio_home_tab_pets") {},
                    MioHomeNavTabItem("Creation", MioIconKey.HomeCreation, "创作", "mio_home_tab_creation") {},
                    MioHomeNavTabItem("Settings", MioIconKey.HomeSettings, "设置", "mio_home_tab_settings") { settingsClicks++ },
                )
                val center = MioHomeNavCenterAction(MioIconKey.ChatText, "聊天", "mio_home_tab_chat") { chatClicks++ }
                LocalMioStyleKit.current.chromeRenderer.HomeBottomBar(
                    tabs = tabs,
                    selectedTabIndex = 0,
                    centerAction = center,
                    glassBackdrop = backdrop,
                ) {
                    Text("默认底栏兜底", modifier = Modifier.testTag("default_home_bar_fallback"))
                }
            }
        }
        compose.waitForIdle()

        // 场景 0：LiquidGlassPack(allowGlass=true) -> LiquidGlassPageChromeRenderer 接管渲染，不回落 defaultContent
        assertTrue(
            "LiquidGlassPack.chromeRenderer 必须接管色差透镜底栏，不得落入 defaultContent",
            compose.onAllNodesWithText("默认底栏兜底").fetchSemanticsNodes().isEmpty(),
        )
        compose.onNodeWithTag("mio_liquid_glass_home_lens").assertIsDisplayed()
        val homeTabNode = compose.onNodeWithTag("mio_home_tab_home").fetchSemanticsNode()
        assertEquals(Role.Tab, homeTabNode.config[SemanticsProperties.Role])
        compose.onNodeWithTag("mio_home_tab_chat").assertIsDisplayed()
        assertTrue(
            "LiquidGlass 底栏必须挂接液态玻璃 backdrop 修饰符",
            hasLiquidGlassBackdropModifier(homeTabNode),
        )
        compose.onNodeWithTag("mio_home_tab_home").performClick()
        compose.onNodeWithTag("mio_home_tab_settings").performClick()
        compose.onNodeWithTag("mio_home_tab_chat").performClick()
        compose.waitForIdle()
        assertEquals(1, homeClicks)
        assertEquals(1, settingsClicks)
        assertEquals(1, chatClicks)

        // 场景 1：LiquidGlassPack(allowGlass=false) -> 优雅回落 defaultContent
        compose.runOnIdle { scenario = 1 }
        compose.waitForIdle()
        compose.onNodeWithTag("default_home_bar_fallback").assertIsDisplayed()

        // 场景 2：自定义 StylePack.chromeRenderer 完整替换底栏壳体
        compose.runOnIdle { scenario = 2 }
        compose.waitForIdle()
        compose.onNodeWithTag("custom_chrome_home_bar").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("默认底栏兜底").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun t10_floatingNavAndSegmentTabRowRouteViaPackRenderersOnly() {
        var scenario by mutableIntStateOf(0)
        val opaquePack = StylePackRegistry.Original.copy(
            id = "test_t10_opaque_classic",
            chromeBlurTarget = ChromeBlurTarget.None,
            chromeRenderer = ClassicPageChromeRenderer,
            surfaceCompiler = { palette, isDark, tuning, allowGlass ->
                val base = StylePackRegistry.Original.surfaceCompiler(palette, isDark, tuning, allowGlass)
                base.copy(semantics = base.semantics.copy(supportsGlass = false, staticBackdropBlurDp = 0f))
            },
        )
        val lgWithPlainRenderers = StylePackRegistry.LiquidGlass.copy(
            id = "test_t10_lg_plain_renderers",
            chromeRenderer = FloatingPageChromeRenderer,
            controlRenderer = DefaultControlRenderer(),
        )
        compose.setContent {
            val pack = when (scenario) {
                0 -> StylePackRegistry.Original
                1 -> opaquePack
                2, 4 -> StylePackRegistry.LiquidGlass
                else -> lgWithPlainRenderers
            }
            val allowGlass = scenario != 4
            MioTheme(styleKit = pack, allowGlass = allowGlass) {
                val backdrop = if (LocalSurfaceEngine.current.navUsesGlass) {
                    rememberCanvasBackdrop { drawRect(Color.White) }
                } else {
                    null
                }
                CompositionLocalProvider(LocalTabsGlassBackdrop provides backdrop) {
                    Column(Modifier.fillMaxSize()) {
                        TopLevelFloatingOverlayBar(
                            title = "T10顶层",
                            collapseProgress = { 1f },
                            topBarActions = {},
                            glassBackdrop = backdrop,
                        )
                        SettingsFloatingTopBar(
                            title = "T10设置",
                            onBack = {},
                            collapseProgress = { 1f },
                            topBarActions = {},
                            glassBackdrop = backdrop,
                        )
                        SegmentTabRow(
                            tabs = listOf("T10甲", "T10乙"),
                            selected = 0,
                            onSelect = {},
                            glassBackdrop = backdrop,
                        )
                        SegmentTabAction(
                            icon = LocalMioIconPack.current.resolve(MioIconKey.Add),
                            contentDescription = "T10动作",
                            onClick = {},
                            modifier = Modifier.testTag("t10_tab_action"),
                        )
                    }
                }
            }
        }
        fun assertAllBackdrop(expected: Boolean, label: String) {
            compose.waitForIdle()
            val topNode = compose.onNodeWithText("T10顶层").fetchSemanticsNode()
            val settingsNode = compose.onNodeWithText("T10设置").fetchSemanticsNode()
            val actionNode = compose.onNodeWithTag("t10_tab_action").fetchSemanticsNode()
            val segTrackNodes = compose.onAllNodesWithTag(LIQUID_GLASS_SEGMENT_TRACK_TAG).fetchSemanticsNodes()
            assertEquals("$label TopLevelFloatingOverlayBar", expected, hasLiquidGlassBackdropModifier(topNode))
            assertEquals("$label SettingsFloatingTopBar", expected, hasLiquidGlassBackdropModifier(settingsNode))
            assertEquals("$label SegmentTabAction", expected, hasLiquidGlassBackdropModifier(actionNode))
            if (expected) {
                assertEquals("$label SegmentTabRow must render LiquidGlass track", 1, segTrackNodes.size)
                assertTrue("$label SegmentTabRow track must mount backdrop", hasLiquidGlassBackdropModifier(segTrackNodes.single()))
            } else {
                assertTrue("$label SegmentTabRow must NOT render LiquidGlass track", segTrackNodes.isEmpty())
                val segLabelNode = compose.onNodeWithText("T10甲").fetchSemanticsNode()
                assertFalse("$label SegmentTabRow must NOT mount backdrop", hasLiquidGlassBackdropModifier(segLabelNode))
            }
        }
        // 0: MioOriginalPack -> no backdrop
        assertAllBackdrop(false, "MioOriginalPack")
        // 1: opaque Classic pack -> no backdrop
        compose.runOnIdle { scenario = 1 }
        assertAllBackdrop(false, "OpaqueClassicPack")
        // 2: LiquidGlassPack(allowGlass=true) -> all 4 mount real backdrop via pack renderers
        compose.runOnIdle { scenario = 2 }
        assertAllBackdrop(true, "LiquidGlassPack(allowGlass=true)")
        // 3: navUsesGlass=true BUT plain FloatingPageChromeRenderer + DefaultControlRenderer -> zero backdrop leak!
        compose.runOnIdle { scenario = 3 }
        assertAllBackdrop(false, "PlainRenderersEvenWhenNavUsesGlassTrue")
        // 4: LiquidGlassPack(allowGlass=false) -> degrades to zero backdrop
        compose.runOnIdle { scenario = 4 }
        assertAllBackdrop(false, "LiquidGlassPack(allowGlass=false)")
    }
}
