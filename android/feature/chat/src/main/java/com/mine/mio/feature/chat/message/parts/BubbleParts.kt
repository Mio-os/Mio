package com.mine.mio.feature.chat.message.parts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.contentui.render.LocalMessageSurfaceVisible
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.LocalChatRuntimeDeps
import com.mine.mio.feature.chat.message.AssistantBodyItem
import com.mine.mio.feature.chat.message.BubbleGroupPosition
import com.mine.mio.feature.chat.message.InlineNonBodyContent
import com.mine.mio.feature.chat.message.LocalReadPart
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.ReadPart
import com.mine.mio.feature.chat.message.UserBodyBubble
import com.mine.mio.feature.chat.message.chatBubbleShapeForPack
import com.mine.mio.feature.chat.message.effectiveInnerContentSurfaceVisible
import com.mine.mio.feature.chat.message.effectiveMessageSurfaceVisible
import com.mine.mio.feature.chat.message.extractAssistantBatches
import com.mine.mio.feature.chat.message.parts.richtext.LocalContentDocumentKey
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.ProvideRichContentContext
import com.mine.mio.feature.chat.pipeline.MessagePartBlock
import com.mine.mio.feature.chat.pipeline.PreparedMessage
import com.mine.mio.feature.chat.pipeline.a2uiOrdinals
import com.mine.mio.feature.chat.pipeline.contentDocumentKeys

// 助手气泡纯内容渲染器（回合过程已彻底上提至回合顶栏右侧 TurnProcessPill）：
// 主列表已由 ChatTimelineRow 拍平为独立 LazyColumn 积木行；本组件继续服务用户气泡与独立预览/单测场景，
// 同样严格按过程块分批渲染为独立 TG 积木气泡，严禁把多轮正文合并成单一大泡。

private val BubbleVerticalPadding = 10.dp
private val BubbleBlockSpacing = 6.dp
private val BubbleZeroSpacing = 0.dp

@Composable
internal fun BubbleParts(
    prepared: PreparedMessage,
    isUser: Boolean,
    config: MessageDisplayConfig,
    messageId: String,
    modifier: Modifier = Modifier,
    bubblePosition: BubbleGroupPosition = BubbleGroupPosition.Solo,
    onUnfoldSummary: ((String) -> Unit)? = null,
) {
    val renderParts = prepared.parts
    val blocks = prepared.blocks
    val a2uiOrdinals = remember(renderParts) { renderParts.a2uiOrdinals() }
    if (isUser) {
        blocks.forEach { block ->
            key(block::class, block.entryKey) {
                val content = block as? MessagePartBlock.ContentBlock
                if (content != null) {
                    ProvideRichContentContext(messageId, content.partIndex, config.mermaidEnabled) {
                        when (val part = content.part) {
                            is ChatMessagePart.Text -> UserBodyBubble(
                                content = part.content,
                                config = config,
                                bubblePosition = bubblePosition,
                                preparedArtifact = prepared.artifact(content.partIndex, part.content, config.latexEnabled),
                            )
                            is ChatMessagePart.Image -> InlineNonBodyContent { ImageAttachment(part.url, userAttachment = true) }
                            is ChatMessagePart.Document -> InlineNonBodyContent { DocumentAttachment(part.url, part.fileName) }
                            is ChatMessagePart.Summary -> SummaryBlock(
                                part = part,
                                config = config,
                                preparedArtifact = prepared.artifact(content.partIndex, part.content, config.latexEnabled),
                                onUnfold = onUnfoldSummary?.let { cb -> { cb(messageId) } },
                            )
                            else -> Unit
                        }
                    }
                }
            }
        }
        return
    }

    val replyImage = renderParts.lastOrNull { it is ChatMessagePart.Image && it.isReplyImage() } as? ChatMessagePart.Image
    val batches = remember(blocks, replyImage) { extractAssistantBatches(blocks, replyImage) }
    if (batches.isEmpty()) return

    val singleSummary = if (batches.size == 1 && batches[0].replyImage == null && batches[0].items.size == 1) {
        (batches[0].items[0] as? AssistantBodyItem.Content)?.takeIf { it.block.part is ChatMessagePart.Summary }
    } else {
        null
    }
    if (singleSummary != null) {
        val block = singleSummary.block
        val part = block.part as ChatMessagePart.Summary
        val docKeys = remember(messageId, renderParts) { contentDocumentKeys(messageId, renderParts) }
        CompositionLocalProvider(
            LocalReadPart provides ReadPart(messageId, block.partIndex),
            LocalContentDocumentKey provides docKeys.getOrNull(block.partIndex),
        ) {
            ProvideRichContentContext(messageId, block.partIndex, config.mermaidEnabled) {
                Box(modifier) {
                    SummaryBlock(
                        part = part,
                        config = config,
                        preparedArtifact = prepared.artifact(block.partIndex, part.content, config.latexEnabled),
                        onUnfold = onUnfoldSummary?.let { cb -> { cb(messageId) } },
                    )
                }
            }
        }
        return
    }

    val haze = config.hazeState
    val kit = LocalMioStyleKit.current
    val shapes = kit.shapes
    val inheritedVisible = LocalMessageSurfaceVisible.current
    val surfaceVisible = inheritedVisible && effectiveMessageSurfaceVisible(config)
    val innerContentSurfaceVisible = inheritedVisible && effectiveInnerContentSurfaceVisible(config)
    val a2uiHost = if (renderParts.any { it is ChatMessagePart.A2ui }) {
        LocalChatRuntimeDeps.current.a2uiHostOf?.invoke(messageId)
    } else {
        null
    }
    val docKeys = remember(messageId, renderParts) { contentDocumentKeys(messageId, renderParts) }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(shapes.groupItemSpacing),
    ) {
        batches.forEachIndexed { batchIdx, batch ->
            key(batch.batchKey) {
                val effectivePos = if (batches.size == 1) {
                    bubblePosition
                } else {
                    when (batchIdx) {
                        0 -> if (bubblePosition == BubbleGroupPosition.Middle || bubblePosition == BubbleGroupPosition.Last) {
                            BubbleGroupPosition.Middle
                        } else {
                            BubbleGroupPosition.First
                        }
                        batches.lastIndex -> if (bubblePosition == BubbleGroupPosition.First || bubblePosition == BubbleGroupPosition.Middle) {
                            BubbleGroupPosition.Middle
                        } else {
                            BubbleGroupPosition.Last
                        }
                        else -> BubbleGroupPosition.Middle
                    }
                }
                val shape = chatBubbleShapeForPack(
                    tokens = kit.tokens,
                    isUser = false,
                    position = effectivePos,
                )
                kit.chatStageRenderer.MessageFrame(
                    isUser = false,
                    openTop = false,
                    openBottom = false,
                    isSliced = false,
                    surfaceVisible = surfaceVisible,
                    hazeState = haze,
                    shape = shape,
                ) {
                    CompositionLocalProvider(LocalMessageSurfaceVisible provides innerContentSurfaceVisible) {
                        Column(Modifier.padding(horizontal = Dimens.spacingM)) {
                            Spacer(Modifier.height(BubbleVerticalPadding))
                            if (batch.items.isNotEmpty()) {
                                AssistantBodyItems(
                                    items = batch.items,
                                    prepared = prepared,
                                    config = config,
                                    messageId = messageId,
                                    a2uiHost = a2uiHost,
                                    a2uiOrdinals = a2uiOrdinals,
                                    contentKeys = docKeys,
                                    onUnfoldSummary = onUnfoldSummary,
                                )
                            }
                            if (batch.replyImage != null) {
                                InlineNonBodyContent {
                                    ReplyImageAttachment(
                                        batch.replyImage,
                                        topSpacing = if (batch.items.isNotEmpty()) BubbleBlockSpacing else BubbleZeroSpacing,
                                    )
                                }
                            }
                            Spacer(Modifier.height(BubbleVerticalPadding))
                        }
                    }
                }
            }
        }
    }
}

internal fun MessagePartBlock.isVisibleAssistantBlock(): Boolean {
    val part = (this as? MessagePartBlock.ContentBlock)?.part
    return part !is ChatMessagePart.Deliverable &&
        part !is ChatMessagePart.NativeState &&
        (part as? ChatMessagePart.Image)?.isReplyImage() != true
}

@Composable
internal fun AssistantBodyItems(
    items: List<AssistantBodyItem>,
    prepared: PreparedMessage,
    config: MessageDisplayConfig,
    messageId: String,
    a2uiHost: A2uiCardHost?,
    a2uiOrdinals: Map<Int, Int>,
    contentKeys: List<String>,
    onUnfoldSummary: ((String) -> Unit)? = null,
) {
    Column {
        items.forEachIndexed { index, item ->
            key(item::class, item.key) {
                val gap = if (index > 0) BubbleBlockSpacing else BubbleZeroSpacing
                Box(Modifier.padding(top = gap)) {
                    CompositionLocalProvider(
                        LocalReadPart provides ReadPart(messageId, item.readPartIndex),
                        LocalContentDocumentKey provides contentKeys.getOrNull(item.readPartIndex),
                    ) {
                        when (item) {
                            is AssistantBodyItem.MediaTool -> InlineNonBodyContent {
                                when (item.kind) {
                                    MediaTaskCardKind.VIDEO -> VideoTaskCard(item.tool.content)
                                    MediaTaskCardKind.COMFY_IMAGE -> ComfyImageTaskCard(item.tool.content)
                                }
                            }
                            is AssistantBodyItem.Content -> {
                                val block = item.block
                                val render: @Composable () -> Unit = {
                                    AssistantContentBlock(
                                        block = block,
                                        prepared = prepared,
                                        config = config,
                                        messageId = messageId,
                                        a2uiHost = a2uiHost,
                                        a2uiOrdinal = a2uiOrdinals[block.partIndex] ?: 0,
                                        onUnfoldSummary = onUnfoldSummary,
                                    )
                                }
                                if (block.part is ChatMessagePart.Text || block.part is ChatMessagePart.Summary) {
                                    render()
                                } else {
                                    InlineNonBodyContent(render)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AssistantContentBlock(
    block: MessagePartBlock.ContentBlock,
    prepared: PreparedMessage,
    config: MessageDisplayConfig,
    messageId: String,
    a2uiHost: A2uiCardHost?,
    a2uiOrdinal: Int,
    onUnfoldSummary: ((String) -> Unit)? = null,
) {
    ProvideRichContentContext(messageId, block.partIndex, config.mermaidEnabled) {
        when (val part = block.part) {
            is ChatMessagePart.Text -> TextPart(
                content = part.content,
                hazeState = config.hazeState,
                markdownEnabled = config.markdownEnabled,
                latexEnabled = config.latexEnabled,
                htmlEnabled = config.htmlEnabled,
                preparedArtifact = prepared.artifact(block.partIndex, part.content, config.latexEnabled),
            )
            is ChatMessagePart.Image -> ImageAttachment(part.url)
            is ChatMessagePart.Document -> DocumentAttachment(part.url, part.fileName)
            is ChatMessagePart.Summary -> SummaryBlock(
                part = part,
                config = config,
                preparedArtifact = prepared.artifact(block.partIndex, part.content, config.latexEnabled),
                onUnfold = onUnfoldSummary?.let { cb -> { cb(messageId) } },
            )
            is ChatMessagePart.WebSearch -> NativeSearchSources(part.report)
            is ChatMessagePart.Deliverable -> Unit
            is ChatMessagePart.McpApp -> McpAppCard(part)
            is ChatMessagePart.A2ui if a2uiHost != null ->
                A2uiCard(part, block.partIndex, a2uiOrdinal, a2uiHost, config.hazeState)
            else -> Unit
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun BubblePartsPreview() {
    MaterialTheme {
        Column(Modifier.padding(Dimens.spacingM)) {
            val previewMessage = ChatMessage(
                id = "a1",
                role = ChatRole.Assistant,
                parts = listOf(
                    ChatMessagePart.Thinking("先拆解一下……", createdAt = 1_700_000_000_000L, finishedAt = 1_700_000_004_500L),
                    ChatMessagePart.Text("第一轮结论：发现一个空指针风险。"),
                    ChatMessagePart.Tool("web_search", "搜索结果……"),
                    ChatMessagePart.Text("第二轮补充：已核对文档并给出修复方案。"),
                ),
            )
            BubbleParts(
                prepared = PreparedMessage.plain(previewMessage),
                isUser = false,
                config = MessageDisplayConfig(),
                messageId = "a1",
            )
        }
    }
}
