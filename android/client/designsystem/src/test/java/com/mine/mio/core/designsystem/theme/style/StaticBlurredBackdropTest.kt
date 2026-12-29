package com.mine.mio.core.designsystem.theme.style

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.StyleTuningValue
import dev.chrisbanes.haze.rememberHazeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StaticBlurredBackdropTest {
    private val bootstrap = DesignSystemFakeBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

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
    fun glassSurfaceUsesStaticPassthroughTintAndMarksInsideGlass() {
        val backdrop = StaticBlurredBackdropState().apply {
            updateBounds(Offset.Zero, IntSize(1080, 2400))
            setPassthroughTint()
        }
        var insideGlass = false
        compose.setContent {
            MioTheme(styleKit = DesignSystemTestFixtures.fakeFloatingPack) {
                val engine = LocalSurfaceEngine.current
                val haze = rememberHazeState()
                val glassStyle = engine.surface(SurfaceSlot.AssistantBubble, haze)
                CompositionLocalProvider(LocalStaticBlurredBackdrop provides backdrop) {
                    GlassSurface(
                        style = glassStyle,
                        shape = RoundedCornerShape(16.dp),
                        hazeState = haze,
                        isolateBackdropLayer = true,
                    ) {
                        insideGlass = LocalInsideGlassSurface.current
                        Box(Modifier.fillMaxWidth().height(120.dp))
                    }
                }
            }
        }
        compose.waitForIdle()
        assertTrue("Static pre-blurred glass must still mark LocalInsideGlassSurface=true", insideGlass)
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
        compose.setContent {
            MioTheme(styleKit = DesignSystemTestFixtures.fakeFloatingPack) {
                val engine = LocalSurfaceEngine.current
                val haze = rememberHazeState()
                val glassStyle = engine.surface(SurfaceSlot.AssistantBubble, haze)
                CompositionLocalProvider(
                    LocalStaticBlurredBackdrop provides backdrop,
                    LocalStaticBackdropDrawObserver provides { backdropDrawCount++ },
                ) {
                    Box(Modifier.graphicsLayer { translationY = scrollY.toFloat() }) {
                        GlassSurface(
                            style = glassStyle,
                            shape = RoundedCornerShape(16.dp),
                            hazeState = haze,
                            isolateBackdropLayer = true,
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
    fun flatGlassSurfaceRendersPreBlurredPixelsWithoutExtraLayerOverhead() {
        val baked = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply {
            eraseColor(AndroidColor.rgb(20, 90, 240))
        }.asImageBitmap()
        val backdrop = StaticBlurredBackdropState().apply {
            updateBounds(Offset.Zero, IntSize(400, 400))
            setPreBlurredImage(baked)
        }
        var insideGlass = false
        compose.setContent {
            MioTheme(
                styleKit = DesignSystemTestFixtures.fakeFloatingPack,
                tuning = mapOf("surface_opacity" to StyleTuningValue.FloatVal(0.45f)),
            ) {
                val engine = LocalSurfaceEngine.current
                val haze = rememberHazeState()
                val style = engine.surface(SurfaceSlot.Pill, haze)
                CompositionLocalProvider(LocalStaticBlurredBackdrop provides backdrop) {
                    GlassSurface(
                        style = style,
                        shape = RoundedCornerShape(16.dp),
                        hazeState = haze,
                        isolateBackdropLayer = false,
                        modifier = Modifier.size(64.dp, 32.dp).testTag("compact-glass"),
                    ) {
                        insideGlass = LocalInsideGlassSurface.current
                        Text("Pill")
                    }
                }
            }
        }
        compose.waitForIdle()
        assertTrue("GlassSurface must set LocalInsideGlassSurface=true", insideGlass)
        val bmp = compose.onNodeWithTag("compact-glass").captureToImage().asAndroidBitmap()
        val center = bmp.getPixel(bmp.width / 2, bmp.height / 2)
        assertTrue(
            "Flat GlassSurface must bleed blue pre-blurred wallpaper (pixel=0x${Integer.toHexString(center)})",
            AndroidColor.blue(center) > AndroidColor.red(center) + 30,
        )
    }

    @Test
    fun seamlessOpenEdgeGlassSlicesAlignContinuousBackdropWithoutHorizontalSeam() {
        val baked = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply {
            eraseColor(AndroidColor.rgb(30, 110, 230))
        }.asImageBitmap()
        val backdrop = StaticBlurredBackdropState().apply {
            updateBounds(Offset.Zero, IntSize(400, 400))
            setPreBlurredImage(baked)
        }
        compose.setContent {
            MioTheme(
                styleKit = DesignSystemTestFixtures.fakeFloatingPack,
                tuning = mapOf("surface_opacity" to StyleTuningValue.FloatVal(0.45f)),
            ) {
                val engine = LocalSurfaceEngine.current
                val haze = rememberHazeState()
                val style = engine.surface(SurfaceSlot.AssistantBubble, haze)
                CompositionLocalProvider(LocalStaticBlurredBackdrop provides backdrop) {
                    Column(Modifier.size(200.dp, 120.dp).testTag("seamless-stack")) {
                        GlassSurface(
                            style = style,
                            shape = RoundedCornerShape(topStart = 6.dp, topEnd = 20.dp, bottomEnd = 0.dp, bottomStart = 0.dp),
                            hazeState = haze,
                            openTop = false,
                            openBottom = true,
                            isolateBackdropLayer = true,
                            modifier = Modifier.fillMaxWidth().height(60.dp),
                        ) {}
                        GlassSurface(
                            style = style,
                            shape = RoundedCornerShape(topStart = 0.dp, topEnd = 0.dp, bottomEnd = 20.dp, bottomStart = 20.dp),
                            hazeState = haze,
                            openTop = true,
                            openBottom = false,
                            isolateBackdropLayer = true,
                            modifier = Modifier.fillMaxWidth().height(60.dp),
                        ) {}
                    }
                }
            }
        }
        compose.waitForIdle()
        val bmp = compose.onNodeWithTag("seamless-stack").captureToImage().asAndroidBitmap()
        val seamY = bmp.height / 2
        val midX = bmp.width / 2
        val above = bmp.getPixel(midX, seamY - 4)
        val atSeam = bmp.getPixel(midX, seamY)
        val below = bmp.getPixel(midX, seamY + 4)
        assertTrue(
            "Seam pixel must match adjacent interior pixels without border/shadow line (above=0x${Integer.toHexString(above)}, seam=0x${Integer.toHexString(atSeam)}, below=0x${Integer.toHexString(below)})",
            kotlin.math.abs(AndroidColor.blue(atSeam) - AndroidColor.blue(above)) <= 4 &&
                kotlin.math.abs(AndroidColor.blue(atSeam) - AndroidColor.blue(below)) <= 4,
        )
    }
}
