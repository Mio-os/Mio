package com.mine.minechat.feature.pets.overlay

import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PetOverlayPlacementTest {
    private val area = IntRect(0, 32, 360, 760)
    private val button = IntSize(112, 48)

    @Test
    fun `half menu mirrors inward and avoids all four corners`() {
        for (top in listOf(32, 608)) {
            val left = petShortcutPositions(IntRect(8, top, 160, top + 152), area, button, 6, 24)
            val right = petShortcutPositions(IntRect(200, top, 352, top + 152), area, button, 6, 24)
            assertEquals(4, left.size)
            assertEquals(left.map { 360 - it.right }, right.map { it.left })
            assertTrue(left[1].left > left[0].left)
            assertTrue(right[1].right < right[0].right)
            (left + right).forEach { assertInside(area, it) }
        }
    }

    @Test
    fun `compact menu places four nonoverlapping targets in a short viewport`() {
        val short = IntRect(10, 20, 440, 180)
        val menu = petShortcutPositions(IntRect(10, 20, 150, 160), short, button, 6, 24)
        assertEquals(4, menu.size)
        assertTrue(menu.all { it.height >= 48 })
        assertEquals(menu[0].top, menu[1].top)
        assertTrue(menu[2].top >= menu[0].bottom)
        assertTrue(menu[1].left >= menu[0].right)
        menu.forEach { assertInside(short, it) }
    }

    @Test
    fun `keyboard limits the composer and preserves the pet and closing position`() {
        val pet = IntRect(192, 596, 344, 748)
        val anchor = PetAnchor(pet, area, displayBottom = 800)
        val size = IntSize(304, 180)
        val resting = petPanelPosition(anchor.pet, anchor.available(0), size, 8)
        val typing = petPanelPosition(anchor.pet, anchor.available(320), size, 8)
        assertEquals(area, anchor.available(0))
        assertEquals(480, anchor.available(320).bottom)
        assertInside(anchor.available(320), typing)
        assertEquals(pet, anchor.pet)
        assertEquals(resting, petPanelPosition(anchor.pet, anchor.available(0), size, 8))
    }

    @Test
    fun `panel uses the nearest clear side and respects obstructions`() {
        val viewport = IntRect(15, 34, 760, 512)
        val pet = IntRect(25, 52, 177, 204)
        val card = petPanelPosition(pet, viewport, IntSize(304, 180), 8)
        assertEquals(185, card.left)
        assertInside(viewport, card)
    }

    private fun assertInside(area: IntRect, target: IntRect) {
        assertTrue(target.left >= area.left && target.top >= area.top)
        assertTrue(target.right <= area.right && target.bottom <= area.bottom)
    }
}
