package com.mine.mio.feature.chat.message

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.A2uiActionBus
import com.mine.mio.feature.chat.message.parts.A2uiCard
import com.mine.mio.feature.chat.message.parts.A2uiCardHost
import com.mine.mio.feature.chat.message.parts.A2uiCardHostRegistry
import com.mine.mio.feature.chat.message.parts.ChainStep
import com.mine.mio.feature.chat.message.parts.DocumentAttachment
import com.mine.mio.feature.chat.message.parts.FoldStepItem
import com.mine.mio.feature.chat.message.parts.ImageAttachment
import com.mine.mio.feature.chat.message.parts.McpAppCard
import com.mine.mio.feature.chat.message.parts.NativeSearchSources
import com.mine.mio.feature.chat.message.parts.SummaryBlock
import com.mine.mio.feature.chat.message.parts.ReplyImageAttachment
import com.mine.mio.feature.chat.message.parts.isReplyImage
import com.mine.mio.feature.chat.message.parts.TextPart
import com.mine.mio.feature.chat.message.parts.a2uiOrdinals
import com.mine.mio.feature.chat.message.parts.pairToolImages
import org.koin.compose.koinInject

private val FlatReplyImageGap = 0.dp

// Actual specialized renderers are shared with the old bubble; no flattened tool placeholder.
@Composable
internal fun FlatMessagePart(
    part: ChatMessagePart, rawIndex: Int, messageId: String, role: ChatRole,
    displayedParts: List<ChatMessagePart>, config: MessageDisplayConfig, processSteps: List<ChatMessagePart>,
) {
    when (part) {
        is ChatMessagePart.Thinking -> InlineNonBodyContent { FoldStepItem(ChainStep.Think(part), config.hazeState) }
        is ChatMessagePart.Tool -> {
            val images = remember(part, processSteps) {
                pairToolImages(processSteps).filterIsInstance<ChainStep.Tool>().firstOrNull {
                    if (part.toolCallId != null) it.part.toolCallId == part.toolCallId else it.part == part
                }?.images.orEmpty()
            }
            InlineNonBodyContent { FoldStepItem(ChainStep.Tool(part, images), config.hazeState) }
        }
        is ChatMessagePart.Image -> InlineNonBodyContent {
            if (part.isReplyImage()) ReplyImageAttachment(part, FlatReplyImageGap)
            else ImageAttachment(part.url, userAttachment = role == ChatRole.User)
        }
        is ChatMessagePart.Document -> InlineNonBodyContent { DocumentAttachment(part.url, part.fileName) }
        is ChatMessagePart.Summary -> SummaryBlock(part, config)
        is ChatMessagePart.WebSearch -> InlineNonBodyContent { NativeSearchSources(part.report) }
        is ChatMessagePart.McpApp -> InlineNonBodyContent { McpAppCard(part) }
        is ChatMessagePart.A2ui -> FlatA2uiPart(part, rawIndex, messageId, displayedParts, config)
        is ChatMessagePart.Deliverable -> Unit // One DeliverableBar in the footer owns these.
        is ChatMessagePart.Text -> TextPart(part.content, hazeState = config.hazeState, markdownEnabled = false,
            latexEnabled = config.latexEnabled, htmlEnabled = config.htmlEnabled)
    }
}

@Composable
private fun FlatA2uiPart(
    part: ChatMessagePart.A2ui, rawIndex: Int, messageId: String,
    displayedParts: List<ChatMessagePart>, config: MessageDisplayConfig,
) {
    val app = LocalContext.current.applicationContext
    val bus = koinInject<A2uiActionBus>()
    val registry = koinInject<A2uiCardHostRegistry>()
    val host = remember(registry, messageId) { registry.hostOf(messageId) { A2uiCardHost(app, bus) } }
    val ordinal = remember(displayedParts, rawIndex) { displayedParts.a2uiOrdinals()[rawIndex] ?: 0 }
    InlineNonBodyContent { A2uiCard(part, rawIndex, ordinal, host, config.hazeState) }
}

internal fun flatPartHasContent(part: ChatMessagePart, processSteps: List<ChatMessagePart>): Boolean {
    if (part is ChatMessagePart.Deliverable) return false
    if (part !is ChatMessagePart.Image) return true
    return pairToolImages(processSteps).filterIsInstance<ChainStep.Tool>().none { part in it.images }
}
