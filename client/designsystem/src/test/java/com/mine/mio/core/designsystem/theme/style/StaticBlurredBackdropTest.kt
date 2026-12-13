package com.mine.mio.core.designsystem.theme.style

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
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
                        viewportBounds = { Rect(0f, 0f, 1080f, 2400f) },
                    ) {
                        insideGlass = LocalInsideGlassSurface.current
                        Box(Modifier.fillMaxWidth().height(12_000.dp))
                    }
                }
            }
        }
        compose.waitForIdle()
        assertTrue("Static pre-blurred glass must still mark LocalInsideGlassSurface=true", insideGlass)
    }
}
