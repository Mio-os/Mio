package com.mine.mio.feature.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioControlRenderer
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.packs.debug.DebugStylePackController
import com.mine.mio.core.designsystem.theme.style.packs.debug.DevEinkPack
import com.mine.mio.core.designsystem.theme.style.packs.m3e.M3ePack
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack
import com.mine.mio.core.designsystem.theme.style.packs.original.OriginalControlRenderer
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.feature.chat.composer.ComposerBottomRow
import com.mine.mio.feature.chat.composer.ComposerDecorPill
import com.mine.mio.feature.chat.composer.ComposerDimens
import kotlin.math.max
import kotlin.math.min
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Track 6C 回归测试（debug 源集）：
 * 1. `ComposerSendStopButton` 真实委托 `MioFilledIconButton` -> `controlRenderer.FilledIconButton`，
 *    保持 `"mio_chat_send_stop"` 标签、始终可点击语义及 `active = canSend || generating` 联动；
 * 2. `ComposerDecorPill` 在亮色 `M3ePack + claude` 与 `DevEinkPack` 下把手颜色与背景表面保持高可读对比度（非白底白条）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class ChatComposerOrthogonalityTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setUp() {
        DebugStylePackController.setEnabled(true)
        ChatStageTestHarness.start()
    }

    @After
    fun tearDown() {
        ChatStageTestHarness.stop()
        DebugStylePackController.setEnabled(false)
    }

    @Test
    fun composerSendStopButtonDelegatesToFilledIconButtonAndPreservesSemantics() {
        val recordedStates = mutableListOf<Pair<Boolean, Boolean>>()
        val spyRenderer = object : MioControlRenderer by OriginalControlRenderer {
            @Composable
            override fun FilledIconButton(
                onClick: () -> Unit,
                modifier: Modifier,
                enabled: Boolean,
                active: Boolean,
                shape: Shape?,
                colors: IconButtonColors?,
                content: @Composable () -> Unit,
            ) {
                recordedStates += (enabled to active)
                OriginalControlRenderer.FilledIconButton(onClick, modifier, enabled, active, shape, colors, content)
            }
        }
        val spyPack = MioOriginalPack.copy(
            id = "test_composer_send_spy",
            controlRenderer = spyRenderer,
        )

        var canSend by mutableStateOf(false)
        var generating by mutableStateOf(false)
        var sendClicks = 0
        var cancelClicks = 0

        compose.setContent {
            MioTheme(styleKit = spyPack, darkTheme = false) {
                ComposerBottomRow(
                    modelChip = {},
                    onAttachTap = {},
                    onPillDoubleClick = {},
                    onPillVoiceStart = {},
                    onPillVoiceEnd = {},
                    messageAnimation = false,
                    generating = generating,
                    awaitingFirstToken = false,
                    attachmentMenu = {},
                    onSendClick = { sendClicks++ },
                    onCancelGenerate = { cancelClicks++ },
                    canSend = canSend,
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithTag("mio_chat_send_stop").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertTrue(
            "空草稿未生成时 FilledIconButton 应为 (enabled=true, active=false) ($recordedStates)",
            (true to false) in recordedStates,
        )
        assertEquals(1, sendClicks)

        recordedStates.clear()
        compose.runOnIdle { canSend = true }
        compose.waitForIdle()
        compose.onNodeWithTag("mio_chat_send_stop").performClick()
        compose.waitForIdle()
        assertTrue(
            "有草稿时 FilledIconButton 应切换为 (enabled=true, active=true) ($recordedStates)",
            (true to true) in recordedStates,
        )
        assertEquals(2, sendClicks)

        recordedStates.clear()
        compose.runOnIdle {
            canSend = false
            generating = true
        }
        compose.waitForIdle()
        compose.onNodeWithTag("mio_chat_send_stop").performClick()
        compose.waitForIdle()
        assertTrue(
            "生成中停止态 FilledIconButton 应保持 (enabled=true, active=true) ($recordedStates)",
            (true to true) in recordedStates,
        )
        assertEquals(1, cancelClicks)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun composerDecorPillHandleMaintainsReadableContrastInLightM3eAndDevEink() {
        var useEink by mutableStateOf(false)
        var density = Density(2f)
        var lightSurface = Color.White

        compose.setContent {
            density = LocalDensity.current
            val activePack = if (useEink) DevEinkPack else M3ePack
            MioTheme(themeId = "claude", styleKit = activePack, darkTheme = false) {
                lightSurface = MaterialTheme.styleColors.colorScheme.surface
                Box(
                    modifier = Modifier
                        .size(width = ComposerDimens.pillWidth, height = ComposerDimens.buttonSize)
                        .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, null), RectangleShape)
                        .testTag("pill_contrast_host"),
                ) {
                    ComposerDecorPill(
                        onAttachTap = {},
                        onPillDoubleClick = {},
                        onPillVoiceStart = {},
                        onPillVoiceEnd = {},
                        messageAnimation = false,
                        generating = false,
                        awaitingFirstToken = false,
                        voiceState = null,
                        pillAmplitude = null,
                    )
                }
            }
        }

        fun assertHandleContrast(label: String) {
            compose.waitForIdle()
            val pixels = compose.onNodeWithTag("pill_contrast_host").captureToImage().toPixelMap()
            val centerX = pixels.width / 2
            val handleCenterY = (pixels.height - with(density) { 10.dp.toPx() }).toInt().coerceIn(0, pixels.height - 1)
            val bgSampleY = with(density) { 6.dp.toPx() }.toInt().coerceIn(0, pixels.height - 1)
            val handlePixel = pixels[centerX, handleCenterY]
            val bgPixel = pixels[centerX, bgSampleY]
            val contrast = wcagContrast(handlePixel, bgPixel)
            assertTrue(
                "$label: 把手像素($handlePixel)相对表面背景($bgPixel, themeSurface=$lightSurface)对比度不足 ($contrast < 2.8)",
                contrast >= 2.8,
            )
        }

        assertHandleContrast("Light M3ePack + claude")

        compose.runOnIdle { useEink = true }
        assertHandleContrast("Light DevEinkPack")
    }

    private fun wcagContrast(a: Color, b: Color): Double {
        val la = a.luminance().toDouble()
        val lb = b.luminance().toDouble()
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }
}
