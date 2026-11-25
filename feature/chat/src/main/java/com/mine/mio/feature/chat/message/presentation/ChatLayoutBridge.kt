package com.mine.mio.feature.chat.message.presentation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// A recovery consumes one actual page placement snapshot. Row callbacks never commit it.
internal class ChatLayoutBridge(initialConsumerKey: ConsumerKey) {
    private var tokenSeq = 0L
    private var passSeq = 0L
    private var placementSeq = 0L
    var activeConsumerKey: ConsumerKey = initialConsumerKey
        private set
    var activeTarget: ResumeTarget? = null
        private set
    private var placementLease by mutableStateOf(PlacementLease(initialConsumerKey, 0L))
    private var requiredMinRevisions: Map<RowKey, Long> = emptyMap()
    private var latestPresentationRevision = 0L
    private data class Pass(val token: PageLayoutPass, val facts: MutableMap<RowKey, PlacedRowFact>)
    private var pass: Pass? = null
    private val liveRows = LinkedHashMap<Any, () -> LivePlacedRow?>()
    fun registerLiveRow(owner: Any, read: () -> LivePlacedRow?) { liveRows[owner] = read }
    fun removeLiveRow(owner: Any) { liveRows.remove(owner) }
    private var pageOwner: Any? = null
    private var requestPlacement: (() -> Unit)? = null
    fun attachPage(owner: Any, request: () -> Unit) {
        check(pageOwner == null || pageOwner === owner) { "A layout bridge has one page owner" }
        pageOwner = owner
        requestPlacement = request
    }
    fun detachPage(owner: Any) {
        if (pageOwner !== owner) return
        pageOwner = null
        requestPlacement = null
        pass = null
    }
    fun requestPagePlacement() { requestPlacement?.invoke() }
    var isRecoveryPending = false
        private set
    var lastConfirmedReceipt: LayoutReceipt? = null
        private set

    fun capturePlacementLease(): PlacementLease = placementLease
    fun updateConsumerEpoch(newConsumerKey: ConsumerKey) {
        if (newConsumerKey == activeConsumerKey) return
        activeConsumerKey = newConsumerKey
        latestPresentationRevision = 0L
        invalidateActiveRecovery()
    }

    fun beginRecovery(
        messageId: String, chainEpoch: Long, targetSourceRevision: Long, targetS1Length: Int,
        readAnchor: ReadAnchor?, wasFollowing: Boolean, requiredRows: Map<RowKey, Long>,
    ): ResumeTarget {
        val token = ++tokenSeq
        return ResumeTarget(activeConsumerKey, token, messageId, chainEpoch, targetSourceRevision,
            targetS1Length, readAnchor, wasFollowing).also {
            activeTarget = it
            placementLease = PlacementLease(activeConsumerKey, token, ++placementSeq)
            pass = null
            requiredMinRevisions = requiredRows.toMap()
            isRecoveryPending = requiredRows.isNotEmpty()
            lastConfirmedReceipt = null
        }
    }

    fun remapRequiredRows(recoveryToken: Long, updated: Map<RowKey, Long>) {
        if (activeTarget?.recoveryToken != recoveryToken) return
        requiredMinRevisions = updated.toMap()
        // A fresh geometry/mapping uses a new placement lease while preserving the fixed source
        // target and recoveryToken. Cached or delayed rows must actually remeasure and place.
        placementLease = PlacementLease(activeConsumerKey, recoveryToken, ++placementSeq)
        isRecoveryPending = updated.isNotEmpty()
        lastConfirmedReceipt = null
        pass = null
        requestPagePlacement()
    }

    fun invalidateActiveRecovery() {
        placementLease = PlacementLease(activeConsumerKey, ++tokenSeq, ++placementSeq)
        activeTarget = null
        pass = null
        requiredMinRevisions = emptyMap()
        isRecoveryPending = false
        lastConfirmedReceipt = null
    }
    fun onPresentationPublished(revision: Long) { latestPresentationRevision = revision }

    fun beginLayoutPass(viewportHeightPx: Int, lease: PlacementLease = capturePlacementLease()): PageLayoutPass? {
        if (lease != placementLease) return null
        return PageLayoutPass(lease, ++passSeq, viewportHeightPx).also { pass = Pass(it, LinkedHashMap()) }
    }

    fun reportRowPlaced(fact: PlacedRowFact, lease: PlacementLease = capturePlacementLease()): Boolean {
        val current = pass ?: return false
        if (lease != placementLease || current.token.lease != lease) return false
        current.facts[fact.key] = fact
        return true
    }

    fun reportRowDisposed(key: RowKey, lease: PlacementLease = capturePlacementLease()): Boolean {
        if (lease != placementLease) return false
        pass?.facts?.remove(key)
        return true
    }

    fun endLayoutPass(token: PageLayoutPass, visibleKeys: Set<String>? = null): LayoutReceipt? {
        val current = pass?.takeIf { it.token == token } ?: return null
        pass = null
        if (token.lease != placementLease || !isRecoveryPending) return null
        val target = activeTarget ?: return null
        // Compose may place an invalidated cached child before its parent's placement block.
        // Query this page's actual visible nodes now; never relabel a cached fact or old lease.
        if (visibleKeys != null) current.facts.entries.removeAll { (key, fact) ->
            key.toString() !in visibleKeys || fact.bottomPx <= 0 || fact.topPx >= token.viewportHeightPx
        }
        if (visibleKeys != null) for (read in liveRows.values.toList()) {
            val placed = read() ?: continue
            if (placed.lease != token.lease || placed.fact.key.toString() !in visibleKeys) continue
            if (placed.fact.bottomPx <= 0 || placed.fact.topPx >= token.viewportHeightPx) continue
            current.facts[placed.fact.key] = placed.fact
        }
        val receipt = LayoutReceipt(activeConsumerKey, token.lease.recoveryToken, latestPresentationRevision,
            token.layoutPassId, requiredMinRevisions.keys.toSet(), current.facts.toMap(), token.viewportHeightPx)
        if (!receipt.satisfies(target, requiredMinRevisions, activeConsumerKey, target.recoveryToken)) return null
        isRecoveryPending = false
        lastConfirmedReceipt = receipt
        return receipt
    }

    // Pure state tests may finish an explicitly begun pass; no implicit pass or old geometry exists.
    fun evaluateLayoutPass(viewportHeightPx: Int): LayoutReceipt? {
        val token = pass?.token ?: return null
        if (token.viewportHeightPx != viewportHeightPx) return null
        return endLayoutPass(token)
    }
}
