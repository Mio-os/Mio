package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.audio.TtsPlaybackPhase
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.FlowExecution
import com.mine.mio.core.model.MessageSource
import com.mine.mio.feature.chat.message.document.PartKeyMapper
import com.mine.mio.feature.chat.message.parts.LocalBodyStreaming
import com.mine.mio.feature.chat.message.parts.LocalFullReplyBody
import com.mine.mio.feature.chat.message.parts.LocalMessageSurfaceVisible
import com.mine.mio.feature.chat.message.parts.TextPart
import com.mine.mio.feature.chat.message.parts.richtext.DocumentBlockView
import com.mine.mio.feature.chat.message.parts.richtext.MarkdownBlockGap
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.ProvideRichContentContext
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.richPartIndex
import com.mine.mio.feature.chat.message.presentation.ChatRow
import com.mine.mio.feature.chat.message.presentation.RowContentType
import com.mine.mio.feature.chat.message.presentation.RowPayload
import com.mine.mio.feature.chat.message.presentation.SurfaceRole
import com.mine.mio.feature.chat.message.presentation.rowContentPlaced

private val FlatBodyVerticalInset = 10.dp
private val FlatStepGap = 2.dp

// The list owns source projection, selection documents, process expansion and outer material.
// This row only renders the exact delivered payload using the existing product components.
@Composable
internal fun FlatMessageRow(
    row: ChatRow, message: ChatMessage, displayedParts: List<ChatMessagePart>, config: MessageDisplayConfig,
    streaming: Boolean, versions: List<String>?, actions: FlatMessageActions, modifier: Modifier = Modifier,
    surging: Boolean = false, ttsPhase: TtsPlaybackPhase? = null, onListen: ((String) -> Unit)? = null,
    flowRun: FlowExecution? = null, processSteps: List<ChatMessagePart> = emptyList(),
    processExpanded: Boolean = false, onProcessToggle: () -> Unit = {}, processVisible: Boolean = true,
    selectionBody: MessageSelectionBody? = null, readOnly: Boolean = false, partIndex: Int = -1,
) {
    val context = LocalContext.current
    val copy = remember(context, message.parts) { { copyTextToClipboard(context, message.parts.copyableText()) } }
    val retry = remember(message.id, actions.onRegenerate) { { actions.onRegenerate(message.id) } }
    val listen = remember(message.parts, onListen) { onListen?.let { play -> { play(message.parts.copyableText()) } } }
    val listenPhase = ttsPhase?.takeIf { message.parts.any { part -> part.hasCopyableText() } }
    val payload = row.payload
    if (payload is RowPayload.ChromePayload) {
        val chromeModifier = flatRowInsets(row, message.role, modifier)
        FlatMessageChrome(payload.tag, message, displayedParts, config, streaming, versions, actions, copy, retry,
            listenPhase, listen, chromeModifier, surging, readOnly, flowRun, processSteps, processExpanded, onProcessToggle)
        return
    }
    if (!processVisible || message.role == ChatRole.User && message.source != MessageSource.USER) return
    if (payload is RowPayload.PartPayload && !flatPartHasContent(payload.part, processSteps)) return
    val rawIndex = remember(row.key.partKey, displayedParts, partIndex) {
        if (partIndex >= 0) partIndex else PartKeyMapper.map(displayedParts).indexOfFirst { it.first == row.key.partKey }.coerceAtLeast(0)
    }
    val color = if (message.role == ChatRole.User) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    CompositionLocalProvider(LocalReadPart provides ReadPart(message.id, rawIndex),
        LocalBodyStreaming provides streaming, LocalFullReplyBody provides true,
        LocalMessageSurfaceVisible provides config.messageBubble, LocalContentColor provides color) {
        Box(flatRowInsets(row, message.role, modifier)) {
            MessageBubbleContent(message, displayedParts, enabled = !streaming, readOnly = readOnly, config = config,
                ttsPhase = listenPhase, onCopy = copy, onRetry = retry, onListen = listen,
                onExpandEdit = actions.onExpandEdit, onEdit = actions.onEdit, onDelete = actions.onDelete,
                rowKeyOverride = row.key.toString(), selectionBodyOverride = selectionBody) {
                ProvideRichContentContext(message.id, richPartIndex(row.key.partKey, rawIndex),
                    config.mermaidEnabled) {
                    when (payload) {
                        is RowPayload.DocumentBlockPayload -> DocumentBlockView(payload.block, config.hazeState)
                        is RowPayload.PlainTextPayload -> TextPart(payload.text, hazeState = config.hazeState,
                            markdownEnabled = false, latexEnabled = config.latexEnabled, htmlEnabled = config.htmlEnabled)
                        is RowPayload.PartPayload -> FlatMessagePart(payload.part, rawIndex, message.id,
                            message.role, displayedParts, config, processSteps)
                        is RowPayload.ChromePayload -> Unit
                    }
                }
            }
        }
    }
}

@Composable
private fun flatRowInsets(row: ChatRow, role: ChatRole, modifier: Modifier): Modifier {
    val decoration = row.decoration
    val entry = LocalStreamBlockEntry.current
    val source = row.key to row.payloadRevision
    if (decoration.surfaceRole == SurfaceRole.NONE) return modifier.streamBlockEntry(entry).rowContentPlaced(source)
    val user = role == ChatRole.User
    val top = if (decoration.isFirstInSurface) {
        if (user) Dimens.spacingM else FlatBodyVerticalInset
    } else if ("/continuation:" in row.key.subSlotId) 0.dp
    else if (row.contentType == RowContentType.THINKING || row.contentType == RowContentType.TOOL_ITEM) FlatStepGap else MarkdownBlockGap
    val bottom = if (decoration.isLastInSurface) {
        if (user) Dimens.spacingM else FlatBodyVerticalInset
    } else 0.dp
    // The surface edge exists independently of a new row's staged content. Moving the last
    // edge between logical rows therefore never removes the old inset for an empty frame.
    return modifier.then(if (user) Modifier.messageSurfaceWidth(row) else Modifier.fillMaxWidth()).padding(bottom = bottom)
        .streamBlockEntry(entry).rowContentPlaced(source)
        .padding(start = Dimens.spacingM, end = Dimens.spacingM, top = top)
}

@Preview
@Composable
private fun FlatMessageRowPreview() {
    com.mine.mio.core.designsystem.theme.MioTheme {
        val part = ChatMessagePart.Text("正文按已交付行呈现")
        val message = ChatMessage("preview", ChatRole.Assistant, listOf(part))
        val row = ChatRow(
            com.mine.mio.feature.chat.message.presentation.RowKey("preview",
                com.mine.mio.feature.chat.message.document.PartKey.Body(0), "body"),
            RowContentType.PARAGRAPH, 1, com.mine.mio.feature.chat.message.document.SourceSpan(0, part.content.length),
            com.mine.mio.feature.chat.message.presentation.GroupDecoration("preview", SurfaceRole.ASSISTANT_BODY, 0, true, true),
            RowPayload.PlainTextPayload(part.content),
        )
        FlatMessageRow(row, message, message.parts, MessageDisplayConfig(), false, null,
            FlatMessageActions({}, { _, _ -> }, {}, { _, _ -> }))
    }
}
