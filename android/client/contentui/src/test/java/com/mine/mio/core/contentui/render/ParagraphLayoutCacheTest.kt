package com.mine.mio.core.contentui.render

import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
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
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ParagraphLayoutCacheTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setUp() {
        ParagraphLayoutCache.clear()
    }

    @After
    fun tearDown() {
        ParagraphLayoutCache.clear()
    }

    private fun obtainFontResolver(): FontFamily.Resolver {
        lateinit var resolver: FontFamily.Resolver
        compose.setContent {
            val current = LocalFontFamilyResolver.current
            SideEffect { resolver = current }
        }
        compose.waitForIdle()
        return resolver
    }

    @Test
    fun reusesTextMeasurerAcrossCacheMissesWithIdenticalConfig() {
        val resolver = obtainFontResolver()
        val densityA = Density(density = 2.75f, fontScale = 1.0f)
        val densityB = Density(density = 2.75f, fontScale = 1.0f)

        val first = ParagraphLayoutCache.getOrCreateMeasurer(densityA, LayoutDirection.Ltr, resolver)
        val second = ParagraphLayoutCache.getOrCreateMeasurer(densityB, LayoutDirection.Ltr, resolver)
        assertSame("Same (density, fontScale, layoutDirection, resolver) must reuse TextMeasurer", first, second)
        assertEquals(1, ParagraphLayoutCache.measurerCacheSizeForTest())

        // Distinct paragraph texts miss the layout cache but must still reuse the single TextMeasurer.
        val style = TextStyle(fontSize = 15.sp, lineHeight = 22.sp)
        val constraints = Constraints(minWidth = 0, maxWidth = 800)
        ParagraphLayoutCache.getOrMeasure(AnnotatedString("Paragraph one"), style, null, constraints, densityA, LayoutDirection.Ltr, resolver)
        ParagraphLayoutCache.getOrMeasure(AnnotatedString("Paragraph two"), style, null, constraints, densityB, LayoutDirection.Ltr, resolver)
        assertEquals(1, ParagraphLayoutCache.measurerCacheSizeForTest())
    }

    @Test
    fun createsFreshTextMeasurerWhenDensityFontScaleOrDirectionChanges() {
        val resolver = obtainFontResolver()
        val base = ParagraphLayoutCache.getOrCreateMeasurer(Density(2.0f, 1.0f), LayoutDirection.Ltr, resolver)
        val diffDensity = ParagraphLayoutCache.getOrCreateMeasurer(Density(3.0f, 1.0f), LayoutDirection.Ltr, resolver)
        val diffFontScale = ParagraphLayoutCache.getOrCreateMeasurer(Density(2.0f, 1.25f), LayoutDirection.Ltr, resolver)
        val diffDirection = ParagraphLayoutCache.getOrCreateMeasurer(Density(2.0f, 1.0f), LayoutDirection.Rtl, resolver)

        assertNotSame("Density change must not share TextMeasurer", base, diffDensity)
        assertNotSame("FontScale change must not share TextMeasurer", base, diffFontScale)
        assertNotSame("LayoutDirection change must not share TextMeasurer", base, diffDirection)
        assertEquals(4, ParagraphLayoutCache.measurerCacheSizeForTest())
    }

    @Test
    fun measurerCacheStaysBoundedAcrossRepeatedConfigChanges() {
        val resolver = obtainFontResolver()
        val totalConfigs = ParagraphLayoutCache.MaxMeasurerEntries + 6
        val firstDensity = Density(density = 1.0f, fontScale = 1.0f)
        val firstMeasurer = ParagraphLayoutCache.getOrCreateMeasurer(firstDensity, LayoutDirection.Ltr, resolver)

        for (i in 1 until totalConfigs) {
            ParagraphLayoutCache.getOrCreateMeasurer(
                density = Density(density = 1.0f + i * 0.25f, fontScale = 1.0f),
                layoutDirection = LayoutDirection.Ltr,
                fontFamilyResolver = resolver,
            )
        }

        assertTrue(
            "Measurer cache must never exceed MaxMeasurerEntries (${ParagraphLayoutCache.MaxMeasurerEntries})",
            ParagraphLayoutCache.measurerCacheSizeForTest() <= ParagraphLayoutCache.MaxMeasurerEntries,
        )
        // Oldest config was evicted, so requesting it again creates a fresh instance rather than leaking unboundedly.
        val recreated = ParagraphLayoutCache.getOrCreateMeasurer(firstDensity, LayoutDirection.Ltr, resolver)
        assertNotSame("LRU eviction must release oldest TextMeasurer", firstMeasurer, recreated)

        ParagraphLayoutCache.clear()
        assertEquals(0, ParagraphLayoutCache.measurerCacheSizeForTest())
    }

    @Test
    fun createsFreshTextMeasurerWhenFontResolverChangesAndClearsOnZeroTrim() {
        val resolverA = obtainFontResolver()
        val resolverB = createFontFamilyResolver(ApplicationProvider.getApplicationContext())
        assertNotSame("createFontFamilyResolver must yield a distinct instance", resolverA, resolverB)
        val density = Density(2.0f, 1.0f)
        val measurerA = ParagraphLayoutCache.getOrCreateMeasurer(density, LayoutDirection.Ltr, resolverA)
        val measurerB = ParagraphLayoutCache.getOrCreateMeasurer(density, LayoutDirection.Ltr, resolverB)
        assertNotSame("Distinct FontFamily.Resolver must create distinct TextMeasurer", measurerA, measurerB)
        assertEquals(2, ParagraphLayoutCache.measurerCacheSizeForTest())

        // Positive fractional trim retains measurer cache; <= 0f trim releases it cleanly.
        ParagraphLayoutCache.trimToFraction(0.25f)
        assertEquals(2, ParagraphLayoutCache.measurerCacheSizeForTest())
        ParagraphLayoutCache.trimToFraction(0f)
        assertEquals(0, ParagraphLayoutCache.measurerCacheSizeForTest())
    }
}
