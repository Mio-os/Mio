package com.mine.mio.feature.chat.message

import androidx.compose.runtime.Immutable
import com.mine.mio.core.contentui.render.MarkdownArtifact
import com.mine.mio.core.contentui.render.MarkdownRenderSegment
import com.mine.mio.core.contentui.render.StableMarkdownBlock
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.message.parts.MediaTaskCardKind
import com.mine.mio.feature.chat.message.parts.TurnProcessPillSummary
import com.mine.mio.feature.chat.message.parts.isVisibleAssistantBlock
import com.mine.mio.feature.chat.message.parts.mediaTaskCardKind
import com.mine.mio.feature.chat.pipeline.MessagePartBlock
import com.mine.mio.feature.chat.viewstate.SavedScroll

// 长正文单批次拍平阈值：
// - 定稿批次累计超过 8 块、真重型非正文块/非文本卡片超 3 项、单段合批超 3 段，或累计字符 >= 2400 且多切片时拍平进原生 LazyColumn；
// - 流式超长批次（单段 > 6 块且冻结前缀 >= 4 块 / >= 2400 字且 > 4 块、冻结前缀 >= 2 块，或多步中等正文累计跨阈）采用
//   「首行保 baseKey 零缩高 + 后续顺序追加」剥离，消除滚入后剥离跳屏与 8000px+ 单泡重测开销。
internal const val FlatSliceMinBlocks = 8
internal const val FlatSliceMinSegments = 3
internal const val NonTextSliceBlockWeight = 2
internal const val StreamingSliceMinBlocks = 6
internal const val StreamingTailKeepFrozenBlocks = 2
internal const val StreamingSliceMinChars = 2_400
internal const val StreamingSliceMinBlocksForChars = 4

// 流式前缀剥离状态：
// - 块级剥离（peelCount > 0）：锁定首次触发剥离时 WholeBatch 已展示的头块数量 headBlockCount（归 baseKey 绝不缩高），
//   与单调递增的剥离边界 peelCount（后续每冻结 1 块即在下方原位升格，零首项偏移截断与尾块瞬移）；
// - 多步累计项级剥离（itemPeelLocked = true）：多步中等正文或新到达 replyImage 累计跨阈时，将此前已展示的前 headItemCount 项钉在 baseKey，
//   后续步骤顺序追加在下方并按需各自子剥离，避免长多步会话退化为单条巨型 WholeBatch。
internal data class StreamedPeelState(
    val headBlockCount: Int,
    val peelCount: Int,
    val anchorEntryKey: Int = -1,
    val headItemCount: Int = 0,
    val itemPeelLocked: Boolean = false,
    val headHasReplyImage: Boolean = false,
)

// 列表行统一锚点契约：供滚动控制器、位置记忆与分页预取解耦消费。
internal interface ChatRowAnchor {
    val stableKey: String
    val messageIndex: Int
    val messageId: String
}

// 轻量消息级行锚点（保留供单元测试与布局回放桩直接复用滚动协议）。
internal data class MessageReadRow(
    val index: Int,
    override val messageId: String = "",
    override val stableKey: String = messageId,
) : ChatRowAnchor {
    override val messageIndex: Int get() = index
    fun key(messages: List<ChatMessage>): String = stableKey.ifEmpty { messages[index].id }
}

// 列表相邻行之间的竖直间距级别。
internal enum class ChatRowGap {
    None,            // 0.dp — 同一长气泡内部无缝切片延续，或列表末行
    FusedBubbleGap,  // shapes.groupItemSpacing (2.dp) — 同回合跨消息续跑气泡间距
    HeaderToBodyGap, // AvatarBubbleGap (8.dp) — 头像顶栏与首气泡间距
    ActionRowGap,    // 2.dp — 尾气泡与回合底栏间距
    TurnGap,         // MaterialTheme.mioSpacing.m (12.dp) — 跨回合/跨消息间距
}

// 助手气泡内的原子内容项（文本/图片/文档/A2UI/MCP App/联网来源/媒体任务卡）。
@Immutable
internal sealed interface AssistantBodyItem {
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

// 单条助手消息的全部可见正文与内嵌媒体卡聚合载体（单消息合并为唯一气泡，跨消息续跑仍各自独立）。
@Immutable
internal data class AssistantContentBatch(
    val batchKey: String,
    val items: List<AssistantBodyItem>,
    val replyImage: ChatMessagePart.Image? = null,
)

// 单条 AssistantBubbleRow 承载的切片内容（短批次整批渲染；超长正文按段拍平无缝续接）。
@Immutable
internal sealed interface AssistantBubbleSlice {
    data class WholeBatch(
        val items: List<AssistantBodyItem>,
        val replyImage: ChatMessagePart.Image?,
    ) : AssistantBubbleSlice

    data class MarkdownSegment(
        val partIndex: Int,
        val artifact: MarkdownArtifact,
        val segment: MarkdownRenderSegment,
    ) : AssistantBubbleSlice

    data class MarkdownBlocks(
        val partIndex: Int,
        val artifact: MarkdownArtifact,
        val startIndex: Int,
        val blocks: List<StableMarkdownBlock>,
        val leadingItems: List<AssistantBodyItem> = emptyList(),
    ) : AssistantBubbleSlice

    data class AuxiliaryItems(
        val items: List<AssistantBodyItem>,
        val replyImage: ChatMessagePart.Image?,
    ) : AssistantBubbleSlice
}

// 极简正向聊天列表的原子 LazyColumn 行模型（6 类纯语义行，零气泡内二次虚拟化）。
@Immutable
internal sealed interface ChatTimelineRow : ChatRowAnchor {
    val contentType: String
    val gapAfter: ChatRowGap

    data class TurnHeader(
        override val stableKey: String,
        override val messageIndex: Int,
        override val messageId: String,
        val isUser: Boolean,
        val turnHeadMessageId: String,
        val pillSummary: TurnProcessPillSummary,
        val surging: Boolean,
        val turnActive: Boolean,
        val pureProcessTurn: Boolean,
        val isGreeting: Boolean,
        override val gapAfter: ChatRowGap,
    ) : ChatTimelineRow {
        override val contentType: String get() = if (isUser) "user_header" else "assistant_header"
    }

    data class AssistantBubble(
        override val stableKey: String,
        override val messageIndex: Int,
        override val messageId: String,
        val turnHeadMessageId: String,
        val bubblePosition: BubbleGroupPosition,
        val openTop: Boolean,
        val openBottom: Boolean,
        val slice: AssistantBubbleSlice,
        val isGreeting: Boolean,
        val turnActive: Boolean,
        val isMessageActive: Boolean,
        override val contentType: String,
        override val gapAfter: ChatRowGap,
    ) : ChatTimelineRow

    data class TurnFooter(
        override val stableKey: String,
        override val messageIndex: Int,
        override val messageId: String,
        val turnHeadMessageId: String,
        val turnActive: Boolean,
        val isGreeting: Boolean,
        val deliverables: List<ChatMessagePart.Deliverable>,
        val copyableText: String?,
        val statsMessage: ChatMessage?,
        val liveStatsEnabled: Boolean = false,
        override val gapAfter: ChatRowGap,
    ) : ChatTimelineRow {
        override val contentType: String get() = "assistant_footer"
    }

    data class UserBubble(
        override val stableKey: String,
        override val messageIndex: Int,
        override val messageId: String,
        val isPending: Boolean,
        override val gapAfter: ChatRowGap,
    ) : ChatTimelineRow {
        override val contentType: String get() = "user_bubble"
    }

    data class SummaryCard(
        override val stableKey: String,
        override val messageIndex: Int,
        override val messageId: String,
        val partIndex: Int,
        val part: ChatMessagePart.Summary,
        override val gapAfter: ChatRowGap,
    ) : ChatTimelineRow {
        override val contentType: String get() = "summary_card"
    }

    data class EventTrigger(
        override val stableKey: String,
        override val messageIndex: Int,
        override val messageId: String,
        override val gapAfter: ChatRowGap,
    ) : ChatTimelineRow {
        override val contentType: String get() = "event_trigger"
    }
}

internal fun ChatTimelineRow.withGapAfter(gap: ChatRowGap): ChatTimelineRow = when (this) {
    is ChatTimelineRow.TurnHeader -> copy(gapAfter = gap)
    is ChatTimelineRow.AssistantBubble -> copy(gapAfter = gap)
    is ChatTimelineRow.TurnFooter -> copy(gapAfter = gap)
    is ChatTimelineRow.UserBubble -> copy(gapAfter = gap)
    is ChatTimelineRow.SummaryCard -> copy(gapAfter = gap)
    is ChatTimelineRow.EventTrigger -> copy(gapAfter = gap)
}

// 位置记忆行下标定位：优先精确命中 rowKey（直达具体气泡或长文切片），旧版数据平滑回退 messageId 首行。
internal fun SavedScroll.rowIndexOf(rows: List<ChatRowAnchor>): Int? {
    if (!rowKey.isNullOrEmpty()) {
        val exact = rows.indexOfFirst { it.stableKey == rowKey }
        if (exact >= 0) return exact
    }
    if (anchorId.isEmpty()) return null
    return rows.indexOfFirst { it.messageId == anchorId }.takeIf { it >= 0 }
}

// 将单条助手消息的全部可见正文与已完成媒体任务卡按原序聚合成唯一气泡批次（不再因过程块切碎为多泡）：
// - 思考/非媒体工具/钩子及其回显图仍归过程抽屉；
// - 同一条消息内「正文1 → 工具 → 正文2 → 工具 → 正文3」统一留在单个气泡壳内自然顺排；
// - 跨消息自动化续跑（Goal / SAME_RUN 触发的新一条助手消息）各自产出 1 个批次，保留分泡提醒。
internal fun extractAssistantBatches(
    blocks: List<MessagePartBlock>,
    replyImage: ChatMessagePart.Image? = null,
): List<AssistantContentBatch> {
    val items = mutableListOf<AssistantBodyItem>()
    var videoOrd = 0
    var imageOrd = 0

    for (block in blocks) {
        when (block) {
            is MessagePartBlock.ThinkingBlock -> {
                for (step in block.steps) {
                    if (step is ChatMessagePart.Tool) {
                        when (val kind = mediaTaskCardKind(step)) {
                            MediaTaskCardKind.VIDEO -> items.add(
                                AssistantBodyItem.MediaTool(
                                    tool = step,
                                    kind = kind,
                                    readPartIndex = block.partIndex,
                                    key = step.toolCallId?.takeIf(String::isNotBlank)?.let { "video:$it" } ?: "video:${videoOrd++}",
                                ),
                            )
                            MediaTaskCardKind.COMFY_IMAGE -> items.add(
                                AssistantBodyItem.MediaTool(
                                    tool = step,
                                    kind = kind,
                                    readPartIndex = block.partIndex,
                                    key = step.toolCallId?.takeIf(String::isNotBlank)?.let { "image:$it" } ?: "image:${imageOrd++}",
                                ),
                            )
                            null -> Unit
                        }
                    }
                }
            }
            is MessagePartBlock.ContentBlock -> {
                if (block.isVisibleAssistantBlock()) {
                    items.add(AssistantBodyItem.Content(block))
                }
            }
        }
    }

    if (items.isEmpty() && replyImage == null) return emptyList()
    return listOf(AssistantContentBatch(batchKey = "body", items = items.toList(), replyImage = replyImage))
}
