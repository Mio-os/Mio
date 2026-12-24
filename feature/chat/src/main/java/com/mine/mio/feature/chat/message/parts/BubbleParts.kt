package com.mine.mio.feature.chat.message.parts

import com.mine.mio.feature.chat.pipeline.MessagePartBlock
import com.mine.mio.feature.chat.pipeline.a2uiOrdinals
import com.mine.mio.feature.chat.message.parts.richtext.LocalContentDocumentKey
import com.mine.mio.feature.chat.pipeline.contentDocumentKeys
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
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.ViewportClampedGlassSurface
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.BubbleGroupPosition
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.InlineNonBodyContent
import com.mine.mio.feature.chat.message.LocalReadPart
import com.mine.mio.feature.chat.message.ReadPart
import com.mine.mio.feature.chat.message.chatBubbleShape
import com.mine.mio.feature.chat.message.trackReadBlock
import com.mine.mio.feature.chat.message.UserBodyBubble
import com.mine.mio.feature.chat.pipeline.PreparedMessage
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.ProvideRichContentContext
import com.mine.mio.core.contentui.render.LocalContentViewport
import com.mine.mio.core.contentui.render.respectMessageSurface
import com.mine.mio.feature.chat.LocalChatRuntimeDeps

// 助手气泡纯内容渲染器（回合过程已彻底上提至回合顶栏右侧 TurnProcessPill）：
// 气泡体内 100% 只放正文、媒体任务卡、图片、A2UI、MCP Apps 与联网来源；
// 气泡形状对齐桌面端左上角 6dp 准直角，并在同回合多气泡时切换为 Mio CardGroup 20dp/4dp 组合形态；
// 独立 Summary 摘要卡不套外层气泡壳，消除卡片套卡片。

// 助手气泡垂直内边距（收窄流式首 chunk 首帧预算）
private val BubbleVerticalPadding = 10.dp
// 气泡内相邻内容块行距
private val BubbleBlockSpacing = 6.dp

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
    // 卡序号表（partIndex → 消息内第几张卡）：宿主账本的稳定身份——落库收尾丢空白 Text 分片会让
    // 绝对下标前移，卡序号不受影响（M2.5 修复：回 home/退出重进后卡消失的根因）
    val a2uiOrdinals = remember(renderParts) { renderParts.a2uiOrdinals() }
    if (isUser) {
        // 用户消息无过程段：正文气泡 + 附件直排（原 PartBlockItem 内联，旧分派器已退役）
        blocks.forEach { block ->
            key(block::class, block.entryKey) {
                val content = block as? MessagePartBlock.ContentBlock
                if (content != null) {
                    ProvideRichContentContext(
                        messageId, content.partIndex, config.mermaidEnabled,
                    ) {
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
    val bodyItems = remember(blocks) { extractAssistantBodyItems(blocks) }
    val replyImage = renderParts.lastOrNull { it is ChatMessagePart.Image && it.isReplyImage() } as? ChatMessagePart.Image
    val hasBodyBelow = bodyItems.isNotEmpty() || replyImage != null
    if (!hasBodyBelow) return
    val singleSummary = if (replyImage == null && bodyItems.size == 1) {
        (bodyItems[0] as? AssistantBodyItem.Content)?.takeIf { it.block.part is ChatMessagePart.Summary }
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
                Box(modifier.trackReadBlock(-1)) {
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
    val style = LocalSurfaceEngine.current.surface(SurfaceSlot.AssistantBubble, haze).respectMessageSurface()
    val shapes = LocalMioStyleKit.current.shapes
    val shape = chatBubbleShape(
        isUser = false,
        position = bubblePosition,
        outerCorner = shapes.groupOuterCorner,
        innerCorner = shapes.groupInnerCorner,
        tailCorner = shapes.bubbleTailCorner,
        cornerCurve = shapes.cornerCurve,
    )
    // A2UI 消息级宿主（M2.1 修复：住进程级寄存表，**出屏不销毁、回屏原样复**——状态不回炉 + 首帧全高不弹跳）；
    // applicationContext 入宿主（IntentUrlOpener 内部本就自持 app context，宿主常驻不持 Activity 引用）；
    // 收集循环住宿主自己的 scope（M2.7 修复：组合域 LaunchedEffect 会在 activity 销毁时取消收集，
    // 官方 finally 随即清空全部面 = 回 home 重进卡消失——探针实锤 + 官方源码定罪）。
    val a2uiHost = if (renderParts.any { it is ChatMessagePart.A2ui }) {
        LocalChatRuntimeDeps.current.a2uiHostOf?.invoke(messageId)
    } else {
        null
    }
    val viewport = LocalContentViewport.current
    val viewportBounds = remember(viewport) { viewport?.let { vp -> { vp.boundsInWindow() } } }
    // 外层气泡保持连续圆角壳 + 描边，Glass 模式下将内部模糊层视口裁剪为 <= 1.2 屏高（长正文零巨层、零拆缝），
    // 同时经 LocalInsideGlassSurface 通知内部嵌套代码块/详情卡免二次模糊。
    ViewportClampedGlassSurface(
        style = style,
        shape = shape,
        hazeState = haze,
        contentColor = MaterialTheme.colorScheme.onSurface,
        viewportBounds = viewportBounds,
        modifier = modifier,
    ) {
        // 垂直内边距在气泡首次生成时一起长出，后续新块不再动已有块的几何。
        Column(Modifier.padding(horizontal = Dimens.spacingM)) {
            BubbleVerticalInset()
            if (bodyItems.isNotEmpty()) {
                val docKeys = remember(messageId, renderParts) { contentDocumentKeys(messageId, renderParts) }
                AssistantBodyItems(
                    items = bodyItems,
                    prepared = prepared,
                    config = config,
                    messageId = messageId,
                    a2uiHost = a2uiHost,
                    a2uiOrdinals = a2uiOrdinals,
                    contentKeys = docKeys,
                    onUnfoldSummary = onUnfoldSummary,
                )
            }
            if (replyImage != null) {
                InlineNonBodyContent {
                    ReplyImageAttachment(
                        replyImage,
                        topSpacing = if (bodyItems.isNotEmpty()) BubbleBlockSpacing else 0.dp,
                    )
                }
            }
            BubbleVerticalInset()
        }
    }
}

@Composable
private fun BubbleVerticalInset() {
    Spacer(Modifier.height(BubbleVerticalPadding))
}

internal fun MessagePartBlock.isVisibleAssistantBlock(): Boolean {
    val part = (this as? MessagePartBlock.ContentBlock)?.part
    return part !is ChatMessagePart.Deliverable &&
        part !is ChatMessagePart.NativeState &&
        (part as? ChatMessagePart.Image)?.isReplyImage() != true
}

private sealed interface AssistantBodyItem {
    val key: Any
    val readPartIndex: Int

    data class Content(val block: MessagePartBlock.ContentBlock) : AssistantBodyItem {
        override val key: Any get() = block.entryKey
        override val readPartIndex: Int get() = block.partIndex
    }

    data class MediaTool(
        val tool: ChatMessagePart.Tool,
        val kind: MediaTaskCardKind,
        override val readPartIndex: Int,
        override val key: String,
    ) : AssistantBodyItem
}

private fun extractAssistantBodyItems(blocks: List<MessagePartBlock>): List<AssistantBodyItem> = buildList {
    var videoOrd = 0
    var imageOrd = 0
    blocks.forEach { block ->
        when (block) {
            is MessagePartBlock.ThinkingBlock -> {
                block.steps.forEach { step ->
                    if (step is ChatMessagePart.Tool && isCompletedMediaTaskTool(step)) {
                        when (step.name) {
                            "generate_video" -> add(
                                AssistantBodyItem.MediaTool(
                                    tool = step,
                                    kind = MediaTaskCardKind.VIDEO,
                                    readPartIndex = block.partIndex,
                                    key = step.toolCallId?.takeIf(String::isNotBlank)?.let { "video:$it" } ?: "video:${videoOrd++}",
                                ),
                            )
                            "generate_image_advanced" -> add(
                                AssistantBodyItem.MediaTool(
                                    tool = step,
                                    kind = MediaTaskCardKind.COMFY_IMAGE,
                                    readPartIndex = block.partIndex,
                                    key = step.toolCallId?.takeIf(String::isNotBlank)?.let { "image:$it" } ?: "image:${imageOrd++}",
                                ),
                            )
                        }
                    }
                }
            }
            is MessagePartBlock.ContentBlock -> {
                if (block.isVisibleAssistantBlock()) add(AssistantBodyItem.Content(block))
            }
        }
    }
}

@Composable
private fun AssistantBodyItems(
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
                val gap = if (index > 0) BubbleBlockSpacing else 0.dp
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
                                        block, prepared, config, messageId, a2uiHost, a2uiOrdinals[block.partIndex] ?: 0,
                                        onUnfoldSummary = onUnfoldSummary,
                                    )
                                }
                                if (block.part is ChatMessagePart.Text && config.markdownEnabled) render()
                                else Box(Modifier.trackReadBlock(-1)) {
                                    if (block.part is ChatMessagePart.Text || block.part is ChatMessagePart.Summary) render()
                                    else InlineNonBodyContent(render)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// 助手内容块分派：正文直排（无二级气泡）；交付卡不进消息流（交付栏统一渲染）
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
    ProvideRichContentContext(
        messageId, block.partIndex, config.mermaidEnabled,
    ) {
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
            // A2UI 卡片（M2：partIndex 标渲染归属、ordinal 标账本身份；宿主由 BubbleParts 按消息建——含 A2ui part 必非空）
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
        Column(Modifier.padding(12.dp)) {
            val previewMessage = ChatMessage(
                id = "a1",
                role = ChatRole.Assistant,
                parts = listOf(
                    ChatMessagePart.Thinking("先拆解一下……", createdAt = 1_700_000_000_000L, finishedAt = 1_700_000_004_500L),
                    ChatMessagePart.Tool("web_search", "搜索结果……"),
                    ChatMessagePart.Text("这段代码主要有**一个空指针风险**。"),
                    ChatMessagePart.Deliverable(
                        path = "file:///data/report.json",
                        description = "本周统计报表",
                    ),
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
