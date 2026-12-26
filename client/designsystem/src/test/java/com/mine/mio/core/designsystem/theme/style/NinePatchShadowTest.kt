package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NinePatchShadowTest {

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
    fun outerAndInnerBakedBitmapsProduceExpectedGaussianAlphaProfiles() {
        val outer = bakeNinePatchShadow(
            kind = ShadowPatchKind.Outer,
            radiusPx = 24f,
            tlPx = 36f,
            trPx = 36f,
            brPx = 36f,
            blPx = 22f,
        )
        val outerBmp = outer.image.asAndroidBitmap()
        val outerCornerAlpha = (outerBmp.getPixel(0, 0) ushr 24) and 0xFF
        val outerCenterAlpha = (outerBmp.getPixel(outer.bmpW / 2, outer.bmpH / 2) ushr 24) and 0xFF
        assertTrue("Outer shadow far corner must be nearly transparent, got $outerCornerAlpha", outerCornerAlpha <= 5)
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
    fun growingStreamingBubbleAcross100HeightsBakesSingleTextureSharedByLightAndDarkLayers() {
        val density = Density(3f)
        val shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomEnd = 18.dp, bottomStart = 11.dp)
        val lightFilter = ColorFilter.tint(Color.White.copy(alpha = 0.7f))
        val darkFilter = ColorFilter.tint(Color.Black.copy(alpha = 0.25f))
        val radii = FloatArray(4)

        val canvas = RecordingImageCanvas()
        val scope = CanvasDrawScope()

        // Simulate 100 streaming frames where bubble height grows from 160px to 4120px
        for (step in 0 until 100) {
            val heightPx = 160f + step * 40f
            val size = Size(900f, heightPx)
            resolveClampedCornerRadii(shape, size, LayoutDirection.Ltr, density, radii)
            val radiusPx = with(density) { 15.dp.toPx() }
            scope.draw(density, LayoutDirection.Ltr, canvas, size) {
                // Light shadow (-7dp, -7dp) and dark shadow (+7dp, +7dp) share ONE cached texture!
                val bakedLight = bakeOrCacheViaDraw(ShadowPatchKind.Outer, radiusPx, radii)
                drawNinePatchShadow(bakedLight, -21f, -21f, size.width, size.height, lightFilter, skipCenter = false)
                val bakedDark = bakeOrCacheViaDraw(ShadowPatchKind.Outer, radiusPx, radii)
                drawNinePatchShadow(bakedDark, 21f, 21f, size.width, size.height, darkFilter, skipCenter = false)
            }
        }

        assertEquals(
            "Growing a bubble across 100 heights with both light and dark shadows must bake exactly ONE 9-patch texture",
            1,
            ninePatchShadowBakeCountForTest(),
        )
        assertEquals(1, ninePatchShadowCacheSizeForTest())
        assertTrue("Draws must emit valid positive image rect blits", canvas.drawImageRectCalls > 0)
        assertTrue("All blits must have positive src and dst sizes", canvas.allPositiveSizes)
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
    fun cacheRemainsStrictlyBoundedByLruCap() {
        val radii = FloatArray(4)
        for (i in 1..(MaxCachedNinePatchShadows + 20)) {
            radii[0] = i.toFloat()
            radii[1] = i.toFloat()
            radii[2] = i.toFloat()
            radii[3] = i.toFloat()
            bakeOrCacheViaDraw(ShadowPatchKind.Outer, 20f, radii)
        }
        assertTrue(
            "Shadow 9-patch LRU cache must stay <= $MaxCachedNinePatchShadows, got ${ninePatchShadowCacheSizeForTest()}",
            ninePatchShadowCacheSizeForTest() <= MaxCachedNinePatchShadows,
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

    private fun bakeOrCacheViaDraw(
        kind: ShadowPatchKind,
        radiusPx: Float,
        radii: FloatArray,
    ): BakedNinePatchShadow {
        // Trigger the exact production cache entry path via a 1-call helper
        val modifier = if (kind == ShadowPatchKind.Outer) {
            androidx.compose.ui.Modifier.ninePatchOuterShadows(
                layers = emptyList(),
                shape = RectangleShape,
                openTop = false,
                openBottom = false,
                seamClipExtend = 0.dp,
            )
        } else {
            androidx.compose.ui.Modifier.ninePatchInnerShadows(
                layers = emptyList(),
                shape = RectangleShape,
                openTop = false,
                openBottom = false,
                seamInnerExtend = 0.dp,
            )
        }
        assertTrue(modifier !== androidx.compose.ui.Modifier)
        return getOrBakeNinePatchShadowForTest(kind, radiusPx, radii[0], radii[1], radii[2], radii[3])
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
