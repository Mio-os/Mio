package com.mine.mio.feature.pets.overlay

import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PetOverlayPlacementTest {
    private val area = IntRect(0, 32, 360, 760)
    private val actionBar = IntSize(180, 48)

    @Test
    fun `task status is centered above the pet and respects the top system inset`() {
        val pet = IntRect(16, 255, 168, 407)
        val awayFromEdge = petStatusPosition(PetAnchor(pet, area, 800), IntSize(88, 30), 6)
        assertEquals(IntRect(48, 219, 136, 249), awayFromEdge)
        val nearTop = pet.copy(top = 36, bottom = 188)
        val clamped = petStatusPosition(PetAnchor(nearTop, area, 800), IntSize(88, 30), 6)
        assertEquals(area.top, clamped.top)
        assertInside(area, clamped)
    }

    @Test
    fun `action bar sits below the pet by default and flips above near the bottom edge`() {
        val mid = IntRect(100, 260, 252, 412)
        val below = petActionBarPosition(mid, area, actionBar, 8)
        assertEquals(mid.bottom + 8, below.top)
        assertInside(area, below)

        val nearBottom = IntRect(200, 600, 352, 752)
        val above = petActionBarPosition(nearBottom, area, actionBar, 8)
        assertEquals(nearBottom.top - 8 - actionBar.height, above.top)
        assertEquals(area.right, above.right)
        assertInside(area, above)
    }

    @Test
    fun `action bar clamps cleanly inside a tight viewport`() {
        val short = IntRect(10, 20, 200, 180)
        val bar = petActionBarPosition(IntRect(10, 20, 150, 160), short, actionBar, 6)
        assertEquals(actionBar.height, bar.height)
        assertInside(short, bar)
    }

    @Test
    fun `first visible position uses measured height and the keyboard endpoint`() {
        val pet = IntRect(192, 596, 344, 748)
        val anchor = PetAnchor(pet, area, displayBottom = 800)
        val size = IntSize(304, 180)
        val placement = PetInputPlacement()
        val provisional = placement.locate(pet, anchor.available(0), IntSize(304, 174), 8)
        val typing = placement.locate(pet, anchor.available(320), size, 8, restingArea = anchor.safe)
        placement.retain(typing)

        assertNotEquals(provisional.top, typing.top)
        assertEquals(180, typing.height)
        assertInside(anchor.available(320), typing)
        assertEquals(typing, placement.locate(pet, anchor.available(0), size, 8))
        assertEquals(pet, anchor.pet)
    }

    @Test
    fun `visible composer stays put when the keyboard leaves enough room on the original side`() {
        val pet = IntRect(16, 255, 168, 407)
        val size = IntSize(304, 170)
        val placement = PetInputPlacement()
        val initial = placement.locate(pet, area, size, 8)
        val typingArea = area.copy(bottom = 590)

        assertInside(typingArea, initial)
        assertNotEquals(initial, petPanelPosition(pet, typingArea, size, 8))
        assertEquals(initial, placement.locate(pet, typingArea, size, 8, restingArea = area))
        placement.retain(initial)
        assertEquals(initial, placement.locate(pet, typingArea, size, 8))
    }

    @Test
    fun `only overlap moves the composer and hiding the keyboard keeps the last position`() {
        val pet = IntRect(16, 255, 168, 407)
        val size = IntSize(304, 170)
        val placement = PetInputPlacement()
        val initial = placement.locate(pet, area, size, 8)
        placement.retain(initial)
        assertEquals(415, initial.top)

        for ((keyboardTop, expectedTop) in listOf(600 to 415, 580 to 410, 545 to 375, 500 to 330)) {
            val next = placement.locate(pet, area.copy(bottom = keyboardTop), size, 8)
            assertEquals(expectedTop, next.top)
            assertEquals(initial.left, next.left)
            placement.retain(next)
        }
        assertEquals(330, placement.locate(pet, area, size, 8).top)
    }

    @Test
    fun `composer only shrinks when the viewport cannot fit its measured height`() {
        val pet = IntRect(16, 255, 168, 407)
        val size = IntSize(304, 170)
        val placement = PetInputPlacement()
        placement.retain(placement.locate(pet, area, size, 8))
        val short = area.copy(bottom = 140)
        val next = placement.locate(pet, short, size, 8)

        assertEquals(short.height, next.height)
        assertInside(short, next)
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
