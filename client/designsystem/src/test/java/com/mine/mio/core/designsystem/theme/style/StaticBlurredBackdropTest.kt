package com.mine.mio.core.designsystem.theme.style

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.SurfaceBaseKind
import com.mine.mio.core.model.SurfacePackRecipe
import com.mine.mio.core.model.SurfacePackRecipes
import dev.chrisbanes.haze.rememberHazeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StaticBlurredBackdropTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun bakeStaticBlurredWallpaperProducesQuarterScaleSmoothedBitmap() {
        val src = Bitmap.createBitmap(120, 240, Bitmap.Config.ARGB_8888).apply {
            for (y in 0 until height) {
                for (x in 0 until width) {
                    setPixel(x, y, if (x < width / 2) AndroidColor.RED else AndroidColor.BLUE)
                }
            }
        }
        val baked = bakeStaticBlurredWallpaper(
            sourceBitmap = src,
            viewportWidthPx = 400,
            viewportHeightPx = 800,
            baseColor = Color(0xFF101216),
            imageOpacity = 1f,
            blurRadiusPx = 48f,
        )
        assertNotNull(baked)
        assertEquals(100, baked!!.width)
        assertEquals(200, baked.height)

        // 中缝像素经 3 遍盒式模糊后应被红蓝混合（R 与 B 均大于单纯一侧底色）。
        val midBuf = IntArray(1)
        baked.readPixels(midBuf, startX = 50, startY = 100, width = 1, height = 1)
        val mid = midBuf[0]
        val r = (mid ushr 16) and 0xFF
        val b = mid and 0xFF
        assertTrue("Expected red channel blended at seam, got r=$r b=$b", r > 40)
        assertTrue("Expected blue channel blended at seam, got r=$r b=$b", b > 40)
    }

    @Test
    fun viewportClampedGlassUsesStaticBackdropWithoutDynamicHazeOrConstraintsOverflow() {
        val backdrop = StaticBlurredBackdropState().apply {
            updateBounds(Offset.Zero, IntSize(1080, 2400))
            setPassthroughTint()
        }
        var insideGlass = false
        var viewportCalls = 0
        val engine = SurfaceEngine(SurfacePackRecipes.Glass)
        compose.setContent {
            MioTheme {
                val haze = rememberHazeState()
                val glassStyle = engine.surface(SurfaceSlot.AssistantBubble, haze)
                CompositionLocalProvider(LocalStaticBlurredBackdrop provides backdrop) {
                    ViewportClampedGlassSurface(
                        style = glassStyle,
                        shape = RoundedCornerShape(16.dp),
                        hazeState = haze,
                        viewportBounds = {
                            viewportCalls++
                            Rect(0f, 0f, 1080f, 2400f)
                        },
                    ) {
                        insideGlass = LocalInsideGlassSurface.current
                        Box(Modifier.fillMaxWidth().height(12_000.dp))
                    }
                }
            }
        }
        compose.waitForIdle()
        assertTrue("Static pre-blurred glass must still mark LocalInsideGlassSurface=true", insideGlass)
        assertEquals("PassthroughTint must never invoke viewportBounds", 0, viewportCalls)
    }

    @Test
    fun preBlurredImageModeIsolatesScrollOffsetRedrawWithoutInvalidatingOuterLayer() {
        val baked = Bitmap.createBitmap(64, 128, Bitmap.Config.ARGB_8888).apply {
            eraseColor(AndroidColor.rgb(80, 120, 180))
        }.asImageBitmap()
        val backdrop = StaticBlurredBackdropState().apply {
            updateBounds(Offset.Zero, IntSize(1080, 2400))
            setPreBlurredImage(baked)
        }
        var scrollY by mutableIntStateOf(0)
        var outerRecomposeCount = 0
        var outerDrawCount = 0
        var backdropDrawCount = 0
        val engine = SurfaceEngine(SurfacePackRecipes.Glass)
        compose.setContent {
            MioTheme {
                val haze = rememberHazeState()
                val glassStyle = engine.surface(SurfaceSlot.AssistantBubble, haze)
                CompositionLocalProvider(
                    LocalStaticBlurredBackdrop provides backdrop,
                    LocalStaticBackdropDrawObserver provides { backdropDrawCount++ },
                ) {
                    Box(Modifier.graphicsLayer { translationY = scrollY.toFloat() }) {
                        ViewportClampedGlassSurface(
                            style = glassStyle,
                            shape = RoundedCornerShape(16.dp),
                            hazeState = haze,
                            viewportBounds = { Rect(0f, 0f, 1080f, 2400f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .graphicsLayer()
                                .drawWithContent {
                                    outerDrawCount++
                                    drawContent()
                                },
                        ) {
                            outerRecomposeCount++
                            Box(Modifier.fillMaxWidth().height(400.dp)) {
                                Text("PreBlurred Normal Content")
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureToImage()
        val initialRecompose = outerRecomposeCount
        val initialOuterDraws = outerDrawCount
        val initialBackdropDraws = backdropDrawCount
        assertTrue("Initial backdrop draw must run", initialBackdropDraws >= 1)
        assertTrue("Initial outer draw must run", initialOuterDraws >= 1)
        compose.onNodeWithText("PreBlurred Normal Content").assertExists()

        // Scrolling via layer translation shifts coordinates: isolated backdrop child redraws,
        // while outer layer draw count and composition count remain untouched.
        compose.runOnIdle { scrollY = -120 }
        compose.waitForIdle()
        compose.onRoot().captureToImage()
        compose.runOnIdle { scrollY = -360 }
        compose.waitForIdle()
        compose.onRoot().captureToImage()
        assertEquals("PreBlurredImage scroll must not recompose outer surface", initialRecompose, outerRecomposeCount)
        assertEquals("PreBlurredImage scroll must not invalidate outer layer draw", initialOuterDraws, outerDrawCount)
        assertTrue(
            "Isolated backdrop child must redraw on scroll (before=$initialBackdropDraws, after=$backdropDrawCount)",
            backdropDrawCount > initialBackdropDraws,
        )
    }

    @Test
    fun preBlurredGiantBubbleScrolledPast20kRendersNonTransparentBandWithAndWithoutBitmap() {
        val baked = Bitmap.createBitmap(64, 128, Bitmap.Config.ARGB_8888).apply {
            eraseColor(AndroidColor.rgb(40, 160, 220))
        }.asImageBitmap()
        val backdrop = StaticBlurredBackdropState().apply {
            updateBounds(Offset.Zero, IntSize(300, 400))
            setPreBlurredImage(baked)
        }
        var scrollY by mutableIntStateOf(0)
        val engine = SurfaceEngine(SurfacePackRecipes.Glass)
        compose.setContent {
            MioTheme {
                val haze = rememberHazeState()
                val glassStyle = engine.surface(SurfaceSlot.AssistantBubble, haze)
                CompositionLocalProvider(LocalStaticBlurredBackdrop provides backdrop) {
                    Box(Modifier.size(300.dp, 400.dp).background(Color.Black).testTag("giant-viewport")) {
                        // Unbounded height matches LazyColumn's Constraints.Infinity vertical measure for tall bubbles.
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .wrapContentHeight(align = Alignment.Top, unbounded = true)
                                .offset { IntOffset(0, scrollY) },
                        ) {
                            ViewportClampedGlassSurface(
                                style = glassStyle,
                                shape = RoundedCornerShape(16.dp),
                                hazeState = haze,
                                viewportBounds = { Rect(0f, 0f, 300f, 400f) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                // 24,000px giant bubble (> 16,384px SafeMaxBlurConstraintHeightPx).
                                Layout(content = { Text("PreBlurred Giant Top") }) { measurables, constraints ->
                                    val p = measurables.first().measure(constraints)
                                    layout(constraints.maxWidth.coerceAtLeast(p.width), 24_000) {
                                        p.placeRelative(0, 0)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        // First scroll completely off-screen (> 256px below viewport, forcing 0..0 slice) so the backdrop
        // collapses to 0x0; it must remain placed so scrolling back in restores the glass slice cleanly.
        compose.runOnIdle { scrollY = 1_000 }
        compose.waitForIdle()
        val offscreen = compose.onNodeWithTag("giant-viewport").captureToImage().asAndroidBitmap()
        assertEquals(
            "Off-screen giant bubble must draw nothing over the black viewport",
            AndroidColor.BLACK,
            offscreen.getPixel(offscreen.width / 2, offscreen.height / 2),
        )

        // Scroll back in past y = 20,000px (well beyond 16,384px single-layer cap) and verify visible pixels recover.
        compose.runOnIdle { scrollY = -20_500 }
        compose.waitForIdle()
        val withBmp = compose.onNodeWithTag("giant-viewport").captureToImage().asAndroidBitmap()
        val centerWithBmp = withBmp.getPixel(withBmp.width / 2, withBmp.height / 2)
        assertTrue(
            "Giant PreBlurredImage bubble re-entering past 20k px after off-screen must draw visible wallpaper+tint over black (pixel=0x${Integer.toHexString(centerWithBmp)})",
            centerWithBmp != AndroidColor.BLACK && AndroidColor.blue(centerWithBmp) > 40,
        )

        // Also verify bmp == null fallback still covers the visible slice past 20k px (no black hole).
        compose.runOnIdle { backdrop.setPreBlurredImage(null) }
        compose.waitForIdle()
        val withoutBmp = compose.onNodeWithTag("giant-viewport").captureToImage().asAndroidBitmap()
        val centerWithoutBmp = withoutBmp.getPixel(withoutBmp.width / 2, withoutBmp.height / 2)
        assertTrue(
            "Giant PreBlurredImage bubble with bmp==null fallback past 20k px must draw tint over black (pixel=0x${Integer.toHexString(centerWithoutBmp)})",
            centerWithoutBmp != AndroidColor.BLACK,
        )
    }

    @Test
    fun customGlassPackOpacityPropagatesThroughSurfaceFillGlassToStaticBackdrop() {
        val baked = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply {
            eraseColor(AndroidColor.rgb(0, 0, 255))
        }.asImageBitmap()
        val backdrop = StaticBlurredBackdropState().apply {
            updateBounds(Offset.Zero, IntSize(120, 120))
            setPreBlurredImage(baked)
        }
        val lowOpacityEngine = SurfaceEngine(
            SurfacePackRecipe(
                id = "custom-low",
                name = "低透",
                baseKind = SurfaceBaseKind.Glass,
                opacity = 0.48f,
                blurPx = 20f,
                grainOpacity = 0f,
                borderOpacity = 0.2f,
            ),
        )
        val highOpacityEngine = SurfaceEngine(
            SurfacePackRecipe(
                id = "custom-high",
                name = "高实",
                baseKind = SurfaceBaseKind.Glass,
                opacity = 0.92f,
                blurPx = 20f,
                grainOpacity = 0f,
                borderOpacity = 0.2f,
            ),
        )
        var useHigh by mutableIntStateOf(0)
        var lowAlpha = 0f
        var highAlpha = 0f
        compose.setContent {
            MioTheme(darkTheme = false) {
                val haze = rememberHazeState()
                CompositionLocalProvider(
                    LocalBackdrop provides Backdrop(haze),
                    LocalStaticBlurredBackdrop provides backdrop,
                ) {
                    val lowStyle = lowOpacityEngine.surface(SurfaceSlot.AssistantBubble)
                    val highStyle = highOpacityEngine.surface(SurfaceSlot.AssistantBubble)
                    lowAlpha = (lowStyle.fill as SurfaceFill.Glass).tintAlpha
                    highAlpha = (highStyle.fill as SurfaceFill.Glass).tintAlpha
                    Box(
                        Modifier
                            .size(80.dp)
                            .surface(if (useHigh == 1) highStyle else lowStyle, RoundedCornerShape(8.dp))
                            .testTag("custom-glass-box"),
                    )
                }
            }
        }
        compose.waitForIdle()
        assertEquals(0.48f, lowAlpha, 0.001f)
        assertEquals(0.92f, highAlpha, 0.001f)
        val lowBmp = compose.onNodeWithTag("custom-glass-box").captureToImage().asAndroidBitmap()
        val lowRed = AndroidColor.red(lowBmp.getPixel(lowBmp.width / 2, lowBmp.height / 2))

        compose.runOnIdle { useHigh = 1 }
        compose.waitForIdle()
        val highBmp = compose.onNodeWithTag("custom-glass-box").captureToImage().asAndroidBitmap()
        val highRed = AndroidColor.red(highBmp.getPixel(highBmp.width / 2, highBmp.height / 2))
        assertTrue(
            "Higher custom SurfacePackRecipe.opacity must produce stronger light tint over blue static backdrop (lowRed=$lowRed, highRed=$highRed)",
            highRed > lowRed + 40,
        )
    }

    @Test
    fun floatingSurfaceInPassthroughTintOccludesForegroundContentUnderneath() {
        val backdrop = StaticBlurredBackdropState().apply {
            updateBounds(Offset.Zero, IntSize(200, 200))
            setPassthroughTint(canvasColor = Color(0xFF101216), hasGradient = false)
        }
        val glassEngine = SurfaceEngine(SurfacePackRecipes.Glass, MioStyleKits.Floating)
        compose.setContent {
            MioTheme(darkTheme = true) {
                val haze = rememberHazeState()
                CompositionLocalProvider(
                    LocalBackdrop provides Backdrop(haze),
                    LocalStaticBlurredBackdrop provides backdrop,
                ) {
                    val pillStyle = glassEngine.surface(SurfaceSlot.Pill)
                    // Bright green foreground sibling underneath the floating glass pill (simulating MessageList text)
                    Box(Modifier.size(80.dp).background(Color(0xFF00FF00)).testTag("floating-host")) {
                        Box(Modifier.size(80.dp).surface(pillStyle, RoundedCornerShape(8.dp)))
                    }
                }
            }
        }
        compose.waitForIdle()
        val bmp = compose.onNodeWithTag("floating-host").captureToImage().asAndroidBitmap()
        val center = bmp.getPixel(bmp.width / 2, bmp.height / 2)
        val green = AndroidColor.green(center)
        val blue = AndroidColor.blue(center)
        assertTrue(
            "PassthroughTint floating surface must composite over baseColor and completely occlude bright green foreground underneath (green=$green, blue=$blue)",
            green < 60 && kotlin.math.abs(green - blue) < 25,
        )
    }
}
