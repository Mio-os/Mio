package com.mine.mio.feature.chat.message

import com.mine.mio.core.contentui.selection.ContentSelectionStart
import com.mine.mio.core.contentui.selection.InlineSelectionStart
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import com.mine.mio.core.contentui.render.LocalContentViewport
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.model.ChatMessage
import kotlinx.coroutines.flow.first

// Whether an ancestor SelectionContainer is currently mounted around the chat timeline.
// Defaults to true for standalone callers; NativeMessageSelection provides false during idle scrolling.
internal val LocalSelectionContainerActive = compositionLocalOf { true }

// Whether selectable body text in this bubble may register with an active ancestor SelectionContainer.
// Stays true during idle scrolling (no SelectionContainer mounted) and for the selected bubble itself;
// flips to false ONLY on non-selected sibling bubbles while selection is active so only their text
// leaves wrap in DisableSelection while ProcessTriggerRow / SummaryBlock / attachments never re-mount.
internal val LocalBubbleSelectionEnabled = compositionLocalOf { true }

@Composable
internal fun InlineSelectionBody(owner: MessageInteraction.Selecting?, rowKey: String, content: @Composable () -> Unit) {
    val containerActive = LocalSelectionContainerActive.current
    val start = owner?.start?.takeIf { owner.menu.rowKey == rowKey }
    val targetViewport = if (owner != null) null else LocalContentViewport.current
    val selectionEnabled = !containerActive || owner != null
    // Keep a single composition branch for BOTH selected and sibling bubbles so neither loses
    // ProcessTriggerRow / SummaryBlock / inner-card state or shifts layout above the selected text.
    CompositionLocalProvider(
        LocalContentViewport provides targetViewport,
        LocalBubbleSelectionEnabled provides selectionEnabled,
    ) {
        ContentSelectionStart(start, content)
    }
}

@Composable
internal fun InlineNonBodyContent(content: @Composable () -> Unit) {
    if (LocalMessageInteraction.current == null) content() else DisableSelection(content)
}

@Composable
internal fun InlineSelectionLifecycle(state: MessageInteractionState, listState: LazyListState) {
    when (val owner = state.active) {
        is MessageInteraction.Menu -> LaunchedEffect(listState, owner) {
            snapshotFlow { listState.layoutInfo.visibleItemsInfo.any { it.key == owner.rowKey } }.first { !it }
            state.close(owner)
        }
        is MessageInteraction.Selecting -> {
            if (LocalOnBackPressedDispatcherOwner.current != null) {
                BackHandler(enabled = LocalNavForeground.current) { state.close(owner) }
            }
            LaunchedEffect(owner) {
                snapshotFlow { owner.start.placed }.first { it }
                // Let all Text nodes finish their global-position callbacks for this placement.
                withFrameNanos { }
                val selection = state.selection
                selection.startAt(owner.start)
                snapshotFlow { selection.selectedTexts }.first {
                    owner.observeSelection(it)
                    it.isEmpty()
                }
                state.close(owner)
            }
        }
        null -> Unit
    }
}

private fun SelectionState.startAt(start: InlineSelectionStart) {
    val range = start.findRange(getSelectableTexts())
    if (range != null) select(range) else extendSelectionByWord()
}

@Composable
internal fun KeepInlineSelectionOnCurrentMessage(state: MessageInteractionState, messages: List<ChatMessage>) {
    val current by rememberUpdatedState(messages)
    LaunchedEffect(state) {
        snapshotFlow {
            val owner = state.active as? MessageInteraction.Selecting
            owner?.takeIf { active -> current.none { it.id == active.message.id && it.parts == active.message.parts } }
        }.collect { stale -> stale?.let(state::close) }
    }
}
