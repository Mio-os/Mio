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
    fun `compression wheel precompact and trigger round-trip with off option`() {
        val preEntries = com.mine.mio.core.designsystem.component.CompressWheels.precompactEntries("关闭")
        assertEquals("关闭", preEntries.first())
        assertEquals("30%", preEntries[1])
        assertEquals("90%", preEntries.last())
        assertEquals(0, com.mine.mio.core.designsystem.component.CompressWheels.precompactIndex(0))
        assertEquals(0, com.mine.mio.core.designsystem.component.CompressWheels.precompactValue(0))
        val pre50 = com.mine.mio.core.designsystem.component.CompressWheels.precompactIndex(50)
        assertEquals(50, com.mine.mio.core.designsystem.component.CompressWheels.precompactValue(pre50))

        val trigEntries = com.mine.mio.core.designsystem.component.CompressWheels.triggerEntries("关闭")
        assertEquals("关闭", trigEntries.first())
        assertEquals("50%", trigEntries[1])
        assertEquals("95%", trigEntries.last())
        assertEquals(0, com.mine.mio.core.designsystem.component.CompressWheels.triggerIndex(0))
        assertEquals(0, com.mine.mio.core.designsystem.component.CompressWheels.triggerValue(0))
        val trig75 = com.mine.mio.core.designsystem.component.CompressWheels.triggerIndex(75)
        assertEquals(75, com.mine.mio.core.designsystem.component.CompressWheels.triggerValue(trig75))
    }
}
