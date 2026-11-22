package com.mine.minechat.feature.pets.overlay

import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize

internal data class PetAnchor(val pet: IntRect, val safe: IntRect, val displayBottom: Int) {
    fun available(imeBottom: Int): IntRect =
        safe.copy(bottom = (displayBottom - imeBottom).coerceIn(safe.top + 1, safe.bottom))
}

internal enum class PetShortcut { Input, Voice, Tasks, Stop }

internal fun petStatusPosition(anchor: PetAnchor, size: IntSize, gap: Int): IntRect {
    val area = anchor.safe
    val width = size.width.coerceIn(1, area.width)
    val height = size.height.coerceIn(1, area.height)
    val left = (anchor.pet.left + (anchor.pet.width - width) / 2).coerceIn(area.left, area.right - width)
    val top = (anchor.pet.top - gap - height).coerceIn(area.top, area.bottom - height)
    return rect(left, top, width, height)
}

internal class PetInputPlacement {
    private var displayed: IntRect? = null

    fun locate(anchor: IntRect, area: IntRect, size: IntSize, gap: Int, restingArea: IntRect = area): IntRect {
        val previous = displayed
        if (previous == null) {
            val preferred = petPanelPosition(anchor, restingArea, size, gap)
            return if (preferred.left >= area.left && preferred.right <= area.right &&
                preferred.top >= area.top && preferred.bottom <= area.bottom
            ) preferred else petPanelPosition(anchor, area, size, gap)
        }
        val width = size.width.coerceIn(1, area.width)
        val height = size.height.coerceIn(1, area.height)
        return rect(
            previous.left.coerceIn(area.left, area.right - width),
            previous.top.coerceIn(area.top, area.bottom - height),
            width, height,
        )
    }

    fun retain(bounds: IntRect) {
        displayed = bounds
    }
}

/** Coordinates are screen pixels. The pet rectangle is read-only for every placement. */
internal fun petPanelPosition(anchor: IntRect, area: IntRect, size: IntSize, gap: Int): IntRect {
    val width = size.width.coerceIn(1, area.width.coerceAtLeast(1))
    val height = size.height.coerceIn(1, area.height.coerceAtLeast(1))
    val centeredY = (anchor.top + (anchor.height - height) / 2).coerceIn(area.top, area.bottom - height)
    val centeredX = (anchor.left + (anchor.width - width) / 2).coerceIn(area.left, area.right - width)
    val side = preferredHorizontalSpace(anchor, area)
    if (side.space >= width + gap) {
        val x = if (side.after) anchor.right + gap else anchor.left - gap - width
        return rect(x, centeredY, width, height)
    }
    val before = anchor.top - area.top
    val after = area.bottom - anchor.bottom
    if (maxOf(before, after) >= height + gap) {
        val y = if (after >= before) anchor.bottom + gap else anchor.top - gap - height
        return rect(centeredX, y.coerceIn(area.top, area.bottom - height), width, height)
    }
    val x = if (side.after) anchor.right + gap else anchor.left - gap - width
    return rect(x.coerceIn(area.left, area.right - width), centeredY, width, height)
}

internal fun petShortcutPositions(
    anchor: IntRect, area: IntRect, desired: IntSize, gap: Int, bow: Int,
): List<IntRect> {
    val count = PetShortcut.entries.size
    val side = preferredHorizontalSpace(anchor, area)
    val width = desired.width.coerceAtMost(area.width)
    val height = desired.height
    val stackHeight = count * height + (count - 1) * gap
    if (stackHeight <= area.height && side.space >= width + gap) {
        val top = (anchor.top + (anchor.height - stackHeight) / 2).coerceIn(area.top, area.bottom - stackHeight)
        val inward = bow.takeIf { side.space >= width + gap + it } ?: 0
        return PetShortcut.entries.mapIndexed { index, _ ->
            val offset = if (index == 0 || index == count - 1) 0 else inward
            val x = if (side.after) anchor.right + gap + offset else anchor.left - gap - offset - width
            rect(x, top + index * (height + gap), width, height)
        }
    }
    val columns = if (stackHeight <= area.height) 1 else 2
    val rows = (count + columns - 1) / columns
    val cellWidth = width.coerceAtMost(((area.width - (columns - 1) * gap) / columns).coerceAtLeast(1))
    val cellHeight = height.coerceAtMost(((area.height - (rows - 1) * gap) / rows).coerceAtLeast(1))
    val size = IntSize(columns * cellWidth + (columns - 1) * gap, rows * cellHeight + (rows - 1) * gap)
    val block = petPanelPosition(anchor, area, size, gap)
    return PetShortcut.entries.mapIndexed { index, _ ->
        rect(block.left + index % columns * (cellWidth + gap), block.top + index / columns * (cellHeight + gap),
            cellWidth, cellHeight)
    }
}

private data class PetSide(val after: Boolean, val space: Int)

private fun preferredHorizontalSpace(anchor: IntRect, area: IntRect): PetSide {
    val left = anchor.left - area.left
    val right = area.right - anchor.right
    return PetSide(right >= left, maxOf(left, right))
}

private fun rect(x: Int, y: Int, width: Int, height: Int) = IntRect(x, y, x + width, y + height)
