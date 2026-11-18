package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.text.selection.SelectionState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.IntOffset

internal sealed interface MessageInteraction {
    val rowKey: String

    class Menu(override val rowKey: String, val anchor: IntOffset) : MessageInteraction

    class Selecting(override val rowKey: String) : MessageInteraction {
        val selection = SelectionState()
    }
}

@Stable
internal class MessageInteractionState {
    var active: MessageInteraction? by mutableStateOf(null)
        private set

    fun open(rowKey: String, anchor: IntOffset) {
        (active as? MessageInteraction.Selecting)?.selection?.clear()
        active = MessageInteraction.Menu(rowKey, anchor)
    }

    fun select(menu: MessageInteraction.Menu) {
        if (active === menu) active = MessageInteraction.Selecting(menu.rowKey)
    }

    fun close(owner: MessageInteraction) {
        if (active !== owner) return
        (owner as? MessageInteraction.Selecting)?.selection?.clear()
        active = null
    }
}

internal val LocalMessageInteraction = staticCompositionLocalOf<MessageInteractionState?> { null }
internal val LocalMessageHandlesCodeLongPress = staticCompositionLocalOf { false }
