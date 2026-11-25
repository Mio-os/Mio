package com.mine.mio.feature.chat.message.presentation

import com.mine.mio.feature.chat.message.document.EndpointAffinity
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.SourceSpan

// 文档级读锚：不单靠 (rowKey, offsetPx)，跨段落→表格/分片 split-merge/字体缩放仍可按源区间恢复。
data class ReadAnchor(
    val messageId: String,
    val partKey: PartKey,
    val blockSlotId: String,
    val s1Span: SourceSpan,
    val affinity: EndpointAffinity = EndpointAffinity.LEADING,
    val viewportOffsetPx: Int = 0,
    val innerScrollPx: Int = 0,
    val textPosition: Boolean = false,
    val expanded: Boolean? = null,
)

// 固定恢复目标检查点（例如 Home 返回时一次性捕获）：
// 后续持续到达的新 token 绝不移动 targetSourceRevision / targetS1Length；新用户意图可直接覆盖作废。
data class ResumeTarget(
    val consumerKey: ConsumerKey,
    val recoveryToken: Long,
    val messageId: String,
    val chainEpoch: Long,
    val targetSourceRevision: Long,
    val targetS1Length: Int,
    val readAnchor: ReadAnchor?,
    val wasFollowing: Boolean,
)

// Immutable ownership captured before measuring a row; an old callback cannot adopt a new recovery.
data class PlacementLease(val consumerKey: ConsumerKey, val recoveryToken: Long, val placementEpoch: Long = 0L)

// Created by the page's real placement transaction; no row can invent a page cycle.
data class PageLayoutPass(val lease: PlacementLease, val layoutPassId: Long, val viewportHeightPx: Int)

// 单行真实测量与摆放事实：actualPayloadRevision 证明该行摆放的是目标合法产物，而非尺寸相同的旧稿。
data class PlacedRowFact(
    val key: RowKey,
    val actualPayloadRevision: Long,
    val topPx: Int,
    val bottomPx: Int,
    val naturalHeightPx: Int,
)

// Live node query result: ownership belongs to its last actual measure/place, coordinates
// are sampled by the page at commit. Only the current visible Lazy keys may participate.
internal data class LivePlacedRow(val lease: PlacementLease, val fact: PlacedRowFact)

// 页面级统一布局确认回执（取代分散的 HomeTextRecovery / reportRecoveryText）：
// 仅表述真实布局事实（非 GPU 绘制完成），需同时核对 consumerEpoch/recoveryToken、
// requiredRows 挂载覆盖、每行 actualPayloadRevision 与真实几何尺寸。
data class LayoutReceipt(
    val consumerKey: ConsumerKey,
    val recoveryToken: Long?,
    val presentationRevision: Long,
    val layoutPassId: Long,
    val requiredRows: Set<RowKey>,
    val placedRows: Map<RowKey, PlacedRowFact>,
    val viewportHeightPx: Int,
) {
    fun satisfies(
        target: ResumeTarget,
        requiredMinPayloadRevisions: Map<RowKey, Long>,
        activeConsumerKey: ConsumerKey,
        activeRecoveryToken: Long?,
    ): Boolean {
        if (consumerKey != activeConsumerKey || target.consumerKey != activeConsumerKey) return false
        if (activeRecoveryToken == null || recoveryToken != activeRecoveryToken || target.recoveryToken != activeRecoveryToken) {
            return false
        }
        if (requiredMinPayloadRevisions.isEmpty() || viewportHeightPx <= 0) return false
        for ((rowKey, minRevision) in requiredMinPayloadRevisions) {
            if (rowKey !in requiredRows) return false
            val placed = placedRows[rowKey] ?: return false
            if (placed.actualPayloadRevision < minRevision) return false
            if (placed.naturalHeightPx <= 0 || placed.bottomPx <= placed.topPx) return false
        }
        return true
    }
}
