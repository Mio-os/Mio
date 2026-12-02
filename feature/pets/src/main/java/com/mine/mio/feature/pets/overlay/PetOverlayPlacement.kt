package com.mine.mio.feature.pets.overlay

import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize

internal data class PetAnchor(val pet: IntRect, val safe: IntRect, val displayBottom: Int) {
    fun available(imeBottom: Int): IntRect =
        safe.copy(bottom = (displayBottom - imeBottom).coerceIn(safe.top + 1, safe.bottom))
}

internal enum class PetShortcut { Input, Voice, Actions, Stop }

internal fun petStatusPosition(anchor: PetAnchor, size: IntSize, gap: Int): IntRect {
    val area = anchor.safe
    val width = size.width.coerceIn(1, area.width)
    val height = size.height.coerceIn(1, area.height)
    val left = (anchor.pet.left + (anchor.pet.width - width) / 2).coerceIn(area.left, area.right - width)
    val top = (anchor.pet.top - gap - height).coerceIn(area.top, area.bottom - height)
    return rect(left, top, width, height)
}

/** 快捷图标胶囊条位置：优先贴在桌宠正下方居中（与上方气泡错开），底部不够再翻到正上方。 */
internal fun petActionBarPosition(anchor: IntRect, area: IntRect, size: IntSize, gap: Int): IntRect {
    val width = size.width.coerceIn(1, area.width.coerceAtLeast(1))
    val height = size.height.coerceIn(1, area.height.coerceAtLeast(1))
    val left = (anchor.left + (anchor.width - width) / 2).coerceIn(area.left, area.right - width)
    val belowTop = anchor.bottom + gap
    val aboveTop = anchor.top - gap - height
    val top = when {
        belowTop + height <= area.bottom -> belowTop
        aboveTop >= area.top -> aboveTop
        else -> belowTop.coerceIn(area.top, area.bottom - height)
    }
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

private data class PetSide(val after: Boolean, val space: Int)

private fun preferredHorizontalSpace(anchor: IntRect, area: IntRect): PetSide {
    val left = anchor.left - area.left
    val right = area.right - anchor.right
    return PetSide(right >= left, maxOf(left, right))
}

private fun rect(x: Int, y: Int, width: Int, height: Int) = IntRect(x, y, x + width, y + height)
