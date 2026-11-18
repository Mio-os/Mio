package com.mine.minechat.feature.chat.message

import androidx.compose.ui.unit.IntOffset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class MessageInteractionStateTest {
    @Test
    fun `selecting a message slice replaces its menu in one transition`() {
        val state = MessageInteractionState()
        val anchor = IntOffset(110, 42)
        state.open("message#read-Body-0-20", anchor)
        val menu = state.active as MessageInteraction.Menu
        assertEquals(anchor, menu.anchor)

        state.select(menu)
        val selecting = state.active as MessageInteraction.Selecting
        assertEquals(menu.rowKey, selecting.rowKey)
        state.close(menu)
        assertSame(selecting, state.active)
        state.close(selecting)
        assertNull(state.active)
    }

    @Test
    fun `disposing an older slice does not clear the new selection for the same message`() {
        val state = MessageInteractionState()
        state.open("message#read-Body-0-20", IntOffset.Zero)
        state.select(state.active as MessageInteraction.Menu)
        val previous = state.active as MessageInteraction.Selecting

        state.open("message#read-Body-0-30", IntOffset.Zero)
        state.select(state.active as MessageInteraction.Menu)
        val current = state.active as MessageInteraction.Selecting
        state.close(previous)

        assertSame(current, state.active)
        assertEquals("message#read-Body-0-30", state.active?.rowKey)
    }

    @Test
    fun `a dismissed menu cannot reopen selection after a newer menu takes over`() {
        val state = MessageInteractionState()
        state.open("first", IntOffset.Zero)
        val previous = state.active as MessageInteraction.Menu
        state.open("second", IntOffset.Zero)
        val current = state.active

        state.select(previous)

        assertSame(current, state.active)
    }
}
