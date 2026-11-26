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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import com.mine.mio.core.model.ChatMessage
import kotlinx.coroutines.flow.first

@Composable
internal fun InlineSelectionBody(owner: MessageInteraction.Selecting?, rowKey: String, content: @Composable () -> Unit) {
    // The same body survives registrar changes, including its folds and inner scroll states.
    val currentContent by rememberUpdatedState(content)
    val body = remember { movableContentOf { currentContent() } }
    if (owner == null) {
        DisableSelection { body() }
    } else {
        val start = owner.start.takeIf { owner.menu.rowKey == rowKey }
        // A selection registrar must also see the rows outside the reading viewport.
        CompositionLocalProvider(com.mine.mio.core.contentui.render.LocalContentViewport provides null) {
            ContentSelectionStart(start) { body() }
        }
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
            if (LocalOnBackPressedDispatcherOwner.current != null) BackHandler { state.close(owner) }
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
