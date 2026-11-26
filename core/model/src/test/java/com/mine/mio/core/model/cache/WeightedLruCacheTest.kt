package com.mine.mio.core.model.cache

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class WeightedLruCacheTest {
    @Test fun replacementChargesOnlyTheCurrentValue() {
        val cache = WeightedLruCache<String, String>(4, 20) { _, v -> v.length.toLong() }
        repeat(100) { cache.put("same", "1234") }
        assertEquals(4L, cache.stats().weight)
        assertEquals(1, cache.stats().entries)
    }

    @Test fun admissionEvictsEnoughEntriesAndPreservesRecentReads() {
        val cache = WeightedLruCache<String, String>(4, 10) { _, v -> v.length.toLong() }
        cache.put("a", "123"); cache.put("b", "123"); cache.put("c", "123")
        assertNotNull(cache.get("a"))
        cache.put("d", "1234567")
        assertNull(cache.get("b")); assertNull(cache.get("c"))
        assertNotNull(cache.get("a")); assertNotNull(cache.get("d"))
        assertEquals(10L, cache.stats().weight)
        assertEquals(2L, cache.stats().evictions)
    }

    @Test fun oversizedValuesNeverEvictUnrelatedResults() {
        val cache = WeightedLruCache<String, String>(2, 4) { _, v -> v.length.toLong() }
        cache.put("stable", "1234"); cache.put("large", "12345")
        assertNotNull(cache.get("stable")); assertNull(cache.get("large"))
        cache.remove("stable")
        assertEquals(0L, cache.stats().weight)
    }
}
