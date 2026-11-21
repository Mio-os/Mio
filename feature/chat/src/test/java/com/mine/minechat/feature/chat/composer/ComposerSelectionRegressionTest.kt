package com.mine.minechat.feature.chat.composer

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ComposerSelectionRegressionTest {
    @Test
    fun `deselecting removes identity and all selections can be cleared`() {
        val selected = mutableMapOf<String, Boolean>()
        toggleAttachmentSelection(selected, "image")
        toggleAttachmentSelection(selected, "document")
        toggleAttachmentSelection(selected, "image")
        assertEquals(setOf("document"), selected.keys)
        assertEquals(1, selected.size)
        toggleAttachmentSelection(selected, "document")
        assertTrue(selected.isEmpty())
        toggleAttachmentSelection(selected, "image")
        assertEquals(mapOf("image" to true), selected)
    }

    @Test
    fun `invalid compression drafts never execute saved values`() {
        for ((ratio, keep) in listOf("" to "40", "1" to "40", "101" to "40",
            "30" to "", "30" to "0", "30" to "91", "999999999999" to "40")) {
            assertFalse(compressDraftReady(ratio, keep, 30, 40), "$ratio / $keep")
        }
    }

    @Test
    fun `valid edits wait for persisted configuration before enabling execution`() {
        assertFalse(compressDraftReady("20", "50", 30, 40))
        assertFalse(compressDraftReady("20", "50", 20, 40))
        assertTrue(compressDraftReady("20", "50", 20, 50))
        assertTrue(compressDraftReady("2", "5", 2, 5))
        assertTrue(compressDraftReady("100", "90", 100, 90))
    }
}
