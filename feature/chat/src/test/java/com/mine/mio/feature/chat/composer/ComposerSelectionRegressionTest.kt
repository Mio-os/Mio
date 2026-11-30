package com.mine.mio.feature.chat.composer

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
    fun `compression wheel mode and legacy trigger round-trip cleanly`() {
        val entries = com.mine.mio.core.designsystem.component.CompressWheels.modeEntries("触顶压缩", "预压缩")
        assertEquals(listOf("触顶压缩", "预压缩"), entries)
        assertEquals(0, com.mine.mio.core.designsystem.component.CompressWheels.modeIndex(false))
        assertEquals(1, com.mine.mio.core.designsystem.component.CompressWheels.modeIndex(true))
        assertFalse(com.mine.mio.core.designsystem.component.CompressWheels.modeIsPrecompact(0))
        assertTrue(com.mine.mio.core.designsystem.component.CompressWheels.modeIsPrecompact(1))
        val legacyIdx = com.mine.mio.core.designsystem.component.CompressWheels.triggerIndex(0)
        assertEquals(
            com.mine.mio.core.model.DEFAULT_COMPRESS_TRIGGER_PERCENT,
            com.mine.mio.core.designsystem.component.CompressWheels.triggerValue(legacyIdx),
        )
    }
}
