package com.mine.mio.feature.chat.message.run

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.A2uiActionBus
import com.mine.mio.feature.chat.message.CanonicalSelectionDocument
import com.mine.mio.feature.chat.message.InlineNonBodyContent
import com.mine.mio.feature.chat.message.LocalCanonicalSelectionDocument
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.document.ChatDocument
import com.mine.mio.feature.chat.message.document.DocumentId
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.parts.A2uiCard
import com.mine.mio.feature.chat.message.parts.A2uiCardHost
import com.mine.mio.feature.chat.message.parts.A2uiCardHostRegistry
import com.mine.mio.feature.chat.message.parts.DocumentAttachment
import com.mine.mio.feature.chat.message.parts.FoldHeader
import com.mine.mio.feature.chat.message.parts.FoldStepItem
import com.mine.mio.feature.chat.message.parts.ImageAttachment
import com.mine.mio.feature.chat.message.parts.LocalProcessStepExpansion
import com.mine.mio.feature.chat.message.parts.McpAppCard
import com.mine.mio.feature.chat.message.parts.MessagePartBlock
import com.mine.mio.feature.chat.message.parts.NativeSearchSources
import com.mine.mio.feature.chat.message.parts.ReplyImageAttachment
import com.mine.mio.feature.chat.message.parts.RevealBox
import com.mine.mio.feature.chat.message.parts.SummaryBlock
import com.mine.mio.feature.chat.message.parts.TextPart
import com.mine.mio.feature.chat.message.parts.a2uiOrdinals
import com.mine.mio.feature.chat.message.parts.isReplyImage
import com.mine.mio.feature.chat.message.parts.pairToolImages
import com.mine.mio.feature.chat.message.parts.rememberManualExpansion
import com.mine.mio.feature.chat.message.parts.richtext.DocumentBlockView
import com.mine.mio.feature.chat.message.parts.richtext.MarkdownBlockGap
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.ProvideRichContentContext
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.richPartIndex
import com.mine.mio.feature.chat.message.parts.segmentActivityOf
import org.koin.compose.koinInject

private val RunStepGap = 2.dp
private val RunReplyImageGap = 0.dp

@Composable
internal fun ProcessSectionBlock(
    messageId: String,
    block: MessagePartBlock.ThinkingBlock,
    collapseState: RunCollapseState,
    config: MessageDisplayConfig,
) {
    val processKey = "$messageId:proc:${block.entryKey}"
    val expanded = collapseState.isProcessExpanded(processKey)
    val expansion = rememberManualExpansion()
    val activity = remember(block.steps) { segmentActivityOf(block.steps) }
    val chainSteps = remember(block.steps) { pairToolImages(block.steps) }

    DisableSelection {
        Column(modifier = Modifier.fillMaxWidth()) {
            FoldHeader(
                activity = activity,
                expanded = expanded,
                onToggle = {
                    expansion.toggle(expanding = !expanded)
                    collapseState.toggleProcess(processKey)
                },
            )
            RevealBox(visible = expanded, releaseWhenClosed = true, expansion = expansion) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = RunStepGap),
                    verticalArrangement = Arrangement.spacedBy(RunStepGap),
                ) {
                    chainSteps.forEachIndexed { idx, step ->
                        val stepKey = "$processKey:step:$idx"
                        key(stepKey) {
                            CompositionLocalProvider(LocalProcessStepExpansion provides collapseState.stepState(stepKey)) {
                                FoldStepItem(step, config.hazeState)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AssistantContentPart(
    message: ChatMessage,
    part: ChatMessagePart,
    partIndex: Int,
    partKey: PartKey,
    sessionId: String,
    documents: Map<DocumentId, ChatDocument>,
    liveReleasedTexts: Map<DocumentId, String>,
    canonicalSelection: Map<DocumentId, CanonicalSelectionDocument>,
    config: MessageDisplayConfig,
) {
    val docId = DocumentId(sessionId, message.id, partKey)
    ProvideRichContentContext(message.id, richPartIndex(partKey, partIndex), config.mermaidEnabled) {
        when (part) {
            is ChatMessagePart.Text -> {
                val doc = documents[docId]
                val canonical = canonicalSelection[docId]
                val plainText = liveReleasedTexts[docId] ?: part.content
                CompositionLocalProvider(LocalCanonicalSelectionDocument provides canonical) {
                    if (doc != null && doc.blocks.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(MarkdownBlockGap)) {
                            doc.blocks.forEach { docBlock ->
                                key(docBlock.blockId) {
                                    DocumentBlockView(docBlock, config.hazeState)
                                }
                            }
                        }
                    } else if (plainText.isNotEmpty()) {
                        TextPart(
                            content = plainText,
                            hazeState = config.hazeState,
                            markdownEnabled = false,
                            latexEnabled = config.latexEnabled,
                            htmlEnabled = config.htmlEnabled,
                        )
                    }
                }
            }
            is ChatMessagePart.Image -> InlineNonBodyContent {
                if (part.isReplyImage()) ReplyImageAttachment(part, RunReplyImageGap)
                else ImageAttachment(part.url, userAttachment = false)
            }
            is ChatMessagePart.Document -> InlineNonBodyContent { DocumentAttachment(part.url, part.fileName) }
            is ChatMessagePart.WebSearch -> InlineNonBodyContent { NativeSearchSources(part.report) }
            is ChatMessagePart.McpApp -> InlineNonBodyContent { McpAppCard(part) }
            is ChatMessagePart.A2ui -> RunA2uiPart(part, partIndex, message.id, message.parts, config)
            is ChatMessagePart.Summary -> SummaryBlock(part, config)
            is ChatMessagePart.Deliverable -> Unit
            is ChatMessagePart.Thinking, is ChatMessagePart.Tool -> Unit
        }
    }
}

@Composable
private fun RunA2uiPart(
    part: ChatMessagePart.A2ui,
    rawIndex: Int,
    messageId: String,
    displayedParts: List<ChatMessagePart>,
    config: MessageDisplayConfig,
) {
    val app = LocalContext.current.applicationContext
    val bus = koinInject<A2uiActionBus>()
    val registry = koinInject<A2uiCardHostRegistry>()
    val host = remember(registry, messageId) { registry.hostOf(messageId) { A2uiCardHost(app, bus) } }
    val ordinal = remember(displayedParts, rawIndex) { displayedParts.a2uiOrdinals()[rawIndex] ?: 0 }
    InlineNonBodyContent { A2uiCard(part, rawIndex, ordinal, host, config.hazeState) }
}
