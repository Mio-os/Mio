package com.mine.mio.core.contentui.render

import androidx.compose.ui.unit.dp
import com.mine.mio.core.model.cache.WeightedLruCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class ContentRenderMemoryGateTest {

    @Test
    fun weightedLruTrimToFractionKeepsNewestEntriesWithinBudget() {
        val cache = WeightedLruCache<String, Int>(maxEntries = 16, maxWeight = 100L) { _, _ -> 25L }
        cache.put("a", 1)
        cache.put("b", 2)
        cache.put("c", 3)
        cache.put("d", 4)
        assertEquals(100L, cache.stats().weight)

        cache.trimToFraction(0.25f)
        assertEquals(25L, cache.stats().weight)
        assertNull(cache.get("a"))
        assertNull(cache.get("b"))
        assertNull(cache.get("c"))
        assertEquals(4, cache.get("d"))
    }

    @Test
    fun backgroundTrimClearsHeavyParseCacheWhileKeepingLightweightImageAspects() {
        MarkdownParseCache.clearForTest()
        MarkdownImageAspectCache.resetForTest()
        val artifact = parseToArtifactCached("Hello **world**", latex = false)
        assertNotNull(MarkdownParseCache.get("Hello **world**", latex = false))
        MarkdownImageAspectCache.put("https://example.com/a.png", 1.5f)
        assertEquals(1.5f, MarkdownImageAspectCache.get("https://example.com/a.png"))

        // UI_HIDDEN (20): keeps MarkdownParseCache & aspect cache warm for quick return
        ContentRenderMemoryGate.onTrimMemory(20)
        assertNotNull(MarkdownParseCache.get("Hello **world**", latex = false))
        assertEquals(1.5f, MarkdownImageAspectCache.get("https://example.com/a.png"))
        assertEquals(artifact.blocks.size, MarkdownParseCache.get("Hello **world**", latex = false)?.blocks?.size)

        // BACKGROUND (40): clears heavy parse caches, preserves tiny aspect index to prevent relayout jump
        ContentRenderMemoryGate.onTrimMemory(40)
        assertNull(MarkdownParseCache.get("Hello **world**", latex = false))
        assertEquals(1.5f, MarkdownImageAspectCache.get("https://example.com/a.png"))
    }

    @Test
    fun markdownImageAspectCachePersistsAcrossRestart() {
        val dir = createTempDirectory("md-aspect-test").toFile()
        try {
            val file = File(dir, "markdown_image_aspects.tsv")
            MarkdownImageAspectCache.resetForTest()
            MarkdownImageAspectCache.install(file)
            MarkdownImageAspectCache.put("https://cdn.example.com/pic1.png", 0.75f)
            MarkdownImageAspectCache.put("https://cdn.example.com/pic2.jpg", 1.777f)
            MarkdownImageAspectCache.flushForTest()

            // Simulate process restart
            MarkdownImageAspectCache.resetForTest()
            assertNull(MarkdownImageAspectCache.get("https://cdn.example.com/pic1.png"))
            MarkdownImageAspectCache.install(file)
            assertEquals(0.75f, MarkdownImageAspectCache.get("https://cdn.example.com/pic1.png")!!, 0.001f)
            assertEquals(1.777f, MarkdownImageAspectCache.get("https://cdn.example.com/pic2.jpg")!!, 0.001f)
        } finally {
            MarkdownImageAspectCache.resetForTest()
            dir.deleteRecursively()
        }
    }

    @Test
    fun markdownImageGeometryComputesNeutralPlaceholderAndCapsExtremeTallImages() {
        val placeholder = computeMarkdownImageGeometry(availableWidth = 320.dp, aspectRatio = null)
        assertEquals(200.dp, placeholder.height)
        assertFalse(placeholder.cropped)

        val square = computeMarkdownImageGeometry(availableWidth = 320.dp, aspectRatio = 1.0f)
        assertEquals(320.dp, square.height)
        assertFalse(square.cropped)

        val extremeTall = computeMarkdownImageGeometry(availableWidth = 320.dp, aspectRatio = 9f / 30f)
        assertEquals(420.dp, extremeTall.height)
        assertTrue(extremeTall.cropped)

        val ultraWide = computeMarkdownImageGeometry(availableWidth = 320.dp, aspectRatio = 10f)
        assertEquals(72.dp, ultraWide.height)
        assertFalse(ultraWide.cropped)
    }
}
