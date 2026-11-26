package com.mine.mio.feature.chat.message.run

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.audio.TtsPlaybackPhase
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.MessageSource
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.message.CanonicalSelectionDocument
import com.mine.mio.feature.chat.message.EventTriggerCard
import com.mine.mio.feature.chat.message.MessageBubbleContent
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.MessageSelectionBody
import com.mine.mio.feature.chat.message.copyTextToClipboard
import com.mine.mio.feature.chat.message.copyableText
import com.mine.mio.feature.chat.message.document.ChatDocument
import com.mine.mio.feature.chat.message.document.DocumentId
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.hasCopyableText
import com.mine.mio.feature.chat.message.parts.FlowProcessRow
import com.mine.mio.feature.chat.message.parts.LocalBodyStreaming
import com.mine.mio.feature.chat.message.parts.LocalFullReplyBody
import com.mine.mio.feature.chat.message.parts.MessagePartBlock
import com.mine.mio.feature.chat.message.parts.groupMessageParts
import com.mine.mio.feature.chat.message.parts.richtext.MarkdownBlockGap

private val RunSectionGap = 8.dp

@Composable
internal fun RunBubbleBody(
    run: ConversationItem.AgentRun,
    sessionId: String,
    rawMessages: Map<String, ChatMessage>,
    documents: Map<DocumentId, ChatDocument>,
    liveReleasedTexts: Map<DocumentId, String>,
    canonicalSelection: Map<DocumentId, CanonicalSelectionDocument>,
    selectionBodies: Map<String, MessageSelectionBody>,
    collapseState: RunCollapseState,
    config: MessageDisplayConfig,
    actions: RunMessageActions,
    readOnly: Boolean,
    ttsPhase: TtsPlaybackPhase?,
    onListen: ((String) -> Unit)?,
) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(RunSectionGap)) {
        run.triggerMessage?.let { trigger -> DisableSelection { EventTriggerCard(trigger, config) } }
        run.flowExecution?.let { flow -> DisableSelection { FlowProcessRow(flow) } }
        run.segments.forEachIndexed { index, segment ->
            key(segment.message.id, index) {
                when (segment) {
                    is RunSegment.MidRunInput -> MidRunInputRow(segment.message, config)
                    is RunSegment.AssistantSegment -> AssistantSegmentView(
                        runItemKey = run.itemKey,
                        segment = segment,
                        rawMessage = rawMessages[segment.message.id] ?: segment.message,
                        sessionId = sessionId,
                        documents = documents,
                        liveReleasedTexts = liveReleasedTexts,
                        canonicalSelection = canonicalSelection,
                        selectionBody = selectionBodies[segment.message.id],
                        collapseState = collapseState,
                        config = config,
                        actions = actions,
                        readOnly = readOnly,
                        ttsPhase = ttsPhase,
                        onListen = onListen,
                    )
                }
            }
        }
    }
}

@Composable
private fun MidRunInputRow(message: ChatMessage, config: MessageDisplayConfig) {
    DisableSelection {
        if (message.source != MessageSource.USER) {
            EventTriggerCard(message, config)
        } else {
            val text = remember(message.parts) { message.parts.copyableText() }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Text(
                    text = stringResource(R.string.chat_run_mid_input),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.textColors.tertiary,
                )
                if (text.isNotBlank()) {
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.textColors.secondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun AssistantSegmentView(
    runItemKey: String,
    segment: RunSegment.AssistantSegment,
    rawMessage: ChatMessage,
    sessionId: String,
    documents: Map<DocumentId, ChatDocument>,
    liveReleasedTexts: Map<DocumentId, String>,
    canonicalSelection: Map<DocumentId, CanonicalSelectionDocument>,
    selectionBody: MessageSelectionBody?,
    collapseState: RunCollapseState,
    config: MessageDisplayConfig,
    actions: RunMessageActions,
    readOnly: Boolean,
    ttsPhase: TtsPlaybackPhase?,
    onListen: ((String) -> Unit)?,
) {
    val message = segment.message
    val context = LocalContext.current
    val copy = remember(context, rawMessage.parts) { { copyTextToClipboard(context, rawMessage.parts.copyableText()) } }
    val retry = remember(message.id, actions.onRegenerate) { { actions.onRegenerate(message.id) } }
    val listen = remember(rawMessage.parts, onListen) { onListen?.let { play -> { play(rawMessage.parts.copyableText()) } } }
    val listenPhase = ttsPhase?.takeIf { rawMessage.parts.any(ChatMessagePart::hasCopyableText) }
    val blocks = remember(message.parts) { message.parts.groupMessageParts() }

    CompositionLocalProvider(
        LocalBodyStreaming provides segment.isLive,
        LocalFullReplyBody provides true,
    ) {
        MessageBubbleContent(
            message = rawMessage,
            displayedParts = message.parts,
            enabled = !segment.isLive,
            readOnly = readOnly,
            config = config,
            ttsPhase = listenPhase,
            onCopy = copy,
            onRetry = retry,
            onListen = listen,
            onExpandEdit = actions.onExpandEdit,
            onEdit = actions.onEdit,
            onDelete = actions.onDelete,
            rowKeyOverride = "$runItemKey:${message.id}",
            selectionBodyOverride = selectionBody,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(MarkdownBlockGap),
            ) {
                blocks.forEach { block ->
                    key(message.id, block.entryKey) {
                        when (block) {
                            is MessagePartBlock.ThinkingBlock -> ProcessSectionBlock(
                                messageId = message.id,
                                block = block,
                                collapseState = collapseState,
                                config = config,
                            )
                            is MessagePartBlock.ContentBlock -> AssistantContentPart(
                                message = message,
                                part = block.part,
                                partIndex = block.partIndex,
                                partKey = segment.partKeys.getOrElse(block.partIndex) { PartKey.Body(block.partIndex) },
                                sessionId = sessionId,
                                documents = documents,
                                liveReleasedTexts = liveReleasedTexts,
                                canonicalSelection = canonicalSelection,
                                config = config,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun RunBubbleBodyPreview() {
    MioTheme {
        val msg = ChatMessage(
            id = "a1",
            role = ChatRole.Assistant,
            parts = listOf(
                ChatMessagePart.Thinking("先查依赖……", createdAt = 1000L, finishedAt = 2500L),
                ChatMessagePart.Tool("read_file", "ok", arguments = "{\"path\":\"a.kt\"}"),
                ChatMessagePart.Text("已定位并修复完成。"),
            ),
        )
        val run = projectConversationItems(listOf(msg)).first() as ConversationItem.AgentRun
        RunBubbleBody(
            run = run,
            sessionId = "s1",
            rawMessages = mapOf(msg.id to msg),
            documents = emptyMap(),
            liveReleasedTexts = emptyMap(),
            canonicalSelection = emptyMap(),
            selectionBodies = emptyMap(),
            collapseState = RunCollapseState(),
            config = MessageDisplayConfig(),
            actions = RunMessageActions({}, { _, _ -> }, {}, { _, _ -> }),
            readOnly = false,
            ttsPhase = null,
            onListen = null,
        )
    }
}
