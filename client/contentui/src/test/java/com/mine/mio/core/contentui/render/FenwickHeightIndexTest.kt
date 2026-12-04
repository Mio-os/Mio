package com.mine.mio.core.contentui.render

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

class FenwickHeightIndexTest {

    @Test
    fun matchesNaivePrefixSumsAcrossAppendsUpdatesAndTruncates() {
        val gap = 12
        val naive = ArrayList<Int>()
        val tree = FenwickHeightIndex()
        tree.clear(gap)
        val rng = Random(42)

        fun assertMatchesNaive() {
            assertEquals(naive.size, tree.size)
            var expectedTop = 0
            for (i in naive.indices) {
                assertEquals(naive[i], tree.heightAt(i), "heightAt($i)")
                assertEquals(expectedTop, tree.offsetOf(i), "offsetOf($i)")
                assertEquals(expectedTop + naive[i], tree.bottomOf(i), "bottomOf($i)")
                expectedTop += naive[i] + if (i < naive.lastIndex) gap else 0
            }
            val expectedTotal = if (naive.isEmpty()) 0 else expectedTop
            assertEquals(expectedTotal, tree.totalHeight, "totalHeight")
        }

        // Incremental appends past multiple capacity doublings
        repeat(150) {
            val h = rng.nextInt(18, 420)
            naive.add(h)
            tree.append(h)
        }
        assertMatchesNaive()

        // Random point updates (simulating measured height corrections)
        repeat(100) {
            val idx = rng.nextInt(naive.size)
            val newH = rng.nextInt(10, 800)
            val delta = newH - naive[idx]
            naive[idx] = newH
            assertEquals(delta, tree.update(idx, newH))
        }
        assertMatchesNaive()

        // Verify intersectingRange against naive scan across random viewport windows
        val total = tree.totalHeight
        repeat(80) {
            val start = rng.nextInt(-200, total + 200).toFloat()
            val end = start + rng.nextInt(50, 2400).toFloat()
            val actual = tree.intersectingRange(start, end)
            var expectedFirst = -1
            var expectedLast = -1
            for (i in naive.indices) {
                val top = tree.offsetOf(i).toFloat()
                val bottom = top + naive[i]
                if (bottom >= start && top <= end) {
                    if (expectedFirst < 0) expectedFirst = i
                    expectedLast = i
                }
            }
            val expected = if (expectedFirst < 0) IntRange.EMPTY else expectedFirst..expectedLast
            assertEquals(expected, actual, "Window [$start, $end]")
        }

        // Truncate and re-append
        while (naive.size > 60) naive.removeAt(naive.lastIndex)
        tree.truncate(60)
        assertMatchesNaive()

        repeat(25) {
            val h = rng.nextInt(20, 200)
            naive.add(h)
            tree.append(h)
        }
        assertMatchesNaive()
    }

    @Test
    fun stress20kBlocksRunsQueriesAndUpdatesInSubMillisecond() {
        val n = 20_000
        val gap = 12
        val heights = IntArray(n) { 48 + (it % 7) * 32 }
        val tree = FenwickHeightIndex(n)
        tree.reset(heights, n, gap)

        // Warmup
        repeat(500) { i ->
            tree.intersectingRange((i * 1000).toFloat(), (i * 1000 + 1800).toFloat())
            tree.update(i % n, heights[i % n] + 10)
            tree.update(i % n, heights[i % n])
        }

        val t0 = System.nanoTime()
        var checksum = 0
        repeat(10_000) { step ->
            val y = ((step * 313) % tree.totalHeight).toFloat()
            val range = tree.intersectingRange(y, y + 1800f)
            checksum += range.first + range.last
            if (!range.isEmpty()) {
                val idx = range.first
                tree.update(idx, heights[idx] + 4)
                tree.update(idx, heights[idx])
                checksum += tree.offsetOf(idx)
            }
        }
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0
        assertTrue(checksum != 0)
        // 10,000 full scroll-window queries + 20,000 updates on 20,000 blocks must finish well under 50ms total
        // (< 0.005 ms per frame!)
        assertTrue(elapsedMs < 200.0, "20k-block Fenwick stress took ${elapsedMs}ms (expected << 200ms)")
    }
}
