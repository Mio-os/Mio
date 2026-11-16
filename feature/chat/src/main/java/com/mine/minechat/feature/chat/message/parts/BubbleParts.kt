package com.mine.minechat.feature.chat.message.parts

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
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
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.minechat.core.designsystem.theme.style.SurfaceSlot
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.FlowExecution
import com.mine.minechat.core.model.FlowExecutionStatus
import com.mine.minechat.feature.chat.message.MessageDisplayConfig
import com.mine.minechat.feature.chat.message.LocalReadBodySlice
import com.mine.minechat.feature.chat.message.LocalReadPart
import com.mine.minechat.feature.chat.message.LocalHistoryBodyPages
import com.mine.minechat.feature.chat.message.ReadPart
import com.mine.minechat.feature.chat.message.ReadSlice
import com.mine.minechat.feature.chat.message.trackReadBlock
import com.mine.minechat.feature.chat.message.StreamEntryBudget
import com.mine.minechat.feature.chat.message.UserBodyBubble
import com.mine.minechat.feature.chat.message.streamEntry
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.ProvideRichContentContext
import com.mine.minechat.feature.chat.message.parts.richtext.BodyLoadMoreRow
import com.mine.minechat.feature.chat.message.parts.richtext.MarkdownBlockGap
import com.mine.minechat.feature.chat.message.parts.richtext.LocalPreparedMarkdown
import com.mine.minechat.feature.chat.message.parts.respectMessageSurface
import org.koin.compose.koinInject

// 新消息体渲染器（2026-11-08 拍板）：助手 = 唯一外壳气泡装全部——过程折叠行 + 正文直排交替，
// 正文/成果一律不折；用户消息走旧分派原样（无思考/工具）。旧渲染路径（MessagePartBlocks/
// ThinkingBlock/FoldedBoxCard）保留待观感确认后统一退役。

// 助手气泡垂直内边距（同旧 AssistantBodyBubble；收窄流式首 chunk 首帧预算）
private val BubbleVerticalPadding = 10.dp
// 气泡内块间行距（折叠行 ↔ 正文）
private val BubbleBlockSpacing = 6.dp
private val BubblePaddingEntryStep = 1.dp

@Composable
internal fun BubbleParts(
    renderParts: List<ChatMessagePart>,
    isUser: Boolean,
    config: MessageDisplayConfig,
    messageId: String,
    modifier: Modifier = Modifier,
    flowRun: FlowExecution? = null,
) {
    val prepared = LocalPreparedMarkdown.current != null
    val blocks = remember(renderParts, config.markdownEnabled, prepared) {
        val parts = if (config.markdownEnabled && !isUser && !prepared) renderParts.withInlineSearchCitations() else renderParts
        parts.groupMessageParts()
    }
    // 卡序号表（partIndex → 消息内第几张卡）：宿主账本的稳定身份——落库收尾丢空白 Text 分片会让
    // 绝对下标前移，卡序号不受影响（M2.5 修复：回 home/退出重进后卡消失的根因）
    val a2uiOrdinals = remember(renderParts) { renderParts.a2uiOrdinals() }
    if (isUser) {
        // 用户消息无过程段：正文气泡 + 附件直排（原 PartBlockItem 内联，旧分派器已退役）
        blocks.forEach { block ->
            key(block.foldKey()) {
                val content = block as? MessagePartBlock.ContentBlock
                if (content != null) {
                    ProvideRichContentContext(
                        messageId, content.partIndex, config.mermaidEnabled, config.richHtmlEnabled,
                    ) {
                        when (val part = content.part) {
                            is ChatMessagePart.Text -> UserBodyBubble(part.content, config)
                            is ChatMessagePart.Image -> ImageAttachment(part.url, userAttachment = true)
                            is ChatMessagePart.Document -> DocumentAttachment(part.url, part.fileName)
                            is ChatMessagePart.Summary -> SummaryBlock(part, config)
                            else -> Unit
                        }
                    }
                }
            }
        }
        return
    }
    val streaming = LocalBodyStreaming.current || flowRun?.status == FlowExecutionStatus.RUNNING
    val slice = LocalReadBodySlice.current
    val section = slice?.section
    val history = LocalHistoryBodyPages.current
    val visibleBlocks = remember(blocks, slice) {
        val visible = blocks.filter { it.isVisibleAssistantBlock() }
        if (slice == null) visible else {
            val index = visible.indexOfFirst { it.readPartIndex == slice.part }
            if (index < 0) emptyList() else when (slice.section) {
                ReadSlice.Head -> visible.take(index)
                ReadSlice.Body -> listOf(visible[index])
                ReadSlice.Between -> visible.drop(index + 1).takeWhile { it.readPartIndex < slice.endPart }
                ReadSlice.Tail -> visible.drop(index + 1)
                ReadSlice.LoadBefore, ReadSlice.LoadAfter -> emptyList()
            }
        }
    }
    val haze = config.hazeState
    val style = LocalSurfaceEngine.current.surface(SurfaceSlot.AssistantBubble, haze).respectMessageSurface()
    val top = if (section == null || section == ReadSlice.Head) 16.dp else 0.dp
    val bottom = if (section == null || section == ReadSlice.Tail) 16.dp else 0.dp
    val shape = RoundedCornerShape(topStart = top, topEnd = top, bottomEnd = bottom, bottomStart = bottom)
    // A2UI 消息级宿主（M2.1 修复：住进程级寄存表，**出屏不销毁、回屏原样复**——状态不回炉 + 首帧全高不弹跳）；
    // applicationContext 入宿主（IntentUrlOpener 内部本就自持 app context，宿主常驻不持 Activity 引用）；
    // 收集循环住宿主自己的 scope（M2.7 修复：组合域 LaunchedEffect 会在 activity 销毁时取消收集，
    // 官方 finally 随即清空全部面 = 回 home 重进卡消失——探针实锤 + 官方源码定罪）。
    val a2uiHost = if (renderParts.any { it is ChatMessagePart.A2ui }) {
        val appContext = LocalContext.current.applicationContext
        val actionBus = koinInject<com.mine.minechat.feature.chat.A2uiActionBus>()
        val registry = koinInject<A2uiCardHostRegistry>()
        registry.hostOf(messageId) { A2uiCardHost(appContext, actionBus) }
    } else {
        null
    }
    val surfaceModifier = if (section == null) modifier else modifier.fillMaxWidth()
    Surface(
        shape = shape,
        // 填充/描边全由 Modifier.surface 收口，Surface 只做壳（同旧气泡写法）
        color = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = surfaceModifier.surface(
            style, shape, haze,
            openTop = section != null && section != ReadSlice.Head,
            openBottom = section != null && section != ReadSlice.Tail,
        ),
    ) {
        // 垂直内边距在气泡首次生成时一起长出，后续新块不再动已有块的几何。
        Column(Modifier.padding(horizontal = Dimens.spacingM)) {
            if (section == null || section == ReadSlice.Head) BubbleVerticalInset(streaming)
            val replyImage = renderParts.lastOrNull { it is ChatMessagePart.Image && it.isReplyImage() } as? ChatMessagePart.Image
            if (history != null && (section == ReadSlice.Between || section == ReadSlice.Tail && visibleBlocks.isNotEmpty())) {
                Spacer(Modifier.height(BubbleBlockSpacing))
            }
            AssistantBlocks(visibleBlocks, config, messageId, flowRun, streaming, a2uiHost, a2uiOrdinals)
            if (history != null && (section == ReadSlice.Head || section == ReadSlice.Between) &&
                (visibleBlocks.isNotEmpty() || flowRun != null)
            ) {
                Spacer(Modifier.height(BubbleBlockSpacing))
            }
            if (history != null && (section == ReadSlice.LoadBefore || section == ReadSlice.LoadAfter)) {
                Spacer(Modifier.height(MarkdownBlockGap))
                val earlier = section == ReadSlice.LoadBefore
                BodyLoadMoreRow(
                    if (earlier) history.remainingBefore else history.remaining,
                    autoPrefetch = true, earlier = earlier,
                    onLoad = if (earlier) history::loadPrevious else history::loadNext,
                )
            }
            if (section == null || section == ReadSlice.Tail) {
                ReplyImageAttachment(replyImage, topSpacing = BubbleBlockSpacing)
                BubbleVerticalInset(streaming)
            }
        }
    }
}

@Composable
private fun BubbleVerticalInset(streaming: Boolean) {
    Spacer(Modifier.streamEntry(streaming, BubblePaddingEntryStep).height(BubbleVerticalPadding))
}

private fun MessagePartBlock.isVisibleAssistantBlock(): Boolean {
    val part = (this as? MessagePartBlock.ContentBlock)?.part
    return part !is ChatMessagePart.Deliverable && (part as? ChatMessagePart.Image)?.isReplyImage() != true
}

@Composable
private fun AssistantBlocks(
    blocks: List<MessagePartBlock>,
    config: MessageDisplayConfig,
    messageId: String,
    flowRun: FlowExecution?,
    streaming: Boolean,
    a2uiHost: A2uiCardHost?,
    a2uiOrdinals: Map<Int, Int>,
) {
    val budget = remember { if (streaming) StreamEntryBudget() else null }
    Column {
        if (flowRun != null) Box(Modifier.streamEntry(streaming, budget = budget)) { FlowProcessRow(flowRun) }
        blocks.forEachIndexed { index, block ->
            key(block.foldKey()) {
                val gap = if (index > 0 || flowRun != null) BubbleBlockSpacing else 0.dp
                Box(Modifier.streamEntry(streaming, budget = budget).padding(top = gap)) {
                    CompositionLocalProvider(LocalReadPart provides ReadPart(messageId, block.readPartIndex)) {
                        when (block) {
                            is MessagePartBlock.ThinkingBlock -> ProcessFoldRow(block.steps, hazeState = config.hazeState)
                            is MessagePartBlock.ContentBlock -> {
                                val render: @Composable () -> Unit = {
                                    AssistantContentBlock(block, config, messageId, a2uiHost, a2uiOrdinals[block.partIndex] ?: 0)
                                }
                                if (block.part is ChatMessagePart.Text && config.markdownEnabled) render()
                                else Box(Modifier.trackReadBlock(-1)) { render() }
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
    config: MessageDisplayConfig,
    messageId: String,
    a2uiHost: A2uiCardHost?,
    a2uiOrdinal: Int,
) {
    ProvideRichContentContext(
        messageId, block.partIndex, config.mermaidEnabled, config.richHtmlEnabled,
    ) {
        when (val part = block.part) {
            // 正文自带高度动画（外壳无动画后的流式平滑层，= 旧 AssistantBodyBubble 的弹簧位置）
            is ChatMessagePart.Text -> TextPart(
                part.content,
                modifier = Modifier.animateContentSize(),
                hazeState = config.hazeState,
                markdownEnabled = config.markdownEnabled,
                latexEnabled = config.latexEnabled,
                htmlEnabled = config.htmlEnabled,
            )
            is ChatMessagePart.Image -> ImageAttachment(part.url)
            is ChatMessagePart.Document -> DocumentAttachment(part.url, part.fileName)
            is ChatMessagePart.Summary -> SummaryBlock(part, config)
            is ChatMessagePart.WebSearch -> NativeSearchSources(part.report)
            is ChatMessagePart.Deliverable -> Unit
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
            BubbleParts(
                renderParts = listOf(
                    ChatMessagePart.Thinking("先拆解一下……", createdAt = 1_700_000_000_000L, finishedAt = 1_700_000_004_500L),
                    ChatMessagePart.Tool("web_search", "搜索结果……"),
                    ChatMessagePart.Text("这段代码主要有**一个空指针风险**。"),
                    ChatMessagePart.Deliverable(
                        path = "file:///data/report.json",
                        description = "本周统计报表",
                    ),
                ),
                isUser = false,
                config = MessageDisplayConfig(),
                messageId = "a1",
            )
        }
    }
}
