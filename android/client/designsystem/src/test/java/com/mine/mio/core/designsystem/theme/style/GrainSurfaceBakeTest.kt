package com.mine.mio.core.designsystem.theme.style

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Shader
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Vertices
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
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
class GrainSurfaceBakeTest {

    @Before
    fun setUp() {
        clearBakedGrainCacheForTest()
    }

    @After
    fun tearDown() {
        clearBakedGrainCacheForTest()
    }

    @Test
    fun bakeSoftlightGrainPixelsProducesFaithfulSoftlightBlendingAndPreservesBaseAlpha() {
        val base = Color(red = 0.50f, green = 0.40f, blue = 0.60f, alpha = 0.85f)
        val noise = intArrayOf(
            0xFF808080.toInt(), // neutral gray ~0.5 -> leaves base almost unchanged
            0xFF000000.toInt(), // black -> darkens base
            0xFFFFFFFF.toInt(), // white -> lightens base
        )
        val baked = bakeSoftlightGrainPixels(noise, baseColor = base, grainAlpha = 0.4f)
        assertEquals(3, baked.size)

        val expectedAlpha = (0.85f * 255f).toInt()
        for (px in baked) {
            val a = (px ushr 24) and 0xFF
            assertTrue("Alpha must preserve base color alpha ($expectedAlpha), got $a", kotlin.math.abs(a - expectedAlpha) <= 1)
        }

        val neutralR = (baked[0] ushr 16) and 0xFF
        val darkR = (baked[1] ushr 16) and 0xFF
        val brightR = (baked[2] ushr 16) and 0xFF
        val baseR = (base.red * 255f).toInt()
        assertTrue("Neutral gray must stay near base red ($baseR), got $neutralR", kotlin.math.abs(neutralR - baseR) <= 2)
        assertTrue("Dark noise must darken base ($baseR), got $darkR", darkR < baseR)
        assertTrue("Bright noise must lighten base ($baseR), got $brightR", brightR > baseR)

        // Zero grainAlpha must preserve exact base RGB regardless of noise pixels.
        val zeroAlpha = bakeSoftlightGrainPixels(noise, baseColor = base, grainAlpha = 0f)
        assertEquals(zeroAlpha[0], zeroAlpha[1])
        assertEquals(zeroAlpha[1], zeroAlpha[2])

        // Dark-theme base (d <= 0.25f exercises the cubic polynomial W3C Softlight branch).
        val darkBase = Color(0xFF181A20)
        val darkBaked = bakeSoftlightGrainPixels(noise, baseColor = darkBase, grainAlpha = 0.5f)
        val darkBaseR = (darkBase.toArgb() ushr 16) and 0xFF
        val darkNeutralR = (darkBaked[0] ushr 16) and 0xFF
        val darkDarkenedR = (darkBaked[1] ushr 16) and 0xFF
        val darkLightenedR = (darkBaked[2] ushr 16) and 0xFF
        assertTrue("Dark-theme neutral noise must stay near base ($darkBaseR), got $darkNeutralR", kotlin.math.abs(darkNeutralR - darkBaseR) <= 1)
        assertTrue("Dark-theme dark noise must darken ($darkBaseR), got $darkDarkenedR", darkDarkenedR < darkBaseR)
        assertTrue("Dark-theme bright noise must lighten ($darkBaseR), got $darkLightenedR", darkLightenedR > darkBaseR)

        // NaN / negative grainAlpha must safely sanitize to 0f (exact base color, zero NaN artifacts).
        val nanBaked = bakeSoftlightGrainPixels(noise, baseColor = darkBase, grainAlpha = Float.NaN)
        assertEquals(darkBase.toArgb(), nanBaked[0])
        assertEquals(darkBase.toArgb(), nanBaked[1])
        assertEquals(darkBase.toArgb(), nanBaked[2])
        assertEquals(0f, sanitizeGrainAlpha(Float.NaN), 0f)
        assertEquals(0f, sanitizeGrainAlpha(-0.5f), 0f)
        assertEquals(1f, sanitizeGrainAlpha(2.0f), 0f)
    }

    @Test
    fun bakedGrainBrushCachesByColorAndAlphaWithinBoundedLru() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val colorA = Color(0xFF1E222A)
        val colorB = Color(0xFFF5F6F8)

        val first = bakedGrainBrush(context, GrainTextures.softNoise.resId, colorA, 0.28f)
        val second = bakedGrainBrush(context, GrainTextures.softNoise.resId, colorA, 0.28f)
        val diffColor = bakedGrainBrush(context, GrainTextures.softNoise.resId, colorB, 0.28f)
        val diffAlpha = bakedGrainBrush(context, GrainTextures.softNoise.resId, colorA, 0.45f)

        assertSame("Same (resId, color, alpha) must reuse pre-baked ShaderBrush", first, second)
        assertNotSame("Different base color must bake distinct tile", first, diffColor)
        assertNotSame("Different grainAlpha must bake distinct tile", first, diffAlpha)

        // Bound check: baking more than MaxBakedGrainTiles must stay bounded.
        for (i in 0 until MaxBakedGrainTiles + 10) {
            bakedGrainBrush(context, GrainTextures.softNoise.resId, Color(0xFF100000 + i), 0.25f)
        }
        assertTrue(
            "Baked grain cache must not exceed MaxBakedGrainTiles ($MaxBakedGrainTiles)",
            bakedGrainCacheSizeForTest() <= MaxBakedGrainTiles,
        )
    }

    @Test
    fun peekBakedGrainBrushReturnsNullWhenColdAndHitsCacheAfterBake() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val color = Color(0xFF2B303A)
        assertEquals(null, peekBakedGrainBrush(GrainTextures.softNoise.resId, color, 0.24f))
        prewarmGrainNoiseSource(context)
        val baked = bakedGrainBrush(context, GrainTextures.softNoise.resId, color, 0.24f)
        assertSame(baked, peekBakedGrainBrush(GrainTextures.softNoise.resId, color, 0.24f))
    }

    @Test
    fun drawGrainFillUsesSrcOverPrebakedTileAndNeverSoftlight() {
        assertEquals(BlendMode.SrcOver, GrainFillBlendMode)
        assertNotEquals(BlendMode.Softlight, GrainFillBlendMode)

        val tile = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val brush = ShaderBrush(BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT))

        val prebakedCanvas = RecordingRectCanvas()
        CanvasDrawScope().draw(
            density = Density(1f),
            layoutDirection = LayoutDirection.Ltr,
            canvas = prebakedCanvas,
            size = Size(200f, 120f),
        ) {
            drawGrainFill(SurfaceFill.Grain(Color(0xFF20242C), brush, grainAlpha = 0.28f))
        }
        assertEquals("Pre-baked grain fill must issue a single drawRect pass", 1, prebakedCanvas.blendModes.size)
        assertEquals(BlendMode.SrcOver, prebakedCanvas.blendModes.single())
        assertTrue(prebakedCanvas.blendModes.none { it == BlendMode.Softlight })
    }

    private class RecordingRectCanvas : Canvas {
        val blendModes = mutableListOf<BlendMode>()
        override fun save() = Unit
        override fun restore() = Unit
        override fun saveLayer(bounds: androidx.compose.ui.geometry.Rect, paint: Paint) = Unit
        override fun translate(dx: Float, dy: Float) = Unit
        override fun scale(sx: Float, sy: Float) = Unit
        override fun rotate(degrees: Float) = Unit
        override fun skew(sx: Float, sy: Float) = Unit
        override fun concat(matrix: androidx.compose.ui.graphics.Matrix) = Unit
        override fun clipRect(left: Float, top: Float, right: Float, bottom: Float, clipOp: androidx.compose.ui.graphics.ClipOp) = Unit
        override fun clipPath(path: Path, clipOp: androidx.compose.ui.graphics.ClipOp) = Unit
        override fun drawLine(p1: Offset, p2: Offset, paint: Paint) = Unit
        override fun drawRect(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) {
            blendModes += paint.blendMode
        }
        override fun drawRoundRect(left: Float, top: Float, right: Float, bottom: Float, radiusX: Float, radiusY: Float, paint: Paint) = Unit
        override fun drawOval(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) = Unit
        override fun drawCircle(center: Offset, radius: Float, paint: Paint) = Unit
        override fun drawArc(left: Float, top: Float, right: Float, bottom: Float, startAngle: Float, sweepAngle: Float, useCenter: Boolean, paint: Paint) = Unit
        override fun drawPath(path: Path, paint: Paint) = Unit
        override fun drawImage(image: ImageBitmap, topLeftOffset: Offset, paint: Paint) = Unit
        override fun drawImageRect(image: ImageBitmap, srcOffset: IntOffset, srcSize: IntSize, dstOffset: IntOffset, dstSize: IntSize, paint: Paint) = Unit
        override fun drawPoints(pointMode: PointMode, points: List<Offset>, paint: Paint) = Unit
        override fun drawRawPoints(pointMode: PointMode, points: FloatArray, paint: Paint) = Unit
        override fun drawVertices(vertices: Vertices, blendMode: BlendMode, paint: Paint) = Unit
        override fun enableZ() = Unit
        override fun disableZ() = Unit
    }
}
