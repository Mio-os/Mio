package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuDropdownProvider
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.SelectionState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.minechat.core.designsystem.theme.style.SurfaceSlot
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.message.parts.richtext.MarkdownParseCache
import com.mine.minechat.feature.chat.message.parts.richtext.MarkdownText
import com.mine.minechat.feature.chat.message.parts.richtext.loadMarkdownArtifact
import kotlinx.coroutines.flow.first

private val SelectionCloseIconSize = 20.dp

@Composable
internal fun MessageInteractionHost(state: MessageInteractionState, listState: LazyListState) {
    when (val owner = state.active) {
        is MessageInteraction.Menu -> LaunchedEffect(listState, owner) {
            snapshotFlow { listState.layoutInfo.visibleItemsInfo.any { it.key == owner.rowKey } }.first { !it }
            state.close(owner)
        }
        is MessageInteraction.Selecting -> Dialog(
            onDismissRequest = { state.close(owner) },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            MessageBodySelectionContent(owner.body, owner.selection, onDismiss = { state.close(owner) })
        }
        null -> Unit
    }
}

@Composable
internal fun MessageBodySelectionContent(body: MessageSelectionBody, selection: SelectionState, onDismiss: () -> Unit) {
    val style = LocalSurfaceEngine.current.surface(SurfaceSlot.FoldedBoxDialog, null)
    val context = LocalContext.current
    val cached = remember(body) {
        !body.markdownEnabled || body.parts.all { MarkdownParseCache.get(it, latex = false) != null }
    }
    val ready by produceState(cached, body) {
        if (!value) {
            body.parts.forEach { loadMarkdownArtifact(it, latex = false) }
            value = true
        }
    }
    var placed by remember(selection, body) { mutableStateOf(false) }
    val hasSelection by remember(selection) { derivedStateOf { selection.selectedTexts.any { it.isNotEmpty() } } }
    LaunchedEffect(placed, selection) {
        if (placed) selection.extendSelectionByWord()
    }
    Column(Modifier.fillMaxSize().padding(Dimens.spacingM).surface(style, MaterialTheme.shapes.large)) {
        MessageSelectionHeader(
            canSelect = placed,
            canCopy = hasSelection,
            onSelectAll = selection::selectAll,
            onCopy = {
                selectedMessageText(selection.selectedTexts)?.let {
                    copyTextToClipboard(context, it)
                    onDismiss()
                }
            },
            onDismiss = onDismiss,
        )
        if (ready) {
            MessageSelectableBody(body, selection, Modifier.weight(1f).onGloballyPositioned { placed = true })
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        }
    }
}

@Composable
private fun MessageSelectionHeader(
    canSelect: Boolean,
    canCopy: Boolean,
    onSelectAll: () -> Unit,
    onCopy: () -> Unit,
    onDismiss: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = Dimens.spacingS), verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.chat_message_select_text),
            modifier = Modifier.weight(1f).padding(start = Dimens.spacingS),
            style = MaterialTheme.typography.titleSmall,
        )
        TextButton(enabled = canSelect, onClick = onSelectAll) { Text(stringResource(R.string.chat_message_select_all)) }
        TextButton(enabled = canCopy, onClick = onCopy) { Text(stringResource(R.string.chat_message_copy_selection)) }
        IconButton(onClick = onDismiss) {
            Icon(AppIcons.Close, stringResource(R.string.chat_subagent_close), Modifier.size(SelectionCloseIconSize))
        }
    }
}

@Composable
private fun MessageSelectableBody(body: MessageSelectionBody, selection: SelectionState, modifier: Modifier) {
    CompositionLocalProvider(
        LocalTextContextMenuToolbarProvider provides null,
        LocalTextContextMenuDropdownProvider provides null,
        LocalSelectingMessageBody provides true,
        LocalMessageHandlesCodeLongPress provides true,
    ) {
        SelectionContainer(state = selection, modifier = modifier.fillMaxWidth()) {
            // One scrolling layout mounts all selectable Markdown nodes, including those outside the viewport.
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(Dimens.spacingM),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
            ) {
                body.parts.forEach { text ->
                    MarkdownText(
                        content = text,
                        markdownEnabled = body.markdownEnabled,
                        latexEnabled = false,
                        htmlEnabled = body.htmlEnabled,
                        paginate = false,
                    )
                }
            }
        }
    }
}

@Preview(showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun MessageBodySelectionPreview() {
    MineChatTheme {
        val body = remember { MessageSelectionBody(listOf("第一段正文。\n\n第二段正文。"), true, false) }
        MessageBodySelectionContent(body, remember { SelectionState() }, onDismiss = {})
    }
}
