package com.mine.mio.feature.chat.message

import androidx.compose.runtime.Immutable
import com.mine.mio.core.contentui.render.MarkdownArtifact
import com.mine.mio.core.contentui.render.MarkdownRenderSegment
import com.mine.mio.core.contentui.render.StableMarkdownBlock
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.message.parts.MediaTaskCardKind
import com.mine.mio.feature.chat.message.parts.TurnProcessPillSummary
import com.mine.mio.feature.chat.message.parts.isCompletedMediaTaskTool
import com.mine.mio.feature.chat.message.parts.isVisibleAssistantBlock
import com.mine.mio.feature.chat.pipeline.MessagePartBlock
import com.mine.mio.feature.chat.viewstate.SavedScroll

// 长正文单批次拍平阈值：
// - 定稿批次超过 8 块或超过 3 个合批段时按 MarkdownRenderSegment 拍平进原生 LazyColumn；
// - 流式超长批次（> 6 块且冻结前缀 >= 4 块，或长文 >= 2400 字且 > 4 块、冻结前缀 >= 2 块）采用「首块保 baseKey + 后续顺序追加」剥离，
//   所有新增冻结行与活跃尾行均落在首块下方，彻底消除滚入后剥离跳屏与 8000px+ 单泡重测开销。
internal const val FlatSliceMinBlocks = 8
internal const val FlatSliceMinSegments = 3
internal const val StreamingSliceMinBlocks = 6
internal const val StreamingTailKeepFrozenBlocks = 2
internal const val StreamingSliceMinChars = 2_400
internal const val StreamingSliceMinBlocksForChars = 4

// 流式前缀剥离状态：锁定首次触发剥离时 WholeBatch 已展示的头块数量 headBlockCount（归 baseKey 绝不缩高），
// 与单调递增的剥离边界 peelCount（后续每冻结 1 块即在下方原位升格，零首项偏移截断与尾块瞬移）。
internal data class StreamedPeelState(
    val headBlockCount: Int,
    val peelCount: Int,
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
    FusedBubbleGap,  // shapes.groupItemSpacing (2.dp) — 同回合 TG 积木气泡间距
    HeaderToBodyGap, // AvatarBubbleGap (8.dp) — 头像顶栏与首气泡间距
    ActionRowGap,    // 2.dp — 尾气泡与回合底栏间距
    TurnGap,         // Dimens.spacingM (12.dp) — 跨回合/跨消息间距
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

// 单条助手消息内部按过程分隔（Thinking / Tool / Hook）切出的独立 TG 积木批次。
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

// 位置记忆行下标定位：优先精确命中 rowKey（直达具体积木气泡/长文切片），旧版数据平滑回退 messageId 首行。
internal fun SavedScroll.rowIndexOf(rows: List<ChatRowAnchor>): Int? {
    if (!rowKey.isNullOrEmpty()) {
        val exact = rows.indexOfFirst { it.stableKey == rowKey }
        if (exact >= 0) return exact
    }
    if (anchorId.isEmpty()) return null
    return rows.indexOfFirst { it.messageId == anchorId }.takeIf { it >= 0 }
}

// 严格按过程块（Thinking / Tool / Hook）切分单条助手消息的可见正文批次：
// 同一条消息中「正文1 → 工具 → 正文2 → 工具 → 正文3」绝不合并成单一大泡，必须拆为 3 个独立 TG 积木气泡。
internal fun extractAssistantBatches(
    blocks: List<MessagePartBlock>,
    replyImage: ChatMessagePart.Image? = null,
): List<AssistantContentBatch> {
    val batches = mutableListOf<AssistantContentBatch>()
    val current = mutableListOf<AssistantBodyItem>()
    var videoOrd = 0
    var imageOrd = 0

    fun flushCurrent() {
        if (current.isEmpty()) return
        val first = current.first()
        val key = when (first) {
            is AssistantBodyItem.Content -> "c${first.block.entryKey}"
            is AssistantBodyItem.MediaTool -> "m:${first.key}"
        }
        batches.add(AssistantContentBatch(batchKey = key, items = current.toList()))
        current.clear()
    }

    for (block in blocks) {
        when (block) {
            is MessagePartBlock.ThinkingBlock -> {
                flushCurrent()
                val mediaCards = mutableListOf<AssistantBodyItem>()
                for (step in block.steps) {
                    if (step is ChatMessagePart.Tool && isCompletedMediaTaskTool(step)) {
                        when (step.name) {
                            "generate_video" -> mediaCards.add(
                                AssistantBodyItem.MediaTool(
                                    tool = step,
                                    kind = MediaTaskCardKind.VIDEO,
                                    readPartIndex = block.partIndex,
                                    key = step.toolCallId?.takeIf(String::isNotBlank)?.let { "video:$it" } ?: "video:${videoOrd++}",
                                ),
                            )
                            "generate_image_advanced" -> mediaCards.add(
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
                if (mediaCards.isNotEmpty()) {
                    val firstMedia = mediaCards.first() as AssistantBodyItem.MediaTool
                    batches.add(AssistantContentBatch(batchKey = "m:${firstMedia.key}", items = mediaCards))
                }
            }
            is MessagePartBlock.ContentBlock -> {
                if (block.isVisibleAssistantBlock()) {
                    current.add(AssistantBodyItem.Content(block))
                }
            }
        }
    }
    flushCurrent()

    if (replyImage != null) {
        if (batches.isEmpty()) {
            batches.add(AssistantContentBatch(batchKey = "ri", items = emptyList(), replyImage = replyImage))
        } else {
            val last = batches.removeAt(batches.lastIndex)
            batches.add(last.copy(replyImage = replyImage))
        }
    }
    return batches
}
