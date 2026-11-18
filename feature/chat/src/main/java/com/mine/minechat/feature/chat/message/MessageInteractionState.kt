package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.text.selection.SelectionState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.IntOffset

internal sealed interface MessageInteraction {
    class Menu(val rowKey: String, val anchor: IntOffset) : MessageInteraction

    class Selecting(val body: MessageSelectionBody) : MessageInteraction {
        val selection = SelectionState()
    }
}

internal data class MessageSelectionBody(
    val parts: List<String>,
    val markdownEnabled: Boolean,
    val htmlEnabled: Boolean,
)

@Stable
internal class MessageInteractionState {
    var active: MessageInteraction? by mutableStateOf(null)
        private set

    fun open(rowKey: String, anchor: IntOffset) {
        active = MessageInteraction.Menu(rowKey, anchor)
    }

    fun select(menu: MessageInteraction.Menu, body: MessageSelectionBody) {
        if (active === menu) active = MessageInteraction.Selecting(body)
    }

    fun close(owner: MessageInteraction) {
        if (active !== owner) return
        active = null
    }
}

internal val LocalMessageInteraction = staticCompositionLocalOf<MessageInteractionState?> { null }
internal val LocalMessageHandlesCodeLongPress = staticCompositionLocalOf { false }
internal val LocalSelectingMessageBody = staticCompositionLocalOf { false }
