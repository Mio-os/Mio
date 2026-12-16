package com.mine.mio.feature.chat

import com.mine.mio.core.domain.session.AgentLiveView
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.TokenUsage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

// 单源消息时间线 Store（全主线程 Main.immediate 单写入器）：
// - 彻底取代旧 _uiState + _live + running + live 四流 combine 与 withLive 叠加层；
// - 每个会话只维护一份权威 messages/versions 与回合态，流式增量、0ms 原位升格、发送乐观态与重生成均为单步原子写入；
// - 发送瞬间只追用户行 + 置 PendingSend（零假助手占位气泡），首事件/首帧到达时原地建立真实助手消息。
internal class ChatTimelineStore(
    internal val _uiState: MutableStateFlow<ChatUiState>,
    scheduleFlushDelayed: (delayMs: Long, block: () -> Unit) -> Unit,
) {
    constructor(
        _uiState: MutableStateFlow<ChatUiState>,
        scheduleFlush: (block: () -> Unit) -> Unit,
    ) : this(_uiState, { _, block -> scheduleFlush(block) })

    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    private val sessions = HashMap<String, SessionTimeline>()
    private val replyToSession = HashMap<String, String>()
    private val coalescer = AdaptiveDeltaDepot(scheduleFlushDelayed = scheduleFlushDelayed, onFlush = ::applyCoalescedFrame)

    fun setScrollPaused(paused: Boolean) = coalescer.setScrollPaused(paused)

    fun isGenerating(sessionId: String?): Boolean {
        val key = keyOf(sessionId)
        return sessions[key]?.isGenerating() == true
    }

    fun isReplySettled(sessionId: String, replyId: String): Boolean {
        val st = sessions[sessionId] ?: return false
        return replyId in st.settledReplyIds && st.activeReply?.replyId != replyId
    }

    fun activeReplyMessage(sessionId: String): ChatMessage? {
        val st = sessions[sessionId] ?: return null
        val active = st.activeReply?.takeIf { it.hasBubble } ?: return null
        val pendingParts = coalescer.snapshotParts(active.replyId) ?: active.parts
        return active.toMessage(pendingParts)
    }

    // Home 返回采样：包含 coalescer 尚未落屏的最新尾帧（不强行刷出）。
    fun snapshotMessages(sessionId: String): List<ChatMessage> {
        val st = sessions[sessionId] ?: return _uiState.value.takeIf { it.sessionId == sessionId }?.messages.orEmpty()
        val active = st.activeReply?.takeIf { it.hasBubble && st.newerCount == 0 } ?: return st.messages
        val pendingParts = coalescer.snapshotParts(active.replyId) ?: return st.messages
        if (pendingParts === active.parts) return st.messages
        return upsertMessage(st.messages, active.toMessage(pendingParts), active.replacedId)
    }

    fun beginSend(sessionId: String?, pending: PendingSend) {
        val key = keyOf(sessionId)
        val st = timelineOf(key)
        val priorVersions = st.versions.takeIf { st.messages.none { m -> m.role == com.mine.mio.core.model.ChatRole.User } }
        st.pendingSend = pending.copy(rollbackVersions = priorVersions)
        if (st.newerCount == 0 && st.messages.none { it.id == pending.userMessage.id }) {
            st.messages = st.messages + pending.userMessage
        }
        st.versions = collapseVersionsIfHasUser(st.messages, st.versions)
        if (isActiveSession(sessionId)) {
            _uiState.update { cur ->
                applyProjection(
                    cur.copy(
                        draft = "",
                        attachments = emptyList(),
                        sentMessageId = pending.userMessage.id,
                    ),
                    st,
                )
            }
        }
    }

    fun adoptNullSession(realSessionId: String, optimistic: List<ChatMessage>): List<ChatMessage> {
        val draftTimeline = sessions.remove(NULL_SESSION_KEY)
        val st = timelineOf(realSessionId)
        val merged = mergeAdoptedMessages(optimistic, st.messages)
        val ids = merged.mapTo(HashSet()) { it.id }
        st.messages = merged
        st.versions = collapseVersionsIfHasUser(merged, (_uiState.value.versions + st.versions).filterKeys { it in ids })
        st.hasOlder = false
        st.newerCount = 0
        st.loadingOlder = false
        st.sessionLoading = false
        if (draftTimeline != null) {
            st.settledReplyIds.addAll(draftTimeline.settledReplyIds)
            val draftPending = draftTimeline.pendingSend
            val turnAlreadyEnded = st.turn.phase == AgentLiveView.Phase.FAILED ||
                st.turn.phase == AgentLiveView.Phase.COMPLETED
            if (draftPending != null &&
                st.pendingSend == null &&
                st.activeReply == null &&
                draftPending.requestId !in st.settledReplyIds &&
                !turnAlreadyEnded
            ) {
                st.pendingSend = draftPending
            }
            if (st.pendingRegenerate == null) {
                st.pendingRegenerate = draftTimeline.pendingRegenerate
            }
            if (st.activeReply == null && draftTimeline.activeReply != null) {
                st.activeReply = draftTimeline.activeReply
                replyToSession[draftTimeline.activeReply!!.replyId] = realSessionId
            }
        }
        _uiState.update { cur ->
            applyProjection(
                cur.copy(
                    sessionId = realSessionId,
                    coldSessionRestore = false,
                    loadingOlder = false,
                    sessionLoading = false,
                ),
                st,
            )
        }
        return st.messages
    }

    fun rollbackSend(sessionId: String?, requestId: String, restoreDraft: String? = null, restoreAttachments: List<ChatMessagePart> = emptyList()) {
        val key = keyOf(sessionId)
        val st = sessions[key] ?: return
        val pending = st.pendingSend?.takeIf { it.requestId == requestId }
        val userMsgId = pending?.userMessage?.id ?: "user_$requestId"
        if (pending != null) st.pendingSend = null
        st.messages = st.messages.filterNot { it.id == userMsgId }
        pending?.rollbackVersions?.let { if (st.messages.none { m -> m.role == com.mine.mio.core.model.ChatRole.User }) st.versions = it }
        if (isActiveSession(sessionId)) {
            _uiState.update { cur ->
                val base = cur.copy(
                    sentMessageId = cur.sentMessageId.takeUnless { it == userMsgId },
                    draft = if (restoreDraft != null) cur.draft.ifBlank { restoreDraft } else cur.draft,
                    attachments = if (restoreAttachments.isNotEmpty()) restoreAttachments + cur.attachments else cur.attachments,
                )
                applyProjection(base, st)
            }
        }
    }

    fun beginRegenerate(sessionId: String, pending: PendingRegenerate) {
        val st = timelineOf(sessionId)
        st.settledReplyIds.remove(pending.replyId)
        st.pendingRegenerate = st.applySingleTrackRegenerate(pending)
        publishIfActive(sessionId, st)
    }

    fun rollbackRegenerate(sessionId: String, replyId: String) {
        val st = sessions[sessionId] ?: return
        val rolled = st.pendingRegenerate?.takeIf { it.replyId == replyId }
        if (rolled != null) {
            st.pendingRegenerate = null
            st.restoreRegenerateRollback(rolled)
        }
        if (st.activeReply?.replyId == replyId) {
            coalescer.clear(replyId)
            replyToSession.remove(replyId)
            st.activeReply = null
            st.recordSettled(replyId)
        }
        publishIfActive(sessionId, st)
    }

    fun onReplyStarted(sessionId: String, replyId: String?) {
        val st = timelineOf(sessionId)
        val rid = replyId?.takeIf(String::isNotBlank)
            ?: st.pendingRegenerate?.replyId
            ?: st.pendingSend?.requestId
            ?: return
        st.settledReplyIds.remove(rid)
        val previous = st.activeReply
        if (previous != null && previous.replyId != rid) {
            coalescer.clear(previous.replyId)
            replyToSession.remove(previous.replyId)
            st.recordSettled(previous.replyId)
        }
        val fromSend = st.pendingSend?.takeIf { it.requestId == rid || replyId != null }
        if (fromSend != null) st.pendingSend = null
        val fromRegen = st.pendingRegenerate?.takeIf { it.replyId == rid }
        if (fromRegen != null) st.pendingRegenerate = null

        val existing = st.activeReply?.takeIf { it.replyId == rid }
        if (existing == null) {
            st.activeReply = ActiveReply(
                replyId = rid,
                replacedId = fromRegen?.replacedId,
                slotId = fromRegen?.slotId,
                assistantId = fromRegen?.assistantId ?: fromSend?.assistantId.orEmpty(),
                modelId = fromRegen?.modelId ?: fromSend?.modelId,
                createdAt = fromRegen?.createdAt ?: fromSend?.createdAt ?: System.currentTimeMillis(),
            )
            replyToSession[rid] = sessionId
        }
        publishIfActive(sessionId, st)
    }

    fun submitParts(sessionId: String, replyId: String?, parts: List<ChatMessagePart>) {
        val rid = ensureActiveForFrame(sessionId, replyId) ?: return
        coalescer.submitParts(rid, parts)
    }

    fun submitPartDeltas(
        sessionId: String,
        replyId: String?,
        deltas: List<com.mine.mio.core.model.PartDelta>,
    ) {
        if (deltas.isEmpty()) return
        val rid = ensureActiveForFrame(sessionId, replyId) ?: return
        coalescer.submitPartDeltas(rid, deltas)
    }

    fun submitStats(sessionId: String, replyId: String?, usage: TokenUsage, stats: GenerationStats) {
        val rid = ensureActiveForFrame(sessionId, replyId) ?: return
        coalescer.submitStats(rid, usage, stats)
    }

    fun flush(replyId: String) {
        coalescer.flushNow(replyId)
    }

    // 单轨 0ms 原位升格：同一帧原子替换终态 ChatMessage、更新 versions、摘除 activeReply 与运行态。
    fun commitReply(
        sessionId: String,
        message: ChatMessage,
        slotVersions: List<String>? = null,
        baseCache: SessionCache? = null,
    ): SessionCache? {
        val st = timelineOf(sessionId)
        val liveId = message.id
        val replacedId = st.activeReply?.takeIf { it.replyId == liveId }?.replacedId
            ?: st.pendingRegenerate?.takeIf { it.replyId == liveId }?.replacedId
        coalescer.clear(liveId)
        replyToSession.remove(liveId)
        if (st.activeReply?.replyId == liveId) st.activeReply = null
        if (st.pendingSend?.requestId == liveId) st.pendingSend = null
        if (st.pendingRegenerate?.replyId == liveId) st.pendingRegenerate = null
        st.recordSettled(liveId)
        if (st.turn.replyId == null || st.turn.replyId == liveId) {
            st.turn = st.turn.copy(running = false, phase = null, replyId = null)
        }
        val base = when {
            st.newerCount == 0 && st.messages.isNotEmpty() ->
                SessionCache(st.messages, st.versions, st.hasOlder, st.newerCount)
            baseCache != null -> baseCache
            else -> return null
        }
        if (base.newerCount > 0) return null
        val committed = base.withCommittedMessage(message, slotVersions, replacedId)
        st.messages = committed.messages
        st.versions = committed.versions
        st.hasOlder = committed.hasOlder
        st.newerCount = committed.newerCount
        st.sessionLoading = false
        publishIfActive(sessionId, st)
        return committed
    }

    // 非助手消息落库原位合并（例如用户消息落库 SSE）：只按 ID 原位更新气泡，不干扰本轮运行态/activeReply/settledReplyIds。
    fun commitUserMessage(
        sessionId: String,
        message: ChatMessage,
        slotVersions: List<String>? = null,
        baseCache: SessionCache? = null,
    ): SessionCache? {
        val st = timelineOf(sessionId)
        val base = when {
            st.newerCount == 0 && st.messages.isNotEmpty() ->
                SessionCache(st.messages, st.versions, st.hasOlder, st.newerCount)
            baseCache != null -> baseCache
            else -> {
                if (st.newerCount == 0) {
                    st.messages = upsertMessage(st.messages, message)
                    publishIfActive(sessionId, st)
                }
                return null
            }
        }
        if (base.newerCount > 0) return null
        val committed = base.withCommittedMessage(message, slotVersions)
        st.messages = committed.messages
        st.versions = committed.versions
        st.hasOlder = committed.hasOlder
        st.newerCount = committed.newerCount
        st.sessionLoading = false
        publishIfActive(sessionId, st)
        return committed
    }

    fun finishReply(sessionId: String, replyId: String?) {
        val st = sessions[sessionId] ?: return
        val rid = replyId ?: st.activeReply?.replyId
        if (rid != null) {
            coalescer.clear(rid)
            replyToSession.remove(rid)
            st.recordSettled(rid)
            if (st.activeReply?.replyId == rid) st.activeReply = null
            if (st.pendingSend?.requestId == rid || st.activeReply == null) st.pendingSend = null
            if (st.pendingRegenerate?.replyId == rid || st.activeReply == null) st.pendingRegenerate = null
            if (st.turn.replyId == null || st.turn.replyId == rid) {
                st.turn = st.turn.copy(running = false, phase = null, replyId = null)
            }
        } else if (st.activeReply == null) {
            st.pendingSend = null
            st.pendingRegenerate = null
            st.turn = ObservedTurn()
        }
        publishIfActive(sessionId, st)
    }

    fun clearPendingOnFailure(sessionId: String) {
        val st = sessions[sessionId] ?: return
        st.pendingSend = null
        st.pendingRegenerate = null
        if (st.activeReply == null) {
            st.turn = st.turn.copy(running = false, phase = AgentLiveView.Phase.FAILED, replyId = null)
        }
        publishIfActive(sessionId, st)
    }

    fun clearSessionLive(sessionId: String) {
        val st = sessions[sessionId] ?: return
        st.activeReply?.let {
            coalescer.clear(it.replyId)
            replyToSession.remove(it.replyId)
            st.recordSettled(it.replyId)
        }
        st.activeReply = null
        st.pendingSend = null
        st.pendingRegenerate = null
        st.turn = ObservedTurn()
        publishIfActive(sessionId, st)
    }

    fun applyObservedTurn(sessionId: String, running: Boolean, live: AgentLiveView?) {
        val st = timelineOf(sessionId)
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
        if (st.turn == next) return
        st.turn = next
        publishIfActive(sessionId, st)
    }

    fun applyWindow(sessionId: String, cache: SessionCache, reconcileIdle: Boolean = false) {
        val st = timelineOf(sessionId)
        if (reconcileIdle) {
            st.activeReply?.let {
                coalescer.clear(it.replyId)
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
        if (active != null && active.hasBubble && cache.newerCount == 0) {
            val persisted = merged.firstOrNull { it.id == active.replyId }
            if (persisted != null && persisted.finishedAt != null) {
                coalescer.clear(active.replyId)
                replyToSession.remove(active.replyId)
                st.recordSettled(active.replyId)
                st.activeReply = null
            } else {
                merged = upsertMessage(merged, active.toMessage(), active.replacedId)
            }
        }
        st.messages = merged
        st.versions = cache.versions
        st.hasOlder = cache.hasOlder
        st.newerCount = cache.newerCount
        st.sessionLoading = false
        publishIfActive(sessionId, st)
    }

    fun applySessionSwitchPlaceholder(
        sessionId: String?,
        placeholder: SessionCache?,
        draft: String,
        coldRestore: Boolean,
        keepSentId: Boolean,
    ) {
        val key = keyOf(sessionId)
        val st = timelineOf(key)
        if (placeholder != null) {
            applyWindow(key, placeholder, reconcileIdle = false)
        } else if (sessionId != null) {
            st.messages = emptyList()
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
        st.loadingOlder = false
        _uiState.update { cur ->
            applyProjection(
                cur.copy(
                    sessionId = sessionId,
                    coldSessionRestore = coldRestore,
                    sentMessageId = cur.sentMessageId.takeIf { keepSentId },
                    draft = draft,
                    attachments = emptyList(),
                    loadingOlder = false,
                    sessionLoading = sessionId != null && placeholder == null,
                ),
                st,
            )
        }
    }

    fun setLoadingOlder(sessionId: String?, loading: Boolean) {
        val key = keyOf(sessionId)
        sessions[key]?.loadingOlder = loading
        if (isActiveSession(sessionId)) {
            _uiState.update { it.copy(loadingOlder = loading) }
        }
    }

    fun clearSessionLoading(sessionId: String?) {
        val key = keyOf(sessionId)
        val st = sessions[key] ?: return
        if (!st.sessionLoading) return
        st.sessionLoading = false
        publishIfActive(key, st)
    }

    // 虚拟开场白投影：经单源表统一维护，确保首发 beginSend 时不丢虚拟开场白预览。
    fun applyVirtualGreeting(
        isVirtual: (String) -> Boolean,
        virtual: ChatMessage?,
        versionIds: List<String>?,
    ) {
        val sid = _uiState.value.sessionId
        val key = keyOf(sid)
        val st = timelineOf(key)
        val restMessages = st.messages.filterNot { isVirtual(it.id) }
        val restVersions = st.versions.filterKeys { !isVirtual(it) }
        if (virtual == null || versionIds == null) {
            st.messages = restMessages
            st.versions = restVersions
        } else {
            st.messages = listOf(virtual) + restMessages
            st.versions = restVersions + (virtual.id to versionIds)
        }
        publishIfActive(key, st)
    }

    fun clearAll() {
        coalescer.clearAll()
        replyToSession.clear()
        sessions.clear()
        _uiState.update {
            it.copy(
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
        }
    }

    private fun ensureActiveForFrame(sessionId: String, replyId: String?): String? {
        val st = timelineOf(sessionId)
        val rid = replyId?.takeIf(String::isNotBlank) ?: st.activeReply?.replyId ?: return null
        if (rid in st.settledReplyIds && st.activeReply?.replyId != rid) return null
        if (st.activeReply?.replyId != rid) {
            onReplyStarted(sessionId, rid)
        }
        return rid
    }

    private fun applyCoalescedFrame(
        replyId: String,
        parts: List<ChatMessagePart>,
        usage: TokenUsage?,
        stats: GenerationStats?,
    ) {
        val sid = replyToSession[replyId] ?: return
        val st = sessions[sid] ?: return
        val active = st.activeReply?.takeIf { it.replyId == replyId } ?: return
        active.parts = parts
        active.usage = usage
        active.stats = stats
        if (parts.isNotEmpty()) {
            active.hasBubble = true
        }
        if (active.hasBubble && st.newerCount == 0) {
            st.messages = upsertMessage(st.messages, active.toMessage(), active.replacedId)
        }
        publishIfActive(sid, st)
    }

    private fun publishIfActive(sessionId: String, st: SessionTimeline) {
        if (!isActiveSession(sessionId.takeUnless { it == NULL_SESSION_KEY })) return
        _uiState.update { cur -> applyProjection(cur, st) }
    }

    private fun applyProjection(base: ChatUiState, st: SessionTimeline): ChatUiState {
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

    private fun timelineOf(key: String): SessionTimeline = sessions.getOrPut(key) { SessionTimeline() }

    private fun isActiveSession(sessionId: String?): Boolean = _uiState.value.sessionId == sessionId

    private fun keyOf(sessionId: String?): String = sessionId ?: NULL_SESSION_KEY

    internal companion object {
        private const val NULL_SESSION_KEY = ""

        fun upsertMessage(list: List<ChatMessage>, message: ChatMessage, replacedId: String? = null): List<ChatMessage> {
            val last = list.lastIndex
            if (last >= 0 && (list[last].id == message.id || (replacedId != null && list[last].id == replacedId))) {
                return ArrayList(list).apply { this[last] = message }
            }
            var idx = list.indexOfFirst { it.id == message.id }
            if (idx < 0 && replacedId != null) idx = list.indexOfFirst { it.id == replacedId }
            return if (idx >= 0) ArrayList(list).apply { this[idx] = message } else list + message
        }
    }
}
