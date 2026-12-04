package com.mine.mio.core.contentui.render

/**
 * Pure [IntArray]-backed Binary Indexed Tree (Fenwick Tree) for O(log B) vertical layout geometry
 * inside [VirtualizedMarkdownColumn].
 *
 * Each entry `i` stores `slotHeight[i] = blockHeight[i] + gapPx`, so:
 * - `offsetOf(i)` (`topY` of block `i`) is `prefixSum(i)` in O(log B)
 * - `bottomOf(i)` is `offsetOf(i) + heightAt(i)` in O(log B)
 * - `totalHeight` is `totalSlotSum - gapPx` (or 0 when empty) in O(1)
 * - `findIndexAtOffset(y)` uses Fenwick binary lifting in O(log B) (~15 integer ops at 20,000 blocks)
 * - `update(i, newHeight)` updates height delta in O(log B) with zero heap allocation
 */
internal class FenwickHeightIndex(initialCapacity: Int = 64) {

    private var heights = IntArray(initialCapacity.coerceAtLeast(16))
    private var bit = IntArray(initialCapacity.coerceAtLeast(16) + 1)

    var size: Int = 0
        private set

    var gapPx: Int = 0
        private set

    private var totalSlotSum: Int = 0
    private var highestPow2: Int = 0

    val totalHeight: Int
        get() = if (size <= 0) 0 else (totalSlotSum - gapPx).coerceAtLeast(0)

    fun clear(newGapPx: Int = gapPx) {
        for (i in 1..size) bit[i] = 0
        size = 0
        gapPx = newGapPx.coerceAtLeast(0)
        totalSlotSum = 0
        highestPow2 = 0
    }

    fun reset(newHeights: IntArray, count: Int, newGapPx: Int) {
        val n = count.coerceAtLeast(0)
        ensureCapacity(n)
        gapPx = newGapPx.coerceAtLeast(0)
        size = n
        totalSlotSum = 0
        for (i in 1..n) bit[i] = 0
        for (i in 0 until n) {
            val h = newHeights[i].coerceAtLeast(0)
            heights[i] = h
            val slot = h + gapPx
            totalSlotSum += slot
            val idx = i + 1
            bit[idx] += slot
            val parent = idx + (idx and -idx)
            if (parent <= n) bit[parent] += bit[idx]
        }
        recomputeHighestPow2()
    }

    fun heightAt(index: Int): Int = heights[index]

    fun append(heightPx: Int) {
        val h = heightPx.coerceAtLeast(0)
        val newIndex = size
        val newSize = newIndex + 1
        ensureCapacity(newSize)
        heights[newIndex] = h
        val slot = h + gapPx
        // Compute bit[newSize] = sum of elements covered by its Fenwick range (newSize - lowbit + 1 .. newSize)
        val lowbit = newSize and -newSize
        var rangeSum = slot
        var sub = 1
        while (sub < lowbit) {
            rangeSum += bit[newSize - sub]
            sub = sub shl 1
        }
        bit[newSize] = rangeSum
        size = newSize
        totalSlotSum += slot
        recomputeHighestPow2()
    }

    fun truncate(newSize: Int) {
        val target = newSize.coerceIn(0, size)
        if (target == size) return
        if (target == 0) {
            clear(gapPx)
            return
        }
        for (i in target until size) {
            totalSlotSum -= (heights[i] + gapPx)
            bit[i + 1] = 0
        }
        size = target
        recomputeHighestPow2()
    }

    fun update(index: Int, newHeightPx: Int): Int {
        val clamped = newHeightPx.coerceAtLeast(0)
        val old = heights[index]
        val delta = clamped - old
        if (delta == 0) return 0
        heights[index] = clamped
        totalSlotSum += delta
        var i = index + 1
        val n = size
        while (i <= n) {
            bit[i] += delta
            i += i and -i
        }
        return delta
    }

    /** Exact top Y coordinate of block [index] in O(log B). */
    fun offsetOf(index: Int): Int {
        if (index <= 0) return 0
        var sum = 0
        var i = index.coerceAtMost(size)
        while (i > 0) {
            sum += bit[i]
            i -= i and -i
        }
        return sum
    }

    /** Exact bottom Y coordinate (excluding trailing gap) of block [index] in O(log B). */
    fun bottomOf(index: Int): Int = offsetOf(index) + heights[index]

    /**
     * Returns the largest block index `idx` in `0 until size` with `offsetOf(idx) <= y`,
     * or `0` if `y <= 0`, or `-1` if empty. Runs in O(log B) via Fenwick binary lifting.
     */
    fun findIndexAtOffset(y: Int): Int {
        val n = size
        if (n <= 0) return -1
        if (y <= 0) return 0
        var pos = 0
        var acc = 0
        var step = highestPow2
        while (step > 0) {
            val next = pos + step
            if (next < n && acc + bit[next] <= y) {
                pos = next
                acc += bit[next]
            }
            step = step ushr 1
        }
        return pos
    }

    /**
     * Returns the inclusive range of blocks whose vertical interval `[top, bottom]` intersects
     * `[startY, endY]`, in O(log B) time with zero allocations.
     */
    fun intersectingRange(startY: Float, endY: Float): IntRange {
        val n = size
        if (n <= 0 || endY < startY) return IntRange.EMPTY
        val startInt = startY.toInt().coerceAtLeast(0)
        val endInt = endY.toInt()
        if (endInt < 0) return IntRange.EMPTY

        var first = findIndexAtOffset(startInt)
        if (first < 0) return IntRange.EMPTY
        // If startY falls strictly inside the gap after `first`, advance to the next block.
        if (bottomOf(first) < startY) {
            first++
            if (first >= n) return IntRange.EMPTY
        }
        if (offsetOf(first) > endY) return IntRange.EMPTY

        val last = findIndexAtOffset(endInt)
        return if (last >= first) first..last else IntRange.EMPTY
    }

    private fun ensureCapacity(required: Int) {
        if (required <= heights.size) return
        var newCap = heights.size
        while (newCap < required) newCap = newCap shl 1
        heights = heights.copyOf(newCap)
        bit = bit.copyOf(newCap + 1)
    }

    private fun recomputeHighestPow2() {
        highestPow2 = if (size <= 0) 0 else Integer.highestOneBit(size)
    }
}
