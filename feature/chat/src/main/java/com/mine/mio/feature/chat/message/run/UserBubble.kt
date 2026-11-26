package com.mine.mio.feature.chat.message.run

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.CanonicalSelectionDocument
import com.mine.mio.feature.chat.message.InlineNonBodyContent
import com.mine.mio.feature.chat.message.LocalCanonicalSelectionDocument
import com.mine.mio.feature.chat.message.MessageActions
import com.mine.mio.feature.chat.message.MessageBubbleContent
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.MessageHeader
import com.mine.mio.feature.chat.message.MessageSelectionBody
import com.mine.mio.feature.chat.message.copyTextToClipboard
import com.mine.mio.feature.chat.message.copyableText
import com.mine.mio.feature.chat.message.document.ChatDocument
import com.mine.mio.feature.chat.message.document.DocumentId
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.PartKeyMapper
import com.mine.mio.feature.chat.message.parts.DocumentAttachment
import com.mine.mio.feature.chat.message.parts.ImageAttachment
import com.mine.mio.feature.chat.message.parts.SummaryBlock
import com.mine.mio.feature.chat.message.parts.TextPart
import com.mine.mio.feature.chat.message.parts.respectMessageSurface
import com.mine.mio.feature.chat.message.parts.richtext.DocumentBlockView
import com.mine.mio.feature.chat.message.parts.richtext.MarkdownBlockGap

private val UserBubbleShape = RoundedCornerShape(16.dp)
private val UserHeaderGap = 8.dp
private val UserFooterGap = 2.dp
private const val UserFooterAnimMs = 220

@Composable
internal fun UserBubble(
    turn: ConversationItem.UserTurn,
    rawMessage: ChatMessage,
    sessionId: String,
    documents: Map<DocumentId, ChatDocument>,
    canonicalSelection: Map<DocumentId, CanonicalSelectionDocument>,
    selectionBody: MessageSelectionBody?,
    config: MessageDisplayConfig,
    actions: RunMessageActions,
    readOnly: Boolean,
    modifier: Modifier = Modifier,
) {
    val message = turn.message
    val context = LocalContext.current
    val copy = remember(context, rawMessage.parts) { { copyTextToClipboard(context, rawMessage.parts.copyableText()) } }
    val retry = remember(message.id, actions.onRegenerate) { { actions.onRegenerate(message.id) } }
    val style = LocalSurfaceEngine.current.surface(SurfaceSlot.UserBubble, config.hazeState).respectMessageSurface()
    val mapped = remember(message.parts) { PartKeyMapper.map(message.parts) }

    Column(modifier = modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        if (config.userAvatar) {
            MessageHeader(isUser = true, config = config, createdAt = message.createdAt, modelId = message.modelId)
            Spacer(Modifier.height(UserHeaderGap))
        }
        Surface(
            shape = UserBubbleShape,
            color = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.surface(style, UserBubbleShape, config.hazeState),
        ) {
            ProvideTextStyle(MaterialTheme.typography.bodyLarge) {
                Column(modifier = Modifier.padding(Dimens.spacingM)) {
                    MessageBubbleContent(
                        message = rawMessage,
                        displayedParts = message.parts,
                        enabled = true,
                        readOnly = readOnly,
                        config = config,
                        ttsPhase = null,
                        onCopy = copy,
                        onRetry = retry,
                        onListen = null,
                        onExpandEdit = actions.onExpandEdit,
                        onEdit = actions.onEdit,
                        onDelete = actions.onDelete,
                        rowKeyOverride = turn.itemKey,
                        selectionBodyOverride = selectionBody,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(MarkdownBlockGap)) {
                            for ((partKey, part) in mapped) {
                                if (partKey is PartKey.TransientBlank) continue
                                key(partKey) {
                                    UserPartView(part, DocumentId(sessionId, message.id, partKey), documents, canonicalSelection, config)
                                }
                            }
                        }
                    }
                }
            }
        }
        AnimatedVisibility(
            visible = !readOnly,
            enter = expandVertically(tween(UserFooterAnimMs), expandFrom = Alignment.Top) + fadeIn(tween(UserFooterAnimMs)),
            exit = shrinkVertically(tween(UserFooterAnimMs)) + fadeOut(tween(UserFooterAnimMs)),
            modifier = Modifier.padding(top = UserFooterGap),
        ) {
            MessageActions(message.id, rawMessage, turn.versions, copy, retry, actions.onSwipeVersion)
        }
    }
}

@Composable
private fun UserPartView(
    part: ChatMessagePart,
    docId: DocumentId,
    documents: Map<DocumentId, ChatDocument>,
    canonicalSelection: Map<DocumentId, CanonicalSelectionDocument>,
    config: MessageDisplayConfig,
) {
    when (part) {
        is ChatMessagePart.Text -> {
            val doc = documents[docId]
            CompositionLocalProvider(LocalCanonicalSelectionDocument provides canonicalSelection[docId]) {
                if (doc != null && doc.blocks.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(MarkdownBlockGap)) {
                        doc.blocks.forEach { block ->
                            key(block.blockId) { DocumentBlockView(block, config.hazeState) }
                        }
                    }
                } else {
                    TextPart(part.content, hazeState = config.hazeState, markdownEnabled = false,
                        latexEnabled = config.latexEnabled, htmlEnabled = config.htmlEnabled)
                }
            }
        }
        is ChatMessagePart.Image -> InlineNonBodyContent { ImageAttachment(part.url, userAttachment = true) }
        is ChatMessagePart.Document -> InlineNonBodyContent { DocumentAttachment(part.url, part.fileName) }
        else -> Unit
    }
}

@Composable
internal fun SummaryDividerItem(
    item: ConversationItem.SummaryDivider,
    config: MessageDisplayConfig,
    readOnly: Boolean,
    actions: RunMessageActions,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val copy = remember(context, item.summary.content) { { copyTextToClipboard(context, item.summary.content) } }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(UserFooterGap)) {
        SummaryBlock(item.summary, config)
        if (!readOnly) {
            MessageActions(item.message.id, item.message, null, copy, {}, actions.onSwipeVersion)
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun UserBubblePreview() {
    MioTheme {
        val user = ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("帮我重构 Run 气泡")))
        val turn = projectConversationItems(listOf(user)).first() as ConversationItem.UserTurn
        UserBubble(
            turn = turn,
            rawMessage = user,
            sessionId = "s1",
            documents = emptyMap(),
            canonicalSelection = emptyMap(),
            selectionBody = null,
            config = MessageDisplayConfig(),
            actions = RunMessageActions({}, { _, _ -> }, {}, { _, _ -> }),
            readOnly = false,
        )
    }
}
