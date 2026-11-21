package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.text.selection.SelectionState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.IntOffset
import com.mine.minechat.core.model.ChatMessage

internal sealed interface MessageInteraction {
    class Menu(val rowKey: String, val anchor: IntOffset, val windowPoint: Offset) : MessageInteraction

    class Selecting(val message: ChatMessage, val menu: Menu, val body: MessageSelectionBody) : MessageInteraction {
        val start = InlineSelectionStart(menu.windowPoint)
        private var wholeSelection by mutableStateOf<List<AnnotatedString>?>(null)

        fun selectAll(selection: SelectionState) {
            selection.selectAll()
            wholeSelection = selection.selectedTexts
        }

        fun isWhole(selection: SelectionState): Boolean = wholeSelection === selection.selectedTexts

        fun observeSelection(selected: List<AnnotatedString>) {
            if (wholeSelection !== selected) wholeSelection = null
        }
    }
}

internal data class MessageSelectionBody(
    val parts: List<String>,
    val markdownEnabled: Boolean,
    val latexEnabled: Boolean,
)

@Stable
internal class MessageInteractionState {
    val selection = SelectionState()
    var active: MessageInteraction? by mutableStateOf(null)
        private set

    fun open(rowKey: String, anchor: IntOffset, windowPoint: Offset) {
        if (active is MessageInteraction.Selecting) selection.clear()
        active = MessageInteraction.Menu(rowKey, anchor, windowPoint)
    }

    fun select(menu: MessageInteraction.Menu, message: ChatMessage, body: MessageSelectionBody) {
        if (active === menu) active = MessageInteraction.Selecting(message, menu, body)
    }

    fun close(owner: MessageInteraction) {
        if (active !== owner) return
        if (owner is MessageInteraction.Selecting) selection.clear()
        active = null
    }
}

internal val LocalMessageInteraction = staticCompositionLocalOf<MessageInteractionState?> { null }
internal val LocalMessageHandlesCodeLongPress = staticCompositionLocalOf { false }
