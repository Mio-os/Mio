package com.mine.mio.feature.chat

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.ProvideMioStyleHost
import com.mine.mio.core.designsystem.theme.style.ChromeBlurTarget
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.NeumorphismPackId
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPackId
import com.mine.mio.core.model.ChatBackgroundSettings
import com.mine.mio.core.model.ColorMode
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.NodeBackground
import com.mine.mio.core.model.ThemeSettings
import com.mine.mio.feature.chat.background.ChatBackground
import com.mine.mio.feature.chat.background.hasActiveChatRichBackground
import dev.chrisbanes.haze.rememberHazeState
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ChatChromeBlurRoutingTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setUp() {
        ChatStageTestHarness.start()
    }

    @After
    fun tearDown() {
        ChatStageTestHarness.stop()
    }

    @Test
    fun `backgroundOnly without rich background disables all blur sources`() {
        val routing = resolveChatBlurRouting(ChromeBlurTarget.BackgroundOnly, hasRichBackground = false)
        assertFalse(routing.backgroundSourceActive)
        assertFalse(routing.messageListChromeSourceActive)
        assertFalse(routing.bubbleHazeActive)
        assertEquals(ChatChromeHazeSource.None, routing.chromeHazeSource)
    }

    @Test
    fun `backgroundOnly with rich background samples background only`() {
        val routing = resolveChatBlurRouting(ChromeBlurTarget.BackgroundOnly, hasRichBackground = true)
        assertTrue(routing.backgroundSourceActive)
        assertFalse(routing.messageListChromeSourceActive)
        assertTrue(routing.bubbleHazeActive)
        assertEquals(ChatChromeHazeSource.BackgroundOnly, routing.chromeHazeSource)
    }

    @Test
    fun `liveContent activates isolated messageList chrome source regardless of background`() {
        for (hasRichBackground in listOf(false, true)) {
            val routing = resolveChatBlurRouting(ChromeBlurTarget.LiveContent, hasRichBackground)
            assertTrue(routing.backgroundSourceActive)
            assertTrue(routing.messageListChromeSourceActive)
            assertTrue(routing.bubbleHazeActive)
            assertEquals(ChatChromeHazeSource.LiveContent, routing.chromeHazeSource)
        }
    }

    @Test
    fun `none target disables all blur sources regardless of background`() {
        for (hasRichBackground in listOf(false, true)) {
            val routing = resolveChatBlurRouting(ChromeBlurTarget.None, hasRichBackground)
            assertFalse(routing.backgroundSourceActive)
            assertFalse(routing.messageListChromeSourceActive)
            assertFalse(routing.bubbleHazeActive)
            assertEquals(ChatChromeHazeSource.None, routing.chromeHazeSource)
        }
    }

    @Test
    fun `hasActiveChatRichBackground resolves local node and wallpaper capability states`() {
        val emptySettings = ChatBackgroundSettings(followNodeBackground = false)
        assertFalse(hasActiveChatRichBackground(emptySettings, NodeBackground(), isLandscape = false, supportsWallpaper = true))

        val blankLocalImage = ChatBackgroundSettings(followNodeBackground = false, activeBackground = "   ")
        assertFalse(hasActiveChatRichBackground(blankLocalImage, NodeBackground(), isLandscape = false, supportsWallpaper = true))

        val localGradient = ChatBackgroundSettings(followNodeBackground = false, useGradientBackground = true)
        assertTrue(hasActiveChatRichBackground(localGradient, NodeBackground(), isLandscape = false, supportsWallpaper = true))
        assertFalse(hasActiveChatRichBackground(localGradient, NodeBackground(), isLandscape = false, supportsWallpaper = false))

        val localImage = ChatBackgroundSettings(followNodeBackground = false, activeBackground = "/tmp/bg.jpg")
        assertTrue(hasActiveChatRichBackground(localImage, NodeBackground(), isLandscape = false, supportsWallpaper = true))
        assertFalse(hasActiveChatRichBackground(localImage, NodeBackground(), isLandscape = false, supportsWallpaper = false))

        val followNode = ChatBackgroundSettings(followNodeBackground = true)
        val nodeSolid = NodeBackground(mode = NodeBackground.MODE_SOLID, solidColor = "#112233")
        assertFalse(hasActiveChatRichBackground(followNode, nodeSolid, isLandscape = false, supportsWallpaper = true))

        val nodeGradient = NodeBackground(mode = NodeBackground.MODE_GRADIENT)
        assertTrue(hasActiveChatRichBackground(followNode, nodeGradient, isLandscape = false, supportsWallpaper = true))
        assertFalse(hasActiveChatRichBackground(followNode, nodeGradient, isLandscape = false, supportsWallpaper = false))

        val nodeImage = NodeBackground(mode = NodeBackground.MODE_IMAGE, portraitPath = "/tmp/portrait.jpg")
        assertTrue(hasActiveChatRichBackground(followNode, nodeImage, isLandscape = false, supportsWallpaper = true))
        assertTrue(hasActiveChatRichBackground(followNode, nodeImage, isLandscape = true, supportsWallpaper = true))
        assertFalse(hasActiveChatRichBackground(followNode, nodeImage, isLandscape = false, supportsWallpaper = false))

        val nodeEmptyImage = NodeBackground(mode = NodeBackground.MODE_IMAGE, portraitPath = " ", landscapePath = "")
        assertFalse(hasActiveChatRichBackground(followNode, nodeEmptyImage, isLandscape = false, supportsWallpaper = true))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun t7_chatBackgroundSwitchesOriginalToNeumorphismAndRestoresWallpaperCanvas() {
        val savedSettings = ChatBackgroundSettings(
            followNodeBackground = false,
            useGradientBackground = true,
            activeBackground = "/tmp/saved_wallpaper.png",
        )
        var activeStyleId by mutableStateOf(MioOriginalPackId)
        var observedSupportsWallpaper: Boolean? = null
        var observedPageCanvasColor: Color = Color.Unspecified

        compose.setContent {
            ProvideMioStyleHost(
                themeSettings = ThemeSettings(colorMode = ColorMode.Light),
                effectSettings = EffectSettings(styleKitId = activeStyleId),
                isDark = false,
            ) {
                val engine = LocalSurfaceEngine.current
                observedSupportsWallpaper = engine.supportsWallpaper
                observedPageCanvasColor = engine.pageCanvasColor()
                ChatBackground(
                    settings = savedSettings,
                    hazeState = rememberHazeState(),
                    modifier = Modifier.size(120.dp).testTag("t7_chat_bg"),
                )
            }
        }
        compose.waitForIdle()

        assertEquals(true, observedSupportsWallpaper)
        val originalPixels = compose.onNodeWithTag("t7_chat_bg").captureToImage().toPixelMap()
        val originalCenter = originalPixels[originalPixels.width / 2, originalPixels.height / 2]
        val originalCorner = originalPixels[4, 4]
        val originalHasGradientVariance = abs(originalCenter.red - originalCorner.red) > 0.01f ||
            abs(originalCenter.green - originalCorner.green) > 0.01f ||
            abs(originalCenter.blue - originalCorner.blue) > 0.01f
        assertTrue(
            "MioOriginalPack with useGradientBackground=true must paint gradient canvas (center=$originalCenter, corner=$originalCorner)",
            originalHasGradientVariance,
        )

        // 切至无 Wallpaper 能力的纯新拟态：屏蔽壁纸与渐变，整屏严格渲染纯新拟态专属母板纯色，同时保留已存壁纸配置
        compose.runOnIdle { activeStyleId = NeumorphismPackId }
        compose.waitForIdle()
        assertEquals(false, observedSupportsWallpaper)
        val neuCanvas = observedPageCanvasColor
        val neuPixels = compose.onNodeWithTag("t7_chat_bg").captureToImage().toPixelMap()
        val neuSamples = listOf(
            neuPixels[4, 4],
            neuPixels[neuPixels.width / 2, neuPixels.height / 2],
            neuPixels[neuPixels.width - 5, neuPixels.height - 5],
        )
        for (sample in neuSamples) {
            assertEquals("Neumorphism ChatBackground must paint solid pageCanvasColor (red)", neuCanvas.red, sample.red, 0.02f)
            assertEquals("Neumorphism ChatBackground must paint solid pageCanvasColor (green)", neuCanvas.green, sample.green, 0.02f)
            assertEquals("Neumorphism ChatBackground must paint solid pageCanvasColor (blue)", neuCanvas.blue, sample.blue, 0.02f)
        }
        assertEquals("/tmp/saved_wallpaper.png", savedSettings.activeBackground)
        assertTrue(savedSettings.useGradientBackground)

        // 切回支持 Wallpaper 的 Mio 原风：渐变壁纸画布完整恢复
        compose.runOnIdle { activeStyleId = MioOriginalPackId }
        compose.waitForIdle()
        assertEquals(true, observedSupportsWallpaper)
        val restoredPixels = compose.onNodeWithTag("t7_chat_bg").captureToImage().toPixelMap()
        val restoredCenter = restoredPixels[restoredPixels.width / 2, restoredPixels.height / 2]
        val restoredCorner = restoredPixels[4, 4]
        assertEquals("Restored center pixel must match original wallpaper (red)", originalCenter.red, restoredCenter.red, 0.02f)
        assertEquals("Restored center pixel must match original wallpaper (green)", originalCenter.green, restoredCenter.green, 0.02f)
        assertEquals("Restored center pixel must match original wallpaper (blue)", originalCenter.blue, restoredCenter.blue, 0.02f)
        assertEquals("Restored corner pixel must match original wallpaper (red)", originalCorner.red, restoredCorner.red, 0.02f)
    }
}
