package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Vertices
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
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
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NinePatchShadowTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setUp() {
        clearNinePatchShadowCacheForTest()
    }

    @After
    fun tearDown() {
        clearNinePatchShadowCacheForTest()
    }

    @Test
    fun supportsNinePatchShadowMatchesRoundedAndRectangleAndFallsBackForSquircle() {
        assertTrue(RectangleShape.supportsNinePatchShadow())
        assertTrue(CircleShape.supportsNinePatchShadow())
        assertTrue(RoundedCornerShape(18.dp, 18.dp, 18.dp, 11.dp).supportsNinePatchShadow())
        assertFalse(ContinuousRoundedCornerShape(16.dp).supportsNinePatchShadow())
    }

    @Test
    fun outerAndInnerBakedBitmapsProduceExpectedGaussianAlphaProfilesWithoutHaloClipping() {
        val outer = bakeNinePatchShadow(
            kind = ShadowPatchKind.Outer,
            radiusPx = 40f,
            tlPx = 36f,
            trPx = 36f,
            brPx = 36f,
            blPx = 22f,
        )
        val outerBmp = outer.image.asAndroidBitmap()
        val outerCornerAlpha = (outerBmp.getPixel(0, 0) ushr 24) and 0xFF
        val outerTopEdgeAlpha = (outerBmp.getPixel(outer.bmpW / 2, 0) ushr 24) and 0xFF
        val outerCenterAlpha = (outerBmp.getPixel(outer.bmpW / 2, outer.bmpH / 2) ushr 24) and 0xFF
        assertTrue("Outer shadow far corner must be transparent, got $outerCornerAlpha", outerCornerAlpha <= 2)
        assertTrue("Outer shadow top edge must not clip 3-sigma halo, got $outerTopEdgeAlpha", outerTopEdgeAlpha <= 2)
        assertTrue("Outer shadow center must be nearly opaque, got $outerCenterAlpha", outerCenterAlpha >= 245)

        val inner = bakeNinePatchShadow(
            kind = ShadowPatchKind.Inner,
            radiusPx = 24f,
            tlPx = 36f,
            trPx = 36f,
            brPx = 36f,
            blPx = 36f,
        )
        val innerBmp = inner.image.asAndroidBitmap()
        val innerCornerAlpha = (innerBmp.getPixel(0, 0) ushr 24) and 0xFF
        val innerCenterAlpha = (innerBmp.getPixel(inner.bmpW / 2, inner.bmpH / 2) ushr 24) and 0xFF
        assertTrue("Inner shadow exterior must be nearly opaque, got $innerCornerAlpha", innerCornerAlpha >= 245)
        assertTrue("Inner shadow center must be nearly transparent, got $innerCenterAlpha", innerCenterAlpha <= 10)
    }

    @Test
    fun growingStreamingBubbleNodeAcrossHeightsBakesSingleTextureSharedByLightAndDarkLayers() {
        val shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomEnd = 18.dp, bottomStart = 11.dp)
        val dualLayers = listOf(
            SurfaceShadowLayer(offsetX = (-7).dp, offsetY = (-7).dp, radius = 15.dp, color = Color.White.copy(alpha = 0.7f)),
            SurfaceShadowLayer(offsetX = 7.dp, offsetY = 7.dp, radius = 15.dp, color = Color.Black.copy(alpha = 0.25f)),
        )
        var bubbleHeight by mutableStateOf(80.dp)

        compose.setContent {
            Box(
                modifier = Modifier
                    .testTag("streaming-bubble")
                    .size(width = 300.dp, height = bubbleHeight)
                    .ninePatchOuterShadows(
                        layers = dualLayers,
                        shape = shape,
                        openTop = false,
                        openBottom = false,
                        seamClipExtend = 64.dp,
                    ),
            )
        }
        compose.waitForIdle()
        compose.onNodeWithTag("streaming-bubble").assertIsDisplayed()
        compose.onRoot().captureToImage()
        assertEquals(
            "Light and dark outer shadow layers with identical geometry must share ONE baked texture",
            1,
            ninePatchShadowBakeCountForTest(),
        )

        // Grow bubble height repeatedly through real NinePatchShadowNode.draw() passes
        for (h in listOf(160.dp, 320.dp, 640.dp, 1200.dp)) {
            compose.runOnIdle { bubbleHeight = h }
            compose.waitForIdle()
            compose.onRoot().captureToImage()
        }
        assertEquals(
            "Growing bubble height through real Compose layout/draw must not rebake texture",
            1,
            ninePatchShadowBakeCountForTest(),
        )
        assertEquals(1, ninePatchShadowCacheSizeForTest())
    }

    @Test
    fun ninePatchShadowNodeDrawsOpenSeamsInnerSpreadAndUpdatesParamsCleanly() {
        var openTop by mutableStateOf(true)
        var openBottom by mutableStateOf(false)
        var outerLayers by mutableStateOf(
            listOf(
                SurfaceShadowLayer(offsetX = 0.dp, offsetY = 4.dp, radius = 12.dp, spread = 2.dp, color = Color.Black.copy(alpha = 0.2f)),
            ),
        )
        var innerLayers by mutableStateOf(
            listOf(
                SurfaceShadowLayer(offsetX = 2.dp, offsetY = 2.dp, radius = 8.dp, spread = 1.dp, color = Color.Black.copy(alpha = 0.18f)),
                SurfaceShadowLayer(offsetX = (-2).dp, offsetY = (-2).dp, radius = 8.dp, color = Color.White.copy(alpha = 0.5f)),
            ),
        )
        var shape by mutableStateOf<androidx.compose.ui.graphics.Shape>(
            RoundedCornerShape(topStart = 0.dp, topEnd = 0.dp, bottomEnd = 16.dp, bottomStart = 16.dp),
        )

        compose.setContent {
            val style = SurfaceStyle(
                fill = SurfaceFill.Solid(Color(0xFFEEEEEE)),
                outerShadows = outerLayers,
                innerShadows = innerLayers,
            )
            Box(
                modifier = Modifier
                    .testTag("seam-card")
                    .size(width = 240.dp, height = 120.dp)
                    .surface(
                        style = style,
                        shape = shape,
                        hazeState = null,
                        openTop = openTop,
                        openBottom = openBottom,
                    ),
            )
        }
        compose.waitForIdle()
        compose.onNodeWithTag("seam-card").assertIsDisplayed()
        compose.onRoot().captureToImage()
        assertEquals(
            "Initial outer + 2 inner layers (distinct spread=1dp vs 0dp radii) must bake 3 textures",
            3,
            ninePatchShadowBakeCountForTest(),
        )

        // Exercise NinePatchShadowElement.update() / NinePatchShadowNode.updateParams() across seam, shape, and layer updates
        compose.runOnIdle {
            openTop = false
            openBottom = true
            shape = RectangleShape
            outerLayers = listOf(
                SurfaceShadowLayer(offsetX = 0.dp, offsetY = 6.dp, radius = 16.dp, color = Color.Black.copy(alpha = 0.3f)),
            )
            innerLayers = listOf(
                SurfaceShadowLayer(offsetX = 4.dp, offsetY = 4.dp, radius = 10.dp, spread = 140.dp, color = Color.Black.copy(alpha = 0.25f)),
            )
        }
        compose.waitForIdle()
        compose.onNodeWithTag("seam-card").assertIsDisplayed()
        compose.onRoot().captureToImage()
        assertEquals(
            "Updated outer radius/shape must bake 1 new outer entry while huge-spread inner uses solid fill fallback",
            4,
            ninePatchShadowBakeCountForTest(),
        )
    }

    @Test
    fun innerShadowSkipsCenterPatchAndHandlesCompactAndTinySizesCleanly() {
        val baked = bakeNinePatchShadow(
            kind = ShadowPatchKind.Inner,
            radiusPx = 27f,
            tlPx = 45f,
            trPx = 45f,
            brPx = 45f,
            blPx = 45f,
        )
        val filter = ColorFilter.tint(Color.Black.copy(alpha = 0.3f))
        val scope = CanvasDrawScope()

        // Large box: 8 perimeter cells drawn (center cell skipped!)
        val largeCanvas = RecordingImageCanvas()
        scope.draw(Density(3f), LayoutDirection.Ltr, largeCanvas, Size(800f, 600f)) {
            drawNinePatchShadow(baked, 12f, 12f, 800f, 600f, filter, skipCenter = true)
        }
        assertEquals("Large inner shadow must draw exactly 8 perimeter cells", 8, largeCanvas.drawImageRectCalls)
        assertTrue(largeCanvas.allPositiveSizes)

        // Compact box (smaller than leftInner + rightInner, topInner + bottomInner): 4 corner cells, zero crash
        val compactCanvas = RecordingImageCanvas()
        scope.draw(Density(3f), LayoutDirection.Ltr, compactCanvas, Size(60f, 40f)) {
            drawNinePatchShadow(baked, 4f, 4f, 60f, 40f, filter, skipCenter = true)
        }
        assertTrue("Compact box must draw without negative rects", compactCanvas.allPositiveSizes)
        assertEquals("Compact box omits middle row/col -> 4 corner cells", 4, compactCanvas.drawImageRectCalls)
    }

    @Test
    fun cacheRemainsStrictlyBoundedByEntryCountAndByteBudget() {
        for (i in 1..(MaxCachedNinePatchShadows + 20)) {
            val r = i.toFloat()
            getOrBakeNinePatchShadowForTest(ShadowPatchKind.Outer, 20f, r, r, r, r)
        }
        assertTrue(
            "Shadow 9-patch LRU cache must stay <= $MaxCachedNinePatchShadows, got ${ninePatchShadowCacheSizeForTest()}",
            ninePatchShadowCacheSizeForTest() <= MaxCachedNinePatchShadows,
        )
        assertTrue(
            "Shadow 9-patch LRU cache bytes must stay <= $MaxCachedNinePatchShadowBytes, got ${ninePatchShadowCachedBytesForTest()}",
            ninePatchShadowCachedBytesForTest() <= MaxCachedNinePatchShadowBytes,
        )

        // Force near-max-size bitmaps (512x512x4 = 1MB each) to verify byte budget evicts well before 48 entries
        clearNinePatchShadowCacheForTest()
        for (i in 1..20) {
            val corner = 180f + i * 2f
            getOrBakeNinePatchShadowForTest(ShadowPatchKind.Outer, 80f, corner, corner, corner, corner)
        }
        assertTrue(
            "Large textures must be evicted to stay <= $MaxCachedNinePatchShadowBytes bytes, got ${ninePatchShadowCachedBytesForTest()}",
            ninePatchShadowCachedBytesForTest() <= MaxCachedNinePatchShadowBytes,
        )
        assertTrue(
            "Byte budget must evict large textures before hitting count cap",
            ninePatchShadowCacheSizeForTest() < 20,
        )
    }

    @Test
    fun cornerRadiiResolveRespectsRtlAndClampsOversizedRadii() {
        val density = Density(1f)
        val shape = RoundedCornerShape(topStart = 20.dp, topEnd = 10.dp, bottomEnd = 6.dp, bottomStart = 4.dp)
        val ltr = FloatArray(4)
        val rtl = FloatArray(4)
        resolveClampedCornerRadii(shape, Size(200f, 200f), LayoutDirection.Ltr, density, ltr)
        resolveClampedCornerRadii(shape, Size(200f, 200f), LayoutDirection.Rtl, density, rtl)
        assertEquals(20f, ltr[0], 0.01f)
        assertEquals(10f, ltr[1], 0.01f)
        assertEquals(6f, ltr[2], 0.01f)
        assertEquals(4f, ltr[3], 0.01f)
        assertEquals(10f, rtl[0], 0.01f)
        assertEquals(20f, rtl[1], 0.01f)
        assertEquals(4f, rtl[2], 0.01f)
        assertEquals(6f, rtl[3], 0.01f)

        // Clamping when radii exceed tiny box dimensions
        val clamped = FloatArray(4)
        resolveClampedCornerRadii(RoundedCornerShape(100.dp), Size(30f, 20f), LayoutDirection.Ltr, density, clamped)
        assertTrue(clamped[0] + clamped[3] <= 20.01f)
        assertTrue(clamped[0] + clamped[1] <= 30.01f)
    }

    private class RecordingImageCanvas : Canvas {
        var drawImageRectCalls = 0
        var allPositiveSizes = true
        override fun save() = Unit
        override fun restore() = Unit
        override fun saveLayer(bounds: Rect, paint: Paint) = Unit
        override fun translate(dx: Float, dy: Float) = Unit
        override fun scale(sx: Float, sy: Float) = Unit
        override fun rotate(degrees: Float) = Unit
        override fun skew(sx: Float, sy: Float) = Unit
        override fun concat(matrix: Matrix) = Unit
        override fun clipRect(left: Float, top: Float, right: Float, bottom: Float, clipOp: ClipOp) = Unit
        override fun clipPath(path: Path, clipOp: ClipOp) = Unit
        override fun drawLine(p1: Offset, p2: Offset, paint: Paint) = Unit
        override fun drawRect(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) = Unit
        override fun drawRoundRect(left: Float, top: Float, right: Float, bottom: Float, radiusX: Float, radiusY: Float, paint: Paint) = Unit
        override fun drawOval(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) = Unit
        override fun drawCircle(center: Offset, radius: Float, paint: Paint) = Unit
        override fun drawArc(left: Float, top: Float, right: Float, bottom: Float, startAngle: Float, sweepAngle: Float, useCenter: Boolean, paint: Paint) = Unit
        override fun drawPath(path: Path, paint: Paint) = Unit
        override fun drawImage(image: ImageBitmap, topLeftOffset: Offset, paint: Paint) = Unit
        override fun drawImageRect(
            image: ImageBitmap,
            srcOffset: IntOffset,
            srcSize: IntSize,
            dstOffset: IntOffset,
            dstSize: IntSize,
            paint: Paint,
        ) {
            drawImageRectCalls++
            if (srcSize.width <= 0 || srcSize.height <= 0 || dstSize.width <= 0 || dstSize.height <= 0) {
                allPositiveSizes = false
            }
        }
        override fun drawPoints(pointMode: PointMode, points: List<Offset>, paint: Paint) = Unit
        override fun drawRawPoints(pointMode: PointMode, points: FloatArray, paint: Paint) = Unit
        override fun drawVertices(vertices: Vertices, blendMode: androidx.compose.ui.graphics.BlendMode, paint: Paint) = Unit
        override fun enableZ() = Unit
        override fun disableZ() = Unit
    }
}
