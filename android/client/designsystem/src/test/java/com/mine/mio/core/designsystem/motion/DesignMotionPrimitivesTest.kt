package com.mine.mio.core.designsystem.motion

import android.graphics.Matrix
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.mine.mio.core.designsystem.theme.style.DesignSystemTestFixtures
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DesignMotionPrimitivesTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun sanitizePressedScaleClampsDirtyInputsAndPreservesValidRange() {
        assertEquals(DefaultPressScale, sanitizePressedScale(Float.NaN), 0f)
        assertEquals(DefaultPressScale, sanitizePressedScale(Float.POSITIVE_INFINITY), 0f)
        assertEquals(0.5f, sanitizePressedScale(0f), 0f)
        assertEquals(0.5f, sanitizePressedScale(-2f), 0f)
        assertEquals(1f, sanitizePressedScale(1.5f), 0f)
        assertEquals(0.97f, sanitizePressedScale(0.97f), 0f)
    }

    @Test
    fun pressScaleAppliesRealCanvasScaleWithZeroRecompositionAndResetsOnReattach() {
        val source = MutableInteractionSource()
        var recomposeCount = 0
        var lastDrawnScaleX = Float.NaN
        var keepAttached by mutableStateOf(true)
        val values = FloatArray(9)
        val matrix = Matrix()
        val pressModifier = Modifier.pressScale(
            interactionSource = source,
            pressedScale = 0.97f,
            durationMs = 140,
        )

        rule.setContent {
            CompositionLocalProvider(LocalMioStyleKit provides DesignSystemTestFixtures.fakeFloatingPack) {
                // 使用 SubcomposeLayout / 条件切换验证真实的 onDetach → onAttach 节点复位；
                // 同时通过子 Modifier.drawWithContent 读取 nativeCanvas 实际缩放矩阵，杜绝安慰剂测试。
                if (keepAttached) {
                    recomposeCount += 1
                    Box(
                        modifier = Modifier
                            .testTag("press-target")
                            .size(64.dp)
                            .then(pressModifier)
                            .drawWithContent {
                                drawContext.canvas.nativeCanvas.getMatrix(matrix)
                                matrix.getValues(values)
                                lastDrawnScaleX = values[Matrix.MSCALE_X]
                                drawContent()
                            }
                            .clickable(interactionSource = source, indication = null, onClick = {}),
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onRoot().captureToImage()
        val baselineRecompose = recomposeCount
        assertEquals("Idle fast-path must draw at 1.0x", 1f, lastDrawnScaleX, 0.001f)

        val press = PressInteraction.Press(Offset(10f, 10f))
        rule.runOnUiThread { source.tryEmit(press) }
        rule.mainClock.advanceTimeBy(180)
        rule.waitForIdle()
        rule.onRoot().captureToImage()
        assertEquals("Press must not recompose", baselineRecompose, recomposeCount)
        assertEquals("Pressed canvas must scale to 0.97x", 0.97f, lastDrawnScaleX, 0.005f)

        rule.runOnUiThread { source.tryEmit(PressInteraction.Release(press)) }
        rule.mainClock.advanceTimeBy(180)
        rule.waitForIdle()
        rule.onRoot().captureToImage()
        assertEquals("Release must not recompose", baselineRecompose, recomposeCount)
        assertEquals("Released canvas must return cleanly to 1.0x", 1f, lastDrawnScaleX, 0.002f)

        // 反例：按下中途节点被 LazyColumn 停用/卸载后再重新挂回，绝不可卡死在 0.97x。
        val pressMid = PressInteraction.Press(Offset(10f, 10f))
        rule.runOnUiThread { source.tryEmit(pressMid) }
        rule.mainClock.advanceTimeBy(180)
        rule.waitForIdle()
        rule.onRoot().captureToImage()
        assertEquals(0.97f, lastDrawnScaleX, 0.005f)

        keepAttached = false
        rule.waitForIdle()
        keepAttached = true
        rule.waitForIdle()
        rule.onRoot().captureToImage()
        assertEquals("Re-attached node after mid-press detach must reset to 1.0x", 1f, lastDrawnScaleX, 0.001f)
        rule.onNodeWithTag("press-target").assertExists()
    }

    @Test
    fun pressScaleRespectsEnabledToggleAndStaleRelease() {
        val source = MutableInteractionSource()
        var enabled by mutableStateOf(true)
        var lastDrawnScaleX = Float.NaN
        val values = FloatArray(9)
        val matrix = Matrix()
        rule.setContent {
            CompositionLocalProvider(LocalMioStyleKit provides DesignSystemTestFixtures.fakeFloatingPack) {
                Box(
                    modifier = Modifier
                        .testTag("toggle-target")
                        .size(48.dp)
                        .pressScale(interactionSource = source, pressedScale = 0.95f, durationMs = 100, enabled = enabled)
                        .drawWithContent {
                            drawContext.canvas.nativeCanvas.getMatrix(matrix)
                            matrix.getValues(values)
                            lastDrawnScaleX = values[Matrix.MSCALE_X]
                            drawContent()
                        },
                )
            }
        }
        rule.waitForIdle()
        val press = PressInteraction.Press(Offset.Zero)
        rule.runOnUiThread { source.tryEmit(press) }
        rule.mainClock.advanceTimeBy(140)
        rule.waitForIdle()
        rule.onRoot().captureToImage()
        assertEquals(0.95f, lastDrawnScaleX, 0.005f)

        enabled = false
        rule.mainClock.advanceTimeBy(140)
        rule.waitForIdle()
        rule.onRoot().captureToImage()
        assertEquals("Disabling mid-press must return to 1.0x", 1f, lastDrawnScaleX, 0.002f)

        rule.runOnUiThread { source.tryEmit(PressInteraction.Cancel(press)) }
        rule.mainClock.advanceTimeBy(140)
        rule.waitForIdle()
        rule.onRoot().captureToImage()
        assertEquals(1f, lastDrawnScaleX, 0.001f)
    }

    @Test
    fun systemReducedMotionReactsLiveToContentObserverChanges() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val original = Settings.Global.getString(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE)
        val uri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        try {
            Settings.Global.putFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
            assertFalse(isSystemReducedMotion(ctx))

            var observed = true
            rule.setContent {
                val live = rememberSystemReducedMotion()
                CompositionLocalProvider(LocalReducedMotion provides live) {
                    observed = LocalReducedMotion.current
                }
            }
            rule.waitForIdle()
            assertFalse("Initial reduced motion must be false at scale=1f", observed)

            // 动态切换系统动画倍率为 0f，通过 ContentObserver 通知验证热更新（无需重启）
            Settings.Global.putFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
            ctx.contentResolver.notifyChange(uri, null)
            rule.runOnUiThread { shadowOf(android.os.Looper.getMainLooper()).idle() }
            rule.waitForIdle()
            assertTrue("Live ContentObserver change to 0f must flip LocalReducedMotion to true", observed)

            // 恢复 1f 同样实时回落 false
            Settings.Global.putFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
            ctx.contentResolver.notifyChange(uri, null)
            rule.runOnUiThread { shadowOf(android.os.Looper.getMainLooper()).idle() }
            rule.waitForIdle()
            assertFalse("Live ContentObserver restore to 1f must flip LocalReducedMotion to false", observed)
        } finally {
            if (original != null) {
                Settings.Global.putString(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, original)
            } else {
                Settings.Global.putFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
            }
        }
    }
}
