package com.mine.mio.core.designsystem.theme.style

import android.content.ComponentCallbacks2
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
    fun supportsNinePatchShadowMatchesRoundedAndRectangleAndFallsBackForSquircleAndPill() {
        assertTrue(RectangleShape.supportsNinePatchShadow())
        assertFalse(CircleShape.supportsNinePatchShadow())
        assertFalse(RoundedCornerShape(50).supportsNinePatchShadow())
        assertTrue(RoundedCornerShape(25).supportsNinePatchShadow())
        assertTrue(RoundedCornerShape(18.dp, 18.dp, 18.dp, 11.dp).supportsNinePatchShadow())
        assertFalse(ContinuousRoundedCornerShape(16.dp).supportsNinePatchShadow())
    }

    @Test
    fun shadowLayersRequireMinimumBlurRadiusForNinePatchAndIgnoreInvisibleLayers() {
        val liquidGlassInner = listOf(
            SurfaceShadowLayer(offsetY = 0.75.dp, radius = 1.dp, color = Color.White),
            SurfaceShadowLayer(offsetY = (-0.5).dp, radius = 0.75.dp, color = Color.White),
        )
        assertFalse(liquidGlassInner.supportsNinePatchShadow())
        assertFalse(emptyList<SurfaceShadowLayer>().supportsNinePatchShadow())

        val qualifying = listOf(
            SurfaceShadowLayer(radius = NinePatchMinBlurRadius, color = Color.Black.copy(alpha = 0.2f)),
            SurfaceShadowLayer(radius = 18.dp, color = Color.Black.copy(alpha = 0.1f)),
        )
        assertTrue(qualifying.supportsNinePatchShadow())

        val withTransparentSubThreshold = listOf(
            SurfaceShadowLayer(radius = 9.dp, color = Color.Black.copy(alpha = 0.2f)),
            SurfaceShadowLayer(radius = 0.5.dp, color = Color.White.copy(alpha = 0f)),
        )
        assertTrue(withTransparentSubThreshold.supportsNinePatchShadow())
    }

    @Test
    fun compactInsetAndOuterSurfacesBypassNinePatchBakeAndRenderVisibleShadows() {
        val monolithInsetStyle = SurfaceStyle(
            fill = SurfaceFill.Solid(Color(0xFFE0E0E0)),
            innerShadows = listOf(
                SurfaceShadowLayer(offsetX = 4.dp, offsetY = 4.dp, radius = 9.dp, color = Color.Black.copy(alpha = 0.35f)),
                SurfaceShadowLayer(offsetX = (-4).dp, offsetY = (-4).dp, radius = 9.dp, color = Color.White.copy(alpha = 0.7f)),
            ),
        )
        val compactOuterStyle = SurfaceStyle(
            fill = SurfaceFill.Solid(Color.White),
            outerShadows = listOf(
                SurfaceShadowLayer(offsetX = 0.dp, offsetY = 4.dp, radius = 9.dp, color = Color.Black.copy(alpha = 0.35f)),
            ),
        )
        var showOuter by mutableStateOf(false)

        compose.setContent {
            Box(
                modifier = Modifier
                    .size(width = 220.dp, height = 96.dp)
                    .background(Color.White),
                contentAlignment = Alignment.Center,
            ) {
                if (!showOuter) {
                    Box(
                        modifier = Modifier
                            .testTag("compact-inset")
                            .size(width = 160.dp, height = 40.dp)
                            .surface(
                                style = monolithInsetStyle,
                                shape = RoundedCornerShape(16.dp),
                                hazeState = null,
                            ),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .testTag("compact-outer")
                            .size(width = 160.dp, height = 36.dp)
                            .surface(
                                style = compactOuterStyle,
                                shape = RoundedCornerShape(12.dp),
                                hazeState = null,
                            ),
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("compact-inset").assertIsDisplayed()
        val insetBmp = compose.onNodeWithTag("compact-inset").captureToImage().asAndroidBitmap()
        assertEquals(
            "Compact 40dp MonolithInsetShadows must bypass 9-patch bake",
            0,
            ninePatchShadowBakeCountForTest(),
        )
        var hasDarkerInsetPixel = false
        var hasBrighterInsetPixel = false
        for (y in 4 until insetBmp.height - 4) {
            for (x in 16 until insetBmp.width - 16) {
                val r = (insetBmp.getPixel(x, y) ushr 16) and 0xFF
                if (r < 215) hasDarkerInsetPixel = true
                if (r > 230) hasBrighterInsetPixel = true
            }
        }
        assertTrue("Compact inner shadow must render visible dark shadow pixels", hasDarkerInsetPixel)
        assertTrue("Compact inner shadow must render visible light highlight pixels", hasBrighterInsetPixel)

        compose.runOnIdle { showOuter = true }
        compose.waitForIdle()
        compose.onNodeWithTag("compact-outer").assertIsDisplayed()
        val outerRootBmp = compose.onRoot().captureToImage().asAndroidBitmap()
        assertEquals(
            "Compact 36dp outer surface must bypass 9-patch bake",
            0,
            ninePatchShadowBakeCountForTest(),
        )
        var hasVisibleOuterShadowPixel = false
        for (y in 0 until outerRootBmp.height) {
            for (x in 0 until outerRootBmp.width) {
                val r = (outerRootBmp.getPixel(x, y) ushr 16) and 0xFF
                if (r < 245) {
                    hasVisibleOuterShadowPixel = true
                    break
                }
            }
            if (hasVisibleOuterShadowPixel) break
        }
        assertTrue("Compact outer shadow must render visible shadow pixels", hasVisibleOuterShadowPixel)
    }

    @Test
    @Suppress("DEPRECATION")
    fun designSystemMemoryGateClearsCacheOnUiHiddenAndCriticalButPreservesOnModerate() {
        getOrBakeNinePatchShadowForTest(ShadowPatchKind.Outer, 20f, 16f, 16f, 16f, 16f)
        assertEquals(1, ninePatchShadowCacheSizeForTest())
        assertTrue(ninePatchShadowCachedBytesForTest() > 0L)

        // Low/unrelated foreground pressure (5) preserves cached textures
        DesignSystemMemoryGate.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE)
        assertEquals(1, ninePatchShadowCacheSizeForTest())
        assertTrue(ninePatchShadowCachedBytesForTest() > 0L)

        // UI_HIDDEN (20) empties cache
        DesignSystemMemoryGate.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        assertEquals(0, ninePatchShadowCacheSizeForTest())
        assertEquals(0L, ninePatchShadowCachedBytesForTest())

        // Re-populate and verify RUNNING_CRITICAL (15) also empties cache
        getOrBakeNinePatchShadowForTest(ShadowPatchKind.Inner, 18f, 12f, 12f, 12f, 12f)
        assertEquals(1, ninePatchShadowCacheSizeForTest())
        assertTrue(ninePatchShadowCachedBytesForTest() > 0L)

        DesignSystemMemoryGate.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        assertEquals(0, ninePatchShadowCacheSizeForTest())
        assertEquals(0L, ninePatchShadowCachedBytesForTest())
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
            "Initial compact 80dp bubble (< 92.5dp inner extent for 18dp corner + 15dp blur) uses vector fallback without baking",
            0,
            ninePatchShadowBakeCountForTest(),
        )

        // Grow bubble height beyond compact threshold and repeatedly through real NinePatchShadowNode.draw() passes
        compose.runOnIdle { bubbleHeight = 160.dp }
        compose.waitForIdle()
        compose.onRoot().captureToImage()
        assertEquals(
            "Light and dark outer shadow layers with identical geometry must share ONE baked texture once non-compact",
            1,
            ninePatchShadowBakeCountForTest(),
        )

        for (h in listOf(320.dp, 640.dp, 1200.dp)) {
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

    @Test
    fun api26And27HardwareCanvasUsesSoftwareBitmapFallbackWithSoftBlurredEdges() {
        assertFalse(supportsDirectBlurMaskFilter(isHardwareAccelerated = true, sdkInt = 26))
        assertFalse(supportsDirectBlurMaskFilter(isHardwareAccelerated = true, sdkInt = 27))
        assertTrue(supportsDirectBlurMaskFilter(isHardwareAccelerated = false, sdkInt = 26))
        assertTrue(supportsDirectBlurMaskFilter(isHardwareAccelerated = false, sdkInt = 27))
        assertTrue(supportsDirectBlurMaskFilter(isHardwareAccelerated = true, sdkInt = 28))
        assertTrue(supportsDirectBlurMaskFilter(isHardwareAccelerated = true, sdkInt = 34))

        val fallback = NinePatchShadowFallback()

        // Outer compact shadow rendered via software bitmap has transparent exterior, soft blurred rim, and opaque core
        val outerRendered = fallback.renderCompactOuterBitmap(
            boxLeft = 10f,
            boxTop = 10f,
            boxW = 120f,
            boxH = 44f,
            radiusPx = 12f,
            tlPx = 14f,
            trPx = 14f,
            brPx = 14f,
            blPx = 14f,
            color = Color.Black,
        )!!
        val outerBmp = outerRendered.bitmap
        val outerCornerAlpha = (outerBmp.getPixel(0, 0) ushr 24) and 0xFF
        val outerCenterAlpha = (outerBmp.getPixel(outerBmp.width / 2, outerBmp.height / 2) ushr 24) and 0xFF
        var outerHasSoftEdge = false
        for (y in 0 until outerBmp.height) {
            val a = (outerBmp.getPixel(outerBmp.width / 2, y) ushr 24) and 0xFF
            if (a in 20..220) {
                outerHasSoftEdge = true
                break
            }
        }
        assertTrue("Software outer shadow corner must be transparent, got $outerCornerAlpha", outerCornerAlpha <= 2)
        assertTrue("Software outer shadow core must be opaque, got $outerCenterAlpha", outerCenterAlpha >= 245)
        assertTrue("Software outer shadow must have soft blurred alpha transition pixels", outerHasSoftEdge)

        // Inner compact shadow rendered via software bitmap has soft blurred falloff from edge to transparent interior
        val innerRendered = fallback.renderCompactInnerBitmap(
            surfaceW = 160f,
            surfaceH = 48f,
            boxLeft = 4f,
            boxTop = 4f,
            boxW = 160f,
            boxH = 48f,
            radiusPx = 9f,
            tlPx = 14f,
            trPx = 14f,
            brPx = 14f,
            blPx = 14f,
            color = Color.Black,
        )!!
        val innerBmp = innerRendered.bitmap
        val innerTopEdgeAlpha = (innerBmp.getPixel(innerBmp.width / 2, 0) ushr 24) and 0xFF
        val innerInteriorAlpha = (innerBmp.getPixel(innerBmp.width / 2, innerBmp.height - 6) ushr 24) and 0xFF
        var innerHasSoftEdge = false
        for (y in 0 until innerBmp.height) {
            val a = (innerBmp.getPixel(innerBmp.width / 2, y) ushr 24) and 0xFF
            if (a in 20..220) {
                innerHasSoftEdge = true
                break
            }
        }
        assertTrue("Software inner shadow shifted top edge must have visible alpha, got $innerTopEdgeAlpha", innerTopEdgeAlpha >= 100)
        assertTrue("Software inner shadow far interior must be nearly transparent, got $innerInteriorAlpha", innerInteriorAlpha <= 15)
        assertTrue("Software inner shadow must have soft blurred alpha transition pixels", innerHasSoftEdge)

        // Wide compact banner stays bounded <= 512px and still blurs smoothly
        val wideBanner = fallback.renderCompactOuterBitmap(
            boxLeft = 0f,
            boxTop = 0f,
            boxW = 1200f,
            boxH = 60f,
            radiusPx = 16f,
            tlPx = 16f,
            trPx = 16f,
            brPx = 16f,
            blPx = 16f,
            color = Color.Black,
        )!!
        assertTrue("Wide compact software bitmap width must stay <= 512, got ${wideBanner.bitmap.width}", wideBanner.bitmap.width <= 512)
        assertTrue("Wide compact software bitmap height must stay <= 512, got ${wideBanner.bitmap.height}", wideBanner.bitmap.height <= 512)

        // End-to-end blit path through drawCompactOuter / drawCompactInner with useSoftwareBitmap = true
        val targetImg = ImageBitmap(200, 100)
        val targetCanvas = Canvas(targetImg)
        val drawScope = CanvasDrawScope()
        drawScope.draw(Density(1f), LayoutDirection.Ltr, targetCanvas, Size(200f, 100f)) {
            fallback.drawCompactOuter(
                scope = this,
                boxLeft = 40f,
                boxTop = 28f,
                boxW = 120f,
                boxH = 44f,
                radiusPx = 10f,
                tlPx = 12f,
                trPx = 12f,
                brPx = 12f,
                blPx = 12f,
                color = Color.Black,
                useSoftwareBitmap = true,
            )
        }
        val blitted = targetImg.asAndroidBitmap()
        var blittedSoft = false
        for (y in 0 until blitted.height) {
            val a = (blitted.getPixel(100, y) ushr 24) and 0xFF
            if (a in 20..220) {
                blittedSoft = true
                break
            }
        }
        assertTrue("Blitted software compact outer shadow must contain soft blurred alpha pixels", blittedSoft)
    }

    @Test
    fun compactThresholdMatchesBakedGeometryExactlyAndNeverHitsCenterStitchBranch() {
        // Former 4-16px mismatch case: 3x density, 16.dp (=48px) corner, 15.dp (=45px) blur, height=260px.
        // Unscaled padFull gave 257.5px, while downscaled+ceiled baked geometry needs 264px.
        val cornerPx = 16f * 3f
        val blurPx = 15f * 3f
        val geom = computeBakedPatchGeometry(blurPx, cornerPx, cornerPx, cornerPx, cornerPx)
        assertEquals(264f, geom.minNonCompactHeightPx, 0.001f)
        assertTrue(
            "Height 260px inside former mismatch band must be classified as compact",
            isCompactForNinePatch(600f, 260f, blurPx, cornerPx, cornerPx, cornerPx, cornerPx),
        )
        assertFalse(
            "Exact threshold 264px must enter 9-patch path",
            isCompactForNinePatch(600f, 264f, blurPx, cornerPx, cornerPx, cornerPx, cornerPx),
        )

        // Sweep across diverse radii, corners, and fractional inputs: every non-compact box must satisfy
        // drawNinePatchShadow's non-stitch condition (no cropped corner patches).
        val cases = listOf(
            Triple(45f, 48f, 48f),
            Triple(12.3f, 16.7f, 11.4f),
            Triple(27.2f, 36.6f, 24.4f),
            Triple(72.6f, 96.4f, 64.8f),
            Triple(9.4f, 12.2f, 12.2f),
        )
        val filter = ColorFilter.tint(Color.Black.copy(alpha = 0.25f))
        val scope = CanvasDrawScope()
        for ((r, cTop, cBot) in cases) {
            val g = computeBakedPatchGeometry(r, cTop, cTop, cBot, cBot)
            val minW = g.minNonCompactWidthPx
            val minH = g.minNonCompactHeightPx

            // 1px below threshold on either axis MUST be compact
            assertTrue(isCompactForNinePatch(minW - 1f, minH + 20f, r, cTop, cTop, cBot, cBot))
            assertTrue(isCompactForNinePatch(minW + 20f, minH - 1f, r, cTop, cTop, cBot, cBot))

            // At threshold MUST be non-compact and match baked.leftInnerFull + rightInnerFull / top + bottom
            assertFalse(isCompactForNinePatch(minW, minH, r, cTop, cTop, cBot, cBot))
            val baked = getOrBakeNinePatchShadowForTest(ShadowPatchKind.Outer, r, cTop, cTop, cBot, cBot)
            val invScale = 1f / baked.scale
            val bakedMinW = baked.leftInnerScaled * invScale + baked.rightInnerScaled * invScale
            val bakedMinH = baked.topInnerScaled * invScale + baked.bottomInnerScaled * invScale
            assertTrue("minW=$minW must be >= bakedMinW=$bakedMinW", minW >= bakedMinW)
            assertTrue("minH=$minH must be >= bakedMinH=$bakedMinH", minH >= bakedMinH)

            // Verify drawNinePatchShadow emits full uncropped top-left corner srcSize (no stitch cropping)
            val rec = RecordingImageCanvas()
            val testW = minW + 4f
            val testH = minH + 4f
            scope.draw(Density(3f), LayoutDirection.Ltr, rec, Size(testW + 200f, testH + 200f)) {
                drawNinePatchShadow(baked, 0f, 0f, testW, testH, filter, skipCenter = false)
            }
            assertEquals("Non-compact box must emit all 9 patch cells", 9, rec.drawImageRectCalls)
            assertEquals(
                "Top-left corner srcWidth must never be cropped by stitch branch",
                baked.padScaled + baked.leftInnerScaled,
                rec.firstSrcSize?.width,
            )
            assertEquals(
                "Top-left corner srcHeight must never be cropped by stitch branch",
                baked.padScaled + baked.topInnerScaled,
                rec.firstSrcSize?.height,
            )
        }
    }

    private class RecordingImageCanvas : Canvas {
        var drawImageRectCalls = 0
        var allPositiveSizes = true
        var firstSrcSize: IntSize? = null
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
            if (firstSrcSize == null) firstSrcSize = srcSize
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
