package com.mine.mio.core.contentui.render

import com.mine.mio.core.model.cache.WeightedLruCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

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
    fun backgroundTrimClearsParseAndAspectCachesWhileUiHiddenPreservesActiveParse() {
        MarkdownParseCache.clearForTest()
        MarkdownImageAspectCache.clear()
        val artifact = parseToArtifactCached("Hello **world**", latex = false)
        assertNotNull(MarkdownParseCache.get("Hello **world**", latex = false))
        MarkdownImageAspectCache.put("https://example.com/a.png", 1.5f)
        assertEquals(1.5f, MarkdownImageAspectCache.get("https://example.com/a.png"))

        // UI_HIDDEN (20): keeps MarkdownParseCache & aspect cache warm for quick return
        ContentRenderMemoryGate.onTrimMemory(20)
        assertNotNull(MarkdownParseCache.get("Hello **world**", latex = false))
        assertEquals(1.5f, MarkdownImageAspectCache.get("https://example.com/a.png"))
        assertEquals(artifact.blocks.size, MarkdownParseCache.get("Hello **world**", latex = false)?.blocks?.size)

        // BACKGROUND (40): clears rebuildable caches to preserve process lifetime
        ContentRenderMemoryGate.onTrimMemory(40)
        assertNull(MarkdownParseCache.get("Hello **world**", latex = false))
        assertNull(MarkdownImageAspectCache.get("https://example.com/a.png"))
    }
}
