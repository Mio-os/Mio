package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.SurfacePackRecipes
import dev.chrisbanes.haze.rememberHazeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ViewportClampedGlassTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun shortBubbleUsesExactFullHeightWithoutClamping() {
        val slice = computeClampedGlassSlice(
            bubbleHeightPx = 1200,
            viewportTopPx = 0f,
            viewportBottomPx = 2200f,
            bubbleTopInWindowPx = 300f,
        )
        assertEquals(0..1200, slice)
    }

    @Test
    fun giantBubbleClampsBlurBandToViewportPlusOverscanAtTopMidAndBottom() {
        val bubbleH = 30_000
        val vpTop = 100f
        val vpBottom = 2300f // 2200px viewport
        val maxAllowedHeight = (vpBottom - vpTop).toInt() + GlassClampOverscanPx * 2 + GlassClampBucketPx * 2

        val topSlice = computeClampedGlassSlice(bubbleH, vpTop, vpBottom, bubbleTopInWindowPx = 200f)
        assertEquals(0, topSlice.first)
        assertTrue("top slice height=${topSlice.last - topSlice.first} should stay <= $maxAllowedHeight",
            topSlice.last - topSlice.first <= maxAllowedHeight)
        assertTrue(topSlice.last >= 2100 + GlassClampOverscanPx)

        val midSlice = computeClampedGlassSlice(bubbleH, vpTop, vpBottom, bubbleTopInWindowPx = -12_000f)
        assertTrue(midSlice.first in 11_000..12_100)
        assertTrue("mid slice height=${midSlice.last - midSlice.first} should stay <= $maxAllowedHeight",
            midSlice.last - midSlice.first <= maxAllowedHeight)
        assertTrue(midSlice.first <= 12_100 - GlassClampOverscanPx)
        assertTrue(midSlice.last >= 14_300 + GlassClampOverscanPx)

        val bottomSlice = computeClampedGlassSlice(bubbleH, vpTop, vpBottom, bubbleTopInWindowPx = -27_800f)
        assertEquals(bubbleH, bottomSlice.last)
        assertTrue("bottom slice height=${bottomSlice.last - bottomSlice.first} should stay <= $maxAllowedHeight",
            bottomSlice.last - bottomSlice.first <= maxAllowedHeight)
    }

    @Test
    fun hysteresisReusesPreviousSliceAcrossSmallScrolls() {
        val bubbleH = 30_000
        val first = computeClampedGlassSlice(bubbleH, 0f, 2000f, bubbleTopInWindowPx = -10_000f)
        // Scroll by 40px (well inside overscan - hysteresis margin)
        val smallMove = computeClampedGlassSlice(
            bubbleHeightPx = bubbleH,
            viewportTopPx = 0f,
            viewportBottomPx = 2000f,
            bubbleTopInWindowPx = -10_040f,
            previous = first,
        )
        assertEquals("small scroll should reuse previous slice to avoid blur layer reallocation", first, smallMove)

        // Scroll by 600px (breaks hysteresis band)
        val largeMove = computeClampedGlassSlice(
            bubbleHeightPx = bubbleH,
            viewportTopPx = 0f,
            viewportBottomPx = 2000f,
            bubbleTopInWindowPx = -10_600f,
            previous = first,
        )
        assertTrue("large scroll must advance blur slice", largeMove.first > first.first && largeMove.last > first.last)
    }

    @Test
    fun offscreenBubbleBeyondOverscanProducesEmptySlice() {
        val belowViewport = computeClampedGlassSlice(30_000, 0f, 2000f, bubbleTopInWindowPx = 3000f)
        assertEquals(0..0, belowViewport)

        val aboveViewport = computeClampedGlassSlice(30_000, 0f, 2000f, bubbleTopInWindowPx = -31_000f)
        assertEquals(0..0, aboveViewport)
    }

    @Test
    fun viewportClampedGlassSurfaceProvidesInsideGlassAndRendersTallContent() {
        val engine = SurfaceEngine(SurfacePackRecipes.Glass)
        var insideGlassObserved = false
        compose.setContent {
            MioTheme {
                val haze = rememberHazeState()
                val style = engine.surface(SurfaceSlot.AssistantBubble, haze)
                ViewportClampedGlassSurface(
                    style = style,
                    shape = RoundedCornerShape(16.dp),
                    hazeState = haze,
                    viewportBounds = { Rect(0f, 0f, 1080f, 1600f) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    val inside = LocalInsideGlassSurface.current
                    SideEffect { insideGlassObserved = inside }
                    Box(Modifier.fillMaxWidth().height(6000.dp)) {
                        Text("Giant Glass Bubble Top")
                    }
                }
            }
        }
        compose.waitForIdle()
        assertTrue("ViewportClampedGlassSurface must set LocalInsideGlassSurface = true", insideGlassObserved)
        compose.onNodeWithText("Giant Glass Bubble Top").assertExists()
    }

    @Test
    fun giantBubbleExceedingCompose262kConstraintsCeilingDoesNotCrash() {
        val engine = SurfaceEngine(SurfacePackRecipes.Glass)
        compose.setContent {
            MioTheme {
                val haze = rememberHazeState()
                val style = engine.surface(SurfaceSlot.AssistantBubble, haze)
                ViewportClampedGlassSurface(
                    style = style,
                    shape = RoundedCornerShape(16.dp),
                    hazeState = haze,
                    viewportBounds = { Rect(0f, 0f, 1080f, 1600f) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    // Emit a 400,000px child (> Compose Constraints max 262,143px) to verify
                    // ViewportClampedGlassSurface never passes bubbleHeight into Constraints.fixed.
                    Layout(content = { Text("Above 262k Ceiling") }) { measurables, constraints ->
                        val p = measurables.first().measure(constraints)
                        layout(constraints.maxWidth.coerceAtLeast(p.width), 400_000) {
                            p.placeRelative(0, 0)
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Above 262k Ceiling").assertExists()
    }
}
