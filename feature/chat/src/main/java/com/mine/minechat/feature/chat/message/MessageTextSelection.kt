package com.mine.minechat.feature.chat.message

import android.content.ClipData
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuDropdownProvider
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.SelectionState
import androidx.compose.foundation.text.selection.rememberSelectionState
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import com.mine.minechat.feature.chat.R
import kotlinx.coroutines.flow.first

internal const val ReasoningSeparator = "minechat.reasoning.sourceSeparator"

@Composable
internal fun ExplicitMessageSelection(
    owner: MessageInteraction.Selecting?,
    onClose: (MessageInteraction) -> Unit,
    content: @Composable () -> Unit,
) {
    val latestContent by rememberUpdatedState(content)
    // Move the existing content so folding, rich blocks and horizontal code scroll keep their state.
    val body = remember { movableContentOf { latestContent() } }
    if (owner == null) {
        body()
        return
    }

    val selection = owner.selection
    var placed by remember(owner) { mutableStateOf(false) }
    LaunchedEffect(owner) {
        snapshotFlow { placed }.first { it }
        selection.extendSelectionByWord()
        snapshotFlow { selection.hasSelectedText() }.first { it }
        snapshotFlow { selection.hasSelectedText() }.first { !it }
        onClose(owner)
    }
    CompositionLocalProvider(
        LocalTextContextMenuToolbarProvider provides null,
        LocalTextContextMenuDropdownProvider provides null,
    ) {
        MessageSelectionClipboard(selection) {
            SelectionContainer(state = selection, modifier = Modifier.onGloballyPositioned { placed = true }) {
                body()
            }
        }
    }
}

@Composable
internal fun MessageSelectionOverlay(
    state: MessageInteractionState,
    listState: LazyListState,
    modifier: Modifier,
) {
    val owner = state.active ?: return
    LaunchedEffect(listState, owner) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.any { it.key == owner.rowKey } }.first { !it }
        state.close(owner)
    }
    if (owner !is MessageInteraction.Selecting) return

    if (LocalOnBackPressedDispatcherOwner.current != null) {
        BackHandler { state.close(owner) }
    }
    val hasText by remember(owner) { derivedStateOf { owner.selection.hasSelectedText() } }
    if (!hasText) return

    val context = LocalContext.current
    FilledTonalButton(
        modifier = modifier,
        onClick = {
            selectedMessageText(owner.selection.selectedTexts)?.let { copyTextToClipboard(context, it) }
            state.close(owner)
        },
    ) {
        Text(stringResource(R.string.chat_message_copy_selection))
    }
}

private fun SelectionState.hasSelectedText(): Boolean = selectedTexts.any { it.isNotEmpty() }

internal fun selectedMessageText(parts: List<AnnotatedString>): String? {
    if (parts.none { it.isNotEmpty() }) return null
    return reasoningSelectionText(parts) ?: parts.joinToString("\n") { it.text }
}

@Composable
internal fun MessageTextSelection(content: @Composable () -> Unit) {
    val selection = rememberSelectionState()
    MessageSelectionClipboard(selection) {
        SelectionContainer(state = selection, content = content)
    }
}

@Composable
private fun MessageSelectionClipboard(selection: SelectionState, content: @Composable () -> Unit) {
    val clipboard = LocalClipboard.current
    val copy = remember(clipboard, selection) {
        object : Clipboard by clipboard {
            override suspend fun setClipEntry(clipEntry: ClipEntry?) {
                val pieces = selection.selectedTexts
                val repaired = reasoningSelectionText(pieces)
                val data = clipEntry?.clipData
                val replacement = if (repaired != null && data?.itemCount == 1 &&
                    data.getItemAt(0).text?.toString() == pieces.joinToString("\n") { it.text }
                ) {
                    ClipEntry(ClipData.newPlainText(data.description.label, repaired))
                } else clipEntry
                clipboard.setClipEntry(replacement)
            }
        }
    }
    CompositionLocalProvider(LocalClipboard provides copy, content = content)
}

// SelectionContainer inserts an LF between selectables. Recover the source separator
// only at boundaries introduced by the reasoning layout.
internal fun reasoningSelectionText(parts: List<AnnotatedString>): String? {
    val separators = parts.drop(1).map { text ->
        text.getStringAnnotations(ReasoningSeparator, 0, text.length).firstOrNull()?.item
    }
    if (separators.none { it != null }) return null
    return buildString {
        append(parts.first().text)
        separators.forEachIndexed { index, separator ->
            append(separator ?: "\n")
            append(parts[index + 1].text)
        }
    }
}
