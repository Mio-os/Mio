package com.mine.mio.feature.chat.message

import androidx.compose.foundation.text.selection.SelectionState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.IntOffset
import com.mine.mio.core.model.ChatMessage
import java.util.concurrent.atomic.AtomicLong

private val SelectionOwnerIds = AtomicLong()

internal sealed interface MessageInteraction {
    class Menu(val rowKey: String, val anchor: IntOffset, val windowPoint: Offset) : MessageInteraction

    class Selecting(val message: ChatMessage, val menu: Menu, val body: MessageSelectionBody) : MessageInteraction {
        val selectionId = SelectionOwnerIds.incrementAndGet()
        val start = InlineSelectionStart(menu.windowPoint)
        var textRegistrationRevision by mutableIntStateOf(0)
            private set
        private var wholeSelection by mutableStateOf<List<AnnotatedString>?>(null)

        fun textRegistrationChanged() { textRegistrationRevision++ }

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
    val htmlEnabled: Boolean = false,
    val canonicalText: String? = null,
)

internal val MessageSelectionBody.canSelect: Boolean
    get() = canonicalText?.isNotBlank() ?: parts.any(String::isNotBlank)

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
