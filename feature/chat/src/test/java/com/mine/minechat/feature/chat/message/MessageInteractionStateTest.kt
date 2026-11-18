package com.mine.minechat.feature.chat.message

import androidx.compose.ui.unit.IntOffset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class MessageInteractionStateTest {
    private val fullBody = MessageSelectionBody(listOf("first part", "second part"), true, false)

    @Test
    fun `selecting a message slice replaces its menu in one transition`() {
        val state = MessageInteractionState()
        val anchor = IntOffset(110, 42)
        state.open("message#read-Body-0-20", anchor)
        val menu = state.active as MessageInteraction.Menu
        assertEquals(anchor, menu.anchor)

        state.select(menu, fullBody)
        val selecting = state.active as MessageInteraction.Selecting
        assertEquals(fullBody, selecting.body)
        state.close(menu)
        assertSame(selecting, state.active)
        state.close(selecting)
        assertNull(state.active)
    }

    @Test
    fun `disposing an older slice does not clear the new selection for the same message`() {
        val state = MessageInteractionState()
        state.open("message#read-Body-0-20", IntOffset.Zero)
        state.select(state.active as MessageInteraction.Menu, fullBody)
        val previous = state.active as MessageInteraction.Selecting

        state.open("message#read-Body-0-30", IntOffset.Zero)
        val nextBody = fullBody.copy(parts = listOf("new selection body"))
        state.select(state.active as MessageInteraction.Menu, nextBody)
        val current = state.active as MessageInteraction.Selecting
        state.close(previous)

        assertSame(current, state.active)
        assertEquals(nextBody, current.body)
    }

    @Test
    fun `a dismissed menu cannot reopen selection after a newer menu takes over`() {
        val state = MessageInteractionState()
        state.open("first", IntOffset.Zero)
        val previous = state.active as MessageInteraction.Menu
        state.open("second", IntOffset.Zero)
        val current = state.active

        state.select(previous, fullBody)

        assertSame(current, state.active)
    }
}
