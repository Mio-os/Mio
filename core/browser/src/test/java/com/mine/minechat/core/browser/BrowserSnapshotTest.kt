package com.mine.minechat.core.browser

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class BrowserSnapshotTest {
    private val page = BrowserSnapshot(
        "doc-a", "https://example.com", "Form", listOf(
            BrowserElement(1, "button", "Save", "Address", "covered", disabled = false, manual = false),
            BrowserElement(2, "button", "Save", "Profile", "visible", disabled = true, manual = false),
            BrowserElement(3, "input", "Street", "Address", "offscreen", disabled = false, manual = false),
        ), 0,
    )

    @Test
    fun `visible matches precede covered controls and disabled state is retained`() {
        val matches = page.filtered("SaVE", "button").toList()
        assertEquals(listOf(2, 1), matches.map { it.id })
        assertEquals(true, matches.first().disabled)
    }

    @Test
    fun `only loaded scope includes offscreen controls`() {
        assertEquals(emptyList<BrowserElement>(), page.filtered(kind = "input").toList())
        assertEquals(3, page.filtered(kind = "input", region = "address", loaded = true).single().id)
    }

    @Test
    fun `same number in a new document produces a different reference`() {
        assertEquals("doc-a:2", page.reference(2))
        assertEquals("doc-b:2", page.copy(documentId = "doc-b").reference(2))
    }
}
