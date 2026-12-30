package com.mine.mio.feature.chat

import com.mine.mio.core.domain.session.AgentLiveView
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart

internal const val MAX_INACTIVE_TIMELINE_SESSIONS = 32

internal fun projectTimelineUiState(base: ChatUiState, st: SessionTimeline): ChatUiState {
    val visibleReply = st.activeReply?.takeIf { st.newerCount == 0 && it.hasBubble }
    val hasRunningHook = visibleReply?.parts?.any { it is ChatMessagePart.Hook && it.running } == true
    val turnTerminal = st.turn.phase == AgentLiveView.Phase.COMPLETED ||
        st.turn.phase == AgentLiveView.Phase.FAILED
    val awaitingBeforeBubble = st.activeReply != null && !st.activeReply!!.hasBubble && !turnTerminal
    val awaitingModel = st.pendingSend != null ||
        st.pendingRegenerate != null ||
        awaitingBeforeBubble ||
        st.turn.phase == AgentLiveView.Phase.ASSEMBLING ||
        st.turn.phase == AgentLiveView.Phase.AWAITING_FIRST
    return base.copy(
        messages = st.messages,
        versions = st.versions,
        hasOlder = st.hasOlder,
        newerCount = st.newerCount,
        loadingOlder = st.loadingOlder,
        sessionLoading = st.sessionLoading,
        liveReplyId = visibleReply?.replyId,
        activeRunId = st.turn.runId,
        generating = st.isGenerating(),
        awaitingFirstToken = (awaitingModel && !hasRunningHook) || st.turn.retry != null,
        flowNode = st.turn.flowNode,
        activityLabel = st.turn.activityLabel,
        retrying = st.turn.retry,
    )
}

internal fun buildClearedTimelineUiState(cur: ChatUiState): ChatUiState = cur.copy(
    sessionId = null,
    coldSessionRestore = false,
    sentMessageId = null,
    draft = "",
    attachments = emptyList(),
    messages = emptyList(),
    versions = emptyMap(),
    hasOlder = false,
    newerCount = 0,
    loadingOlder = false,
    sessionLoading = false,
    generating = false,
    liveReplyId = null,
    activeRunId = null,
    awaitingFirstToken = false,
    flowNode = null,
    activityLabel = null,
    retrying = null,
)

internal fun upsertTimelineMessage(
    list: List<ChatMessage>,
    message: ChatMessage,
    replacedId: String? = null,
): List<ChatMessage> {
    val last = list.lastIndex
    if (last >= 0 && (list[last].id == message.id || (replacedId != null && list[last].id == replacedId))) {
        return ArrayList(list).apply { this[last] = message }
    }
    var idx = list.indexOfFirst { it.id == message.id }
    if (idx < 0 && replacedId != null) idx = list.indexOfFirst { it.id == replacedId }
    return if (idx >= 0) ArrayList(list).apply { this[idx] = message } else list + message
}

internal fun reconcileFinishedReplyTurn(st: SessionTimeline, replyId: String, clearWhenNoActive: Boolean = false) {
    if (st.pendingSend?.requestId == replyId || (clearWhenNoActive && st.activeReply == null)) {
        st.pendingSend = null
    }
    if (st.pendingRegenerate?.replyId == replyId || (clearWhenNoActive && st.activeReply == null)) {
        st.pendingRegenerate = null
    }
    if (st.turn.replyId == null || st.turn.replyId == replyId) {
        st.turn = st.turn.copy(running = false, phase = null, replyId = null, retry = null)
    }
}

internal fun adoptDraftTimelineState(
    target: SessionTimeline,
    draft: SessionTimeline,
    realSessionId: String,
    replyToSession: MutableMap<String, String>,
    clearCoalescer: (String) -> Unit,
) {
    target.settledReplyIds.addAll(draft.settledReplyIds)
    val draftPending = draft.pendingSend
    val turnAlreadyEnded = target.turn.phase == AgentLiveView.Phase.FAILED ||
        target.turn.phase == AgentLiveView.Phase.COMPLETED
    if (draftPending != null &&
        target.pendingSend == null &&
        target.activeReply == null &&
        draftPending.requestId !in target.settledReplyIds &&
        !turnAlreadyEnded
    ) {
        target.pendingSend = draftPending
    }
    if (target.pendingRegenerate == null) {
        target.pendingRegenerate = draft.pendingRegenerate
    }
    val draftActive = draft.activeReply
    if (draftActive != null) {
        val draftAlreadySettled = draftActive.replyId in target.settledReplyIds || turnAlreadyEnded
        when {
            draftAlreadySettled -> {
                clearCoalescer(draftActive.replyId)
                replyToSession.remove(draftActive.replyId)
            }
            target.activeReply == null -> {
                target.activeReply = draftActive
                replyToSession[draftActive.replyId] = realSessionId
            }
            draftActive.replyId != target.activeReply?.replyId -> {
                clearCoalescer(draftActive.replyId)
                replyToSession.remove(draftActive.replyId)
            }
            else -> {
                replyToSession[draftActive.replyId] = realSessionId
            }
        }
    }
}

internal fun resetPlaceholderTimeline(st: SessionTimeline, sessionId: String?) {
    if (sessionId != null) {
        val activeBubble = st.activeReply?.takeIf { it.hasBubble }?.toMessage()
        st.messages = if (activeBubble != null) listOf(activeBubble) else emptyList()
        st.versions = emptyMap()
        st.hasOlder = false
        st.newerCount = 0
        st.sessionLoading = true
    } else {
        st.messages = emptyList()
        st.versions = emptyMap()
        st.hasOlder = false
        st.newerCount = 0
        st.sessionLoading = false
    }
}

internal fun applyObservedTurnState(st: SessionTimeline, running: Boolean, live: AgentLiveView?): Boolean {
    // 若该 replyId 刚由 commitReply 原子落定，不被晚一帧的旧 running=true 回弹。
    val settledLive = live?.replyId != null && live.replyId in st.settledReplyIds && st.activeReply?.replyId != live.replyId
    val next = ObservedTurn(
        running = if (settledLive) false else running,
        replyId = if (settledLive) null else live?.replyId,
        runId = if (settledLive) null else live?.runId,
        phase = if (settledLive) null else live?.phase,
        flowNode = if (settledLive) null else live?.flowNode,
        activityLabel = if (settledLive) null else live?.activity?.label?.takeIf(String::isNotBlank),
        retry = if (settledLive) null else live?.retry,
    )
    if (st.turn == next) return false
    st.turn = next
    return true
}

internal fun mergeWindowIntoTimeline(
    st: SessionTimeline,
    cache: SessionCache,
    reconcileIdle: Boolean,
    replyToSession: MutableMap<String, String>,
    clearCoalescer: (String) -> Unit,
) {
    if (reconcileIdle) {
        st.activeReply?.let {
            clearCoalescer(it.replyId)
            replyToSession.remove(it.replyId)
            st.recordSettled(it.replyId)
        }
        st.activeReply = null
        st.pendingSend = null
        st.pendingRegenerate = null
        st.turn = ObservedTurn()
    }
    var merged = cache.messages
    val pendingSend = st.pendingSend
    if (pendingSend != null && cache.newerCount == 0 && merged.none { it.id == pendingSend.userMessage.id }) {
        merged = merged + pendingSend.userMessage
    }
    val active = st.activeReply
    if (active != null && cache.newerCount == 0) {
        val persisted = merged.firstOrNull { it.id == active.replyId }
        if (persisted != null && persisted.finishedAt != null) {
            clearCoalescer(active.replyId)
            replyToSession.remove(active.replyId)
            st.recordSettled(active.replyId)
            st.activeReply = null
            reconcileFinishedReplyTurn(st, active.replyId)
        } else {
            if (persisted != null && persisted.finishedAt == null) {
                if (active.slotId == null) active.slotId = persisted.slotId
                if (active.modelId.isNullOrBlank()) active.modelId = persisted.modelId
                if (!active.hasAuthoritativeCreatedAt && persisted.createdAt > 0L) {
                    active.createdAt = persisted.createdAt
                    active.hasAuthoritativeCreatedAt = true
                }
                if (!active.hasBubble && persisted.parts.any { it !is ChatMessagePart.NativeState }) {
                    active.parts = persisted.parts
                    if (active.usage == null) active.usage = persisted.usage
                    if (active.stats == null) active.stats = persisted.stats
                    active.hasBubble = true
                }
            }
            if (active.hasBubble) {
                merged = upsertTimelineMessage(merged, active.toMessage(), active.replacedId)
            }
        }
    } else {
        val turnReplyId = st.turn.replyId
        if (turnReplyId != null && cache.newerCount == 0) {
            val persistedTurn = merged.firstOrNull { it.id == turnReplyId && it.finishedAt != null }
            if (persistedTurn != null) {
                st.recordSettled(turnReplyId)
                reconcileFinishedReplyTurn(st, turnReplyId)
            }
        }
    }
    st.messages = merged
    st.versions = cache.versions
    st.hasOlder = cache.hasOlder
    st.newerCount = cache.newerCount
    st.sessionLoading = false
}

internal fun applyVirtualGreetingState(
    st: SessionTimeline,
    isVirtual: (String) -> Boolean,
    virtual: ChatMessage?,
    versionIds: List<String>?,
) {
    val restMessages = st.messages.filterNot { isVirtual(it.id) }
    val restVersions = st.versions.filterKeys { !isVirtual(it) }
    if (virtual == null || versionIds == null) {
        st.messages = restMessages
        st.versions = restVersions
    } else {
        st.messages = listOf(virtual) + restMessages
        st.versions = restVersions + (virtual.id to versionIds)
    }
}

internal fun evictInactiveTimelines(
    sessions: LinkedHashMap<String, SessionTimeline>,
    activeKey: String,
    pinnedKey: String,
    maxInactive: Int = MAX_INACTIVE_TIMELINE_SESSIONS,
) {
    var inactiveCount = 0
    for ((key, timeline) in sessions) {
        if (isInactiveTimeline(key, timeline, activeKey)) inactiveCount++
    }
    if (inactiveCount <= maxInactive) return
    val iter = sessions.entries.iterator()
    while (inactiveCount > maxInactive && iter.hasNext()) {
        val (key, timeline) = iter.next()
        if (isInactiveTimeline(key, timeline, activeKey) && key != pinnedKey) {
            iter.remove()
            inactiveCount--
        }
    }
}

private fun isInactiveTimeline(
    key: String,
    timeline: SessionTimeline,
    activeKey: String,
): Boolean = key != activeKey && !timeline.isGenerating()
