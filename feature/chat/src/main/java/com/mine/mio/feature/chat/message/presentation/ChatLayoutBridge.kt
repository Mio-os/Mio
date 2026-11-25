package com.mine.mio.feature.chat.message.presentation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.concurrent.atomic.AtomicLong

// 页面级统一布局桥（取代分散的 HomeTextRecovery / reportRecoveryText）：
// 1) 固定单次恢复目标 ResumeTarget（后续新 token 绝不移动此目标）；
// 2) 收集每行真实摆放版本与几何事实形成 LayoutReceipt；
// 3) 仅在 consumerKey + recoveryToken + requiredRows 全部以真实 payloadRevision 摆放后确认恢复；
// 4) 用户显式新意图（如回底 / 主动滑离）立刻递增 recoveryToken 使一切旧回执失效；
// 5) 首现的滚动事务仍由 MessageScrollController 持有，桥只确认真实布局事实。
internal class ChatLayoutBridge(
    initialConsumerKey: ConsumerKey,
) {
    private val tokenSeq = AtomicLong(0L)
    private val passSeq = AtomicLong(0L)

    var activeConsumerKey: ConsumerKey = initialConsumerKey
        private set

    var activeTarget: ResumeTarget? = null
        private set

    private var placementLease by mutableStateOf(PlacementLease(initialConsumerKey, 0L))
    private var requiredMinRevisions: Map<RowKey, Long> = emptyMap()
    private val placedFacts = HashMap<RowKey, PlacedRowFact>()
    private var latestPresentationRevision: Long = 0L

    var isRecoveryPending: Boolean = false
        private set

    var lastConfirmedReceipt: LayoutReceipt? = null
        private set

    // Capture while composing the row, never when a delayed placement callback arrives.
    // Snapshot observation also makes an unchanged row remeasure for a new recovery.
    fun capturePlacementLease(): PlacementLease = placementLease

    fun updateConsumerEpoch(newConsumerKey: ConsumerKey) {
        if (newConsumerKey != activeConsumerKey) {
            activeConsumerKey = newConsumerKey
            latestPresentationRevision = 0L
            invalidateActiveRecovery()
        }
    }

    // 固定一次恢复目标（例如 Home 返回时一次性捕获）：返回本次事务唯一 recoveryToken。
    fun beginRecovery(
        messageId: String,
        chainEpoch: Long,
        targetSourceRevision: Long,
        targetS1Length: Int,
        readAnchor: ReadAnchor?,
        wasFollowing: Boolean,
        requiredRows: Map<RowKey, Long>,
    ): ResumeTarget {
        val token = tokenSeq.incrementAndGet()
        val target = ResumeTarget(
            consumerKey = activeConsumerKey,
            recoveryToken = token,
            messageId = messageId,
            chainEpoch = chainEpoch,
            targetSourceRevision = targetSourceRevision,
            targetS1Length = targetS1Length,
            readAnchor = readAnchor,
            wasFollowing = wasFollowing,
        )
        activeTarget = target
        placementLease = PlacementLease(activeConsumerKey, token)
        placedFacts.clear()
        requiredMinRevisions = requiredRows
        isRecoveryPending = requiredRows.isNotEmpty()
        lastConfirmedReceipt = null
        return target
    }

    // 分片 split/merge 时更新目标所需的当前行集合（固定源检查点不变，只映射对应行键）。
    fun remapRequiredRows(recoveryToken: Long, updated: Map<RowKey, Long>) {
        val target = activeTarget ?: return
        if (target.recoveryToken != recoveryToken) return
        requiredMinRevisions = updated
    }

    // 用户新意图（显式回底、主动外层滑离、切换会话）立即撤销旧恢复事务，迟到回执全部作废。
    fun invalidateActiveRecovery() {
        placementLease = PlacementLease(activeConsumerKey, tokenSeq.incrementAndGet())
        activeTarget = null
        placedFacts.clear()
        requiredMinRevisions = emptyMap()
        isRecoveryPending = false
        lastConfirmedReceipt = null
    }

    fun onPresentationPublished(revision: Long) {
        latestPresentationRevision = revision
    }

    fun reportRowPlaced(fact: PlacedRowFact, lease: PlacementLease = capturePlacementLease()): Boolean {
        if (lease != placementLease) return false
        placedFacts[fact.key] = fact
        return true
    }

    fun reportRowDisposed(key: RowKey, lease: PlacementLease = capturePlacementLease()): Boolean {
        if (lease != placementLease) return false
        placedFacts.remove(key)
        return true
    }

    // Real row callbacks enter through one lease check before recording and evaluating.
    fun placeRowAndEvaluate(fact: PlacedRowFact, lease: PlacementLease, viewportHeightPx: Int): LayoutReceipt? {
        if (lease != placementLease) return null
        placedFacts[fact.key] = fact
        return evaluateCurrentLayout(viewportHeightPx)
    }

    // 页面布局 pass 结束时尝试确认恢复目标；仅采信归属当前 consumerKey 与有效布局周期的摆放事实。
    fun evaluateLayoutPass(viewportHeightPx: Int): LayoutReceipt? {
        return evaluateCurrentLayout(viewportHeightPx)
    }

    private fun evaluateCurrentLayout(viewportHeightPx: Int): LayoutReceipt? {
        val target = activeTarget ?: return null
        if (!isRecoveryPending) return null
        val receipt = LayoutReceipt(
            consumerKey = activeConsumerKey,
            recoveryToken = target.recoveryToken,
            presentationRevision = latestPresentationRevision,
            layoutPassId = passSeq.incrementAndGet(),
            requiredRows = requiredMinRevisions.keys,
            placedRows = placedFacts.toMap(),
            viewportHeightPx = viewportHeightPx,
        )
        val satisfied = receipt.satisfies(
            target = target,
            requiredMinPayloadRevisions = requiredMinRevisions,
            activeConsumerKey = activeConsumerKey,
            activeRecoveryToken = target.recoveryToken,
        )
        if (satisfied) {
            isRecoveryPending = false
            lastConfirmedReceipt = receipt
            return receipt
        }
        return null
    }

}
