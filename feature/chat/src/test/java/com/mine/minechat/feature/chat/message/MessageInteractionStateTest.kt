package com.mine.minechat.feature.chat.message

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntOffset
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class MessageInteractionStateTest {
    private val first = ChatMessage("message", ChatRole.Assistant, listOf(ChatMessagePart.Text("first part")))
    private val fullBody = MessageSelectionBody(listOf("first part", "second part"), true, false)

    @Test
    fun `selecting a message slice replaces its menu in one transition`() {
        val state = MessageInteractionState()
        val anchor = IntOffset(110, 42)
        state.open("message#read-Body-0-20", anchor, Offset(12f, 7f))
        val menu = state.active as MessageInteraction.Menu
        assertEquals(anchor, menu.anchor)

        state.select(menu, first, fullBody)
        val selecting = state.active as MessageInteraction.Selecting
        assertEquals(fullBody, selecting.body)
        assertSame(first, selecting.message)
        assertSame(menu, selecting.menu)
        state.close(menu)
        assertSame(selecting, state.active)
        state.close(selecting)
        assertNull(state.active)
    }

    @Test
    fun `disposing an older slice does not clear the new selection for the same message`() {
        val state = MessageInteractionState()
        state.open("message#read-Body-0-20", IntOffset.Zero, Offset.Unspecified)
        state.select(state.active as MessageInteraction.Menu, first, fullBody)
        val previous = state.active as MessageInteraction.Selecting

        state.open("message#read-Body-0-30", IntOffset.Zero, Offset.Unspecified)
        val nextBody = fullBody.copy(parts = listOf("new selection body"))
        state.select(state.active as MessageInteraction.Menu, first, nextBody)
        val current = state.active as MessageInteraction.Selecting
        state.close(previous)

        assertSame(current, state.active)
        assertEquals(nextBody, current.body)
    }

    @Test
    fun `a dismissed menu cannot reopen selection after a newer menu takes over`() {
        val state = MessageInteractionState()
        state.open("first", IntOffset.Zero, Offset.Unspecified)
        val previous = state.active as MessageInteraction.Menu
        state.open("second", IntOffset.Zero, Offset.Unspecified)
        val current = state.active

        state.select(previous, first, fullBody)

        assertSame(current, state.active)
    }
}
