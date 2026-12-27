package com.mine.mio.infra

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.rememberMioStyleKit
import com.mine.mio.core.designsystem.theme.style.rememberSurfaceEngine
import com.mine.mio.core.model.EffectSettings
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 真 Compose + 原生图形管线回归测试（Robolectric `GraphicsMode.NATIVE`）：
 * 1. 验证 `GpuShaderWarmupOverlay` 在出厂默认 `Grain` 材质下依然挂载真实 Haze 模糊着色器预热层，不空转；
 * 2. 验证回调 `onCompleted` 严格在完成至少 2 次真实绘制（draw pass）后才触发，不会在 0 帧或仅 1 帧绘制时抢跑卸载；
 * 3. 验证 `active = false` 时零绘制、零回调。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GpuShaderWarmupOverlayLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `default Grain theme warms Haze blur layer and completes strictly after 2 real draw passes`() {
        compose.mainClock.autoAdvance = false
        var active by mutableStateOf(true)
        val drawPasses = AtomicInteger(0)
        val hazeWarmupAttached = AtomicBoolean(false)
        val completedCalls = AtomicInteger(0)
        var drawCountAtCompletion = -1

        compose.setContent {
            val defaultEffect = EffectSettings()
            val styleKit = rememberMioStyleKit(styleKitId = defaultEffect.styleKitId)
            val surfacePack = defaultEffect.activeSurfacePack()
            MioTheme(
                styleKit = styleKit,
                surfacePack = surfacePack,
            ) {
                CompositionLocalProvider(
                    LocalSurfaceEngine provides rememberSurfaceEngine(surfacePack, styleKit),
                ) {
                    GpuShaderWarmupOverlay(
                        active = active,
                        onCompleted = {
                            drawCountAtCompletion = drawPasses.get()
                            completedCalls.incrementAndGet()
                            active = false
                        },
                        onWarmupDrawPass = { count, hazeAttached ->
                            drawPasses.set(count)
                            if (hazeAttached) {
                                hazeWarmupAttached.set(true)
                            }
                        },
                    )
                }
            }
        }

        // 尚未发生真实绘制时，即使推进 2 个动画帧时钟也绝不能提前触发 onCompleted
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        assertEquals("Must not complete before any real draw pass", 0, completedCalls.get())

        // 第 1 次真实绘制（captureToImage 驱动真实 Android/Skia 绘制管线）
        compose.onRoot().captureToImage()
        assertTrue("First real draw pass must be recorded (actual=${drawPasses.get()})", drawPasses.get() >= 1)
        compose.mainClock.advanceTimeByFrame()
        assertEquals("Must not complete after only 1 draw pass", 0, completedCalls.get())

        // 第 2 次真实绘制（warmupPhase 已切至 1，触发真实重绘提交）
        compose.onRoot().captureToImage()
        assertTrue("Second real draw pass must be recorded (actual=${drawPasses.get()})", drawPasses.get() >= 2)

        // 推进收尾帧使第 2 帧提交完成并触发卸载回调
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()

        assertEquals("onCompleted must fire exactly once", 1, completedCalls.get())
        assertTrue(
            "GpuShaderWarmupOverlay must execute >= 2 real draw passes before onCompleted (actual=$drawCountAtCompletion)",
            drawCountAtCompletion >= 2,
        )
        assertTrue(
            "Default Grain theme must still attach dedicated Haze blur warmup pass",
            hazeWarmupAttached.get(),
        )
        assertFalse("Overlay should deactivate after completion", active)
    }

    @Test
    fun `inactive overlay renders nothing and never invokes onCompleted`() {
        val drawPasses = AtomicInteger(0)
        val completedCalls = AtomicInteger(0)

        compose.setContent {
            val defaultEffect = EffectSettings()
            val styleKit = rememberMioStyleKit(styleKitId = defaultEffect.styleKitId)
            val surfacePack = defaultEffect.activeSurfacePack()
            MioTheme(styleKit = styleKit, surfacePack = surfacePack) {
                CompositionLocalProvider(
                    LocalSurfaceEngine provides rememberSurfaceEngine(surfacePack, styleKit),
                ) {
                    GpuShaderWarmupOverlay(
                        active = false,
                        onCompleted = { completedCalls.incrementAndGet() },
                        onWarmupDrawPass = { count, _ -> drawPasses.set(count) },
                    )
                }
            }
        }

        compose.waitForIdle()
        assertEquals(0, drawPasses.get())
        assertEquals(0, completedCalls.get())
    }
}
