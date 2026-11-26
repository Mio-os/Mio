package com.mine.mio.feature.chat.message.presentation

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.message.document.CompletionMode
import com.mine.mio.feature.chat.message.document.ChatDocument
import com.mine.mio.feature.chat.message.document.DisplayOptions
import com.mine.mio.feature.chat.message.document.DocumentBlock
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.SourceSpan

// 消费者身份：主聊天、子任务页、Home 返回窗口与转场旧槽各自独立，不共享可变游标与恢复事务。
data class ConsumerKey(
    val instanceId: String,
    val foregroundEpoch: Long,
)

// 统一 Lazy 行稳定键：只含逻辑身份，绝不含 raw partIndex、可变 blockKind、revision 或 renderKey。
// 段落成熟为表格、列表紧转松时，RowKey 保持不变，只更新 payload 与 contentType。
data class RowKey(
    val messageId: String,
    val partKey: PartKey,
    val blockSlotId: String,
    val subSlotId: String = "",
)

enum class RowContentType {
    HEADER,
    THINKING,
    TOOL_ITEM,
    PARAGRAPH,
    HEADING,
    CODE_BLOCK,
    RICH_CARD,
    LIST_ITEM,
    BLOCKQUOTE,
    TABLE,
    THEMATIC_BREAK,
    MATH_BLOCK,
    IMAGE_BLOCK,
    DETAILS,
    STYLED_CONTAINER,
    ATTACHMENT,
    A2UI_CARD,
    FOOTER,
    TRIGGER_CARD,
    GENERATING_INDICATOR,
}

// 外壳归属独立于过程折叠所有权。助手的过程与正文共用 ASSISTANT_BODY；
// 头像/操作等透明区仍为 NONE，独立卡片可使用 PROCESS_CARD。
enum class SurfaceRole { NONE, USER_BUBBLE, ASSISTANT_BODY, PROCESS_CARD }

// 表面修饰元信息：同时满足 D2（分片表面）与 D3（视口内共享表面）两种候选策略的归组契约。
data class GroupDecoration(
    val surfaceOwnerId: String,
    val surfaceRole: SurfaceRole,
    val continuousSegment: Int,
    val isFirstInSurface: Boolean,
    val isLastInSurface: Boolean,
)

sealed interface RowPayload {
    data class DocumentBlockPayload(
        val block: DocumentBlock,
        val formulas: List<String>,
        val s1Source: String,
        val document: com.mine.mio.feature.chat.message.document.ChatDocument? = null,
    ) : RowPayload

    data class PlainTextPayload(val text: String) : RowPayload
    data class PartPayload(val part: ChatMessagePart, val document: ChatDocument? = null) : RowPayload
    data class ChromePayload(val tag: String) : RowPayload
}

data class ChatRow(
    val key: RowKey,
    val contentType: RowContentType,
    val payloadRevision: Long,
    val s1Span: SourceSpan,
    val decoration: GroupDecoration,
    val payload: RowPayload,
)

// —— 独立块资源提交键（§3.3）：按块依赖与 renderKey 校验，不设全消息资源屏障 ——

enum class BlockResourceKind {
    CODE_HIGHLIGHT,
    TOOL_JSON,
    TOOL_DIFF,
    RICH_HTML,
    MERMAID,
    A2UI,
    MATH_LAYOUT,
    IMAGE,
}

data class BlockCommitKey(
    val logicalBlockId: String,
    val resourceKind: BlockResourceKind,
    val chainEpoch: Long,
    val blockDependencyRevision: Long,
    val renderKey: String,
    val requestEpoch: Long,
)

data class CommittedFace<T>(
    val committedKey: BlockCommitKey? = null,
    val payload: T? = null,
    val pendingKey: BlockCommitKey? = null,
    val failedKey: BlockCommitKey? = null,
    val failureReason: String? = null,
)

// 块资源提交准入判定：
// 1) 必须命中当前活跃块的身份、追加链代次、本块依赖版本与渲染键（宽度/主题/语言等）；
// 2) requestEpoch 必须 >= 已提交版本，防止旧任务乱序回写；
// 3) 不依赖整文档 sourceRevision，因此无关尾部追加不会让前序已闭合块的高亮/图表反复作废。
fun canCommitBlockResource(
    active: BlockCommitKey,
    incoming: BlockCommitKey,
    committed: BlockCommitKey?,
): Boolean {
    if (incoming.logicalBlockId != active.logicalBlockId) return false
    if (incoming.resourceKind != active.resourceKind) return false
    if (incoming.chainEpoch != active.chainEpoch) return false
    if (incoming.blockDependencyRevision != active.blockDependencyRevision) return false
    if (incoming.renderKey != active.renderKey) return false
    if (incoming.requestEpoch < active.requestEpoch) return false
    if (committed != null &&
        committed.chainEpoch == incoming.chainEpoch &&
        committed.blockDependencyRevision == incoming.blockDependencyRevision &&
        committed.renderKey == incoming.renderKey &&
        incoming.requestEpoch < committed.requestEpoch
    ) return false
    return true
}

// —— 防饿死文档提交规则（§3.3）——

data class DocumentCommitState(
    val chainEpoch: Long,
    val options: DisplayOptions,
    val sourceRevision: Long,
    val revealedS1Length: Int,
    val completionMode: CompletionMode,
)

// 只要结果仍属同一追加链、同一语义配置、前缀被当前源覆盖，且推进已提交长度或同长度由 STREAMING_REPAIR 升级为 TERMINAL，
// 就允许提交（不要求等于最新源 revision）；规范 TERMINAL 提交后拒绝旧 STREAMING_REPAIR 回写。
fun canCommitDocument(
    activeChainEpoch: Long,
    activeOptions: DisplayOptions,
    currentSourceLength: Int,
    committed: DocumentCommitState?,
    incoming: DocumentCommitState,
): Boolean {
    if (incoming.chainEpoch != activeChainEpoch) return false
    if (incoming.options != activeOptions) return false
    if (incoming.revealedS1Length > currentSourceLength) return false
    if (committed == null || committed.chainEpoch != activeChainEpoch || committed.options != activeOptions) {
        return true
    }
    if (incoming.revealedS1Length > committed.revealedS1Length) return true
    if (committed.completionMode == CompletionMode.TERMINAL &&
        incoming.completionMode == CompletionMode.STREAMING_REPAIR
    ) return false
    if (incoming.revealedS1Length == committed.revealedS1Length &&
        committed.completionMode == CompletionMode.STREAMING_REPAIR &&
        incoming.completionMode == CompletionMode.TERMINAL
    ) return true
    return false
}

internal fun contentTypeOf(block: DocumentBlock): RowContentType = when (block) {
    is DocumentBlock.Paragraph -> RowContentType.PARAGRAPH
    is DocumentBlock.Heading -> RowContentType.HEADING
    is DocumentBlock.CodeFence -> RowContentType.CODE_BLOCK
    is DocumentBlock.ListBlock -> RowContentType.LIST_ITEM
    is DocumentBlock.Blockquote -> RowContentType.BLOCKQUOTE
    is DocumentBlock.Table -> RowContentType.TABLE
    is DocumentBlock.ThematicBreak -> RowContentType.THEMATIC_BREAK
    is DocumentBlock.MathBlock -> RowContentType.MATH_BLOCK
    is DocumentBlock.ImageBlock -> RowContentType.IMAGE_BLOCK
    is DocumentBlock.Details -> RowContentType.DETAILS
    is DocumentBlock.StyledContainer -> RowContentType.STYLED_CONTAINER
}
