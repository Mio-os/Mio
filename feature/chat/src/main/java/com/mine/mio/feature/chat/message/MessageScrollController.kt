package com.mine.mio.feature.chat.message

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.lazy.LazyLayoutScrollScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

// One owner for permission, explicit requests and scroll execution. Rendering reports geometry;
// it never decides that a temporary gap means the reader has abandoned the tail.
@Stable
internal class MessageScrollController(
    val list: LazyListState,
    val follow: FollowState,
    val touch: ListTouchFlag,
    val topStage: TopStageAnchor = TopStageAnchor(),
) {
    var foreground by mutableStateOf(true)
    var hasNewer by mutableStateOf(false)
    var rowsPending by mutableStateOf(false)
    var recovery by mutableStateOf<HomeTextRecovery?>(null)
    var pendingTail by mutableStateOf(false)
    var bottomPadding by mutableStateOf(0f)
    var autoScrollEnabled by mutableStateOf(true)
    var pinUserMessageEnabled by mutableStateOf(false)
    var requestedBottom by mutableStateOf(false)
        private set
    val userScrolling: Boolean get() = input.userScrolling
    private val expansions = mutableStateListOf<Expansion>()
    private val collapses = mutableStateListOf<Collapse>()
    val expanding: Boolean get() = expansions.isNotEmpty() || collapses.isNotEmpty()
    val awaitingExpansion: Boolean get() = expansions.any { it.pendingContent }

    private val environmentReady: Boolean
        get() = foreground && !hasNewer && !rowsPending && !touch.touching && !userScrolling &&
            !expanding && !recoveringHome

    val canFollow: Boolean
        get() = autoScrollEnabled && follow.isFollowing && environmentReady && !topStage.holdingAnchor

    val canMaintain: Boolean
        get() = (canFollow || (requestedBottom && environmentReady && !topStage.holdingAnchor))

    val recoveringHome: Boolean get() = follow.protectsHomeRead && (pendingTail || recovery?.ready != true)

    private fun clearTransitions() {
        expansions.clear()
        collapses.clear()
    }

    fun requestBottom(followAfter: Boolean = autoScrollEnabled) {
        topStage.clear()
        clearTransitions()
        if (followAfter) follow.follow() else follow.startDetached("autoScrollOff")
        requestedBottom = true
        ChatScrollProbe.ev("ctrl requestBottom") {
            "fg=$foreground newer=$hasNewer pend=$rowsPending rec=$recoveringHome uScr=$userScrolling prog=${list.isScrollInProgress} idx=${list.firstVisibleItemIndex} off=${list.firstVisibleItemScrollOffset} tot=${list.layoutInfo.totalItemsCount}"
        }
    }

    // 显式回底指令（点击回底 FAB / 发送新消息）：以同级 UserInput 抢占 LazyListState 互斥锁，
    // 立即取消在途惯性 fling 并当场回底，避免惯性期间被 !userScrolling 拦下形成延时跳底与连点穿透。
    @OptIn(ExperimentalFoundationApi::class)
    suspend fun jumpToBottom(followAfter: Boolean = autoScrollEnabled) {
        requestBottom(followAfter)
        if (!foreground) return
        if (hasNewer || rowsPending || recoveringHome) {
            ChatScrollProbe.ev("ctrl jumpWait") {
                "newer=$hasNewer pend=$rowsPending rec=$recoveringHome uScr=$userScrolling prog=${list.isScrollInProgress}"
            }
            stopActiveFling()
            return
        }
        ChatScrollProbe.ev("ctrl jumpEnter") {
            "req=$requestedBottom uScr=$userScrolling prog=${list.isScrollInProgress} idx=${list.firstVisibleItemIndex} off=${list.firstVisibleItemScrollOffset}"
        }
        list.scrollOrYield {
            scroll(MutatePriority.UserInput) {
                val layout = list.layoutInfo
                ChatScrollProbe.ev("ctrl jumpSnap") {
                    "tot=${layout.totalItemsCount} req=$requestedBottom idx=${list.firstVisibleItemIndex} off=${list.firstVisibleItemScrollOffset}"
                }
                if (layout.totalItemsCount > 0 && requestedBottom) {
                    snapToTail(layout.totalItemsCount - 1)
                    requestedBottom = false
                    ChatScrollProbe.ev("ctrl jumpDone") {
                        "idx=${list.firstVisibleItemIndex} off=${list.firstVisibleItemScrollOffset}"
                    }
                }
            }
        }
        ChatScrollProbe.ev("ctrl jumpExit") {
            "req=$requestedBottom uScr=$userScrolling prog=${list.isScrollInProgress} idx=${list.firstVisibleItemIndex} off=${list.firstVisibleItemScrollOffset}"
        }
    }

    // 发送后用户消息置顶：先用容器尾部余量留足一屏行程，等 LazyColumn 完成新 contentPadding.bottom 测量后
    // 平滑顶至视口上方（超长消息只露出底部 peekMaxPx）；回复展开触及底部锚线后余量自然归零，按 autoScrollEnabled 交棒。
    suspend fun pinMessageToTop(
        messageId: String,
        anchorRowIndex: () -> Int,
        peekMaxPx: Int,
    ) {
        clearTransitions()
        requestedBottom = false
        if (autoScrollEnabled) follow.follow() else follow.startDetached("autoScrollOff")
        topStage.programmaticScrolling = true
        try {
            if (!foreground) return
            stopActiveFling()
            var stageHeight = (list.layoutInfo.viewportEndOffset - bottomPadding).coerceAtLeast(0f)
            if (stageHeight <= 0f) {
                withFrameNanos {}
                stageHeight = (list.layoutInfo.viewportEndOffset - bottomPadding).coerceAtLeast(0f)
            }
            topStage.beginPin(messageId, stageHeight)
            // 等 LazyColumn 真正消费新 contentPadding.bottom（含 stageSlackDp）且目标行已入列后再滚，
            // 避免在测量完成前 animateScrollToItem 被旧最大滚动行程截断。
            val expectedAfterPadding = (bottomPadding + stageHeight).toInt() - 4
            withTimeoutOrNull(300L) {
                snapshotFlow {
                    val info = list.layoutInfo
                    val idx = anchorRowIndex()
                    idx in 0 until info.totalItemsCount &&
                        !rowsPending &&
                        info.afterContentPadding >= expectedAfterPadding
                }.first { it }
            }
            val targetIndex = anchorRowIndex()
            if (targetIndex < 0) {
                topStage.clear()
                return
            }
            val measuredSize = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == targetIndex }?.size ?: 0
            val initialOffset = (measuredSize - peekMaxPx).coerceAtLeast(0)
            topStage.updateAnchorOffset(initialOffset)
            if (list.firstVisibleItemIndex != targetIndex || list.firstVisibleItemScrollOffset != initialOffset) {
                list.scrollOrYield {
                    animateScrollToItem(targetIndex, initialOffset)
                }
            }
            // 目标项首次从屏外滚入后才能拿到真实高度（超长消息按 peekMaxPx 二次微调顶出偏移）。
            val settledIndex = anchorRowIndex()
            if (settledIndex >= 0 && topStage.messageId == messageId && topStage.holdingAnchor) {
                val actualSize = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == settledIndex }?.size ?: 0
                val finalOffset = (actualSize - peekMaxPx).coerceAtLeast(0)
                topStage.updateAnchorOffset(finalOffset)
                if (list.firstVisibleItemIndex != settledIndex || list.firstVisibleItemScrollOffset != finalOffset) {
                    list.scrollOrYield {
                        animateScrollToItem(settledIndex, finalOffset)
                    }
                }
            }
        } finally {
            topStage.programmaticScrolling = false
        }
    }

    suspend fun stopActiveFling() {
        if (!list.isScrollInProgress && !userScrolling) return
        ChatScrollProbe.ev("ctrl stopFling") { "prog=${list.isScrollInProgress} uScr=$userScrolling" }
        list.scrollOrYield {
            scroll(MutatePriority.UserInput) {}
        }
        ChatScrollProbe.ev("ctrl stopFlingDone") { "prog=${list.isScrollInProgress} uScr=$userScrolling" }
    }

    fun read() {
        clearTransitions()
        requestedBottom = false
        topStage.onUserScroll(list.layoutInfo, bottomPadding)
        follow.holdRead("reading")
    }

    fun restoreRead(wasFollowing: Boolean) {
        recovery = null
        requestedBottom = false
        topStage.clear()
        clearTransitions()
        follow.restoreRead(wasFollowing)
    }

    fun beginExpansion(): ExpansionHandle? {
        if (!follow.isFollowing) {
            ChatScrollProbe.ev("ctrl expSkip") { "status=${follow.status}" }
            return null
        }
        val before = list.layoutInfo.lastItemOverhangPx(bottomPadding) ?: return null
        ChatScrollProbe.ev("ctrl expStart") { "before=${before.toInt()} cnt=${expansions.size + 1}" }
        return Expansion(before).also(expansions::add)
    }

    fun beginCollapse(): CollapseHandle {
        ChatScrollProbe.ev("ctrl colStart") { "status=${follow.status} cnt=${collapses.size + 1}" }
        return Collapse().also(collapses::add)
    }

    private inner class Expansion(private val before: Float) : ExpansionHandle {
        var pendingContent by mutableStateOf(false)
            private set
        override fun onPendingContent() { if (this in expansions) pendingContent = true }
        override fun onMeasured(deltaPx: Float) {
            if (this !in expansions) return
            pendingContent = false
            ChatScrollProbe.ev("ctrl expMeasure") { "before=${before.toInt()} delta=${deltaPx.toInt()} status=${follow.status}" }
            follow.onExpansion(before + deltaPx)
        }
        override fun finish() { expansions.remove(this); ChatScrollProbe.ev("ctrl expFinish") { "left=${expansions.size}" } }
        override fun cancel() { expansions.remove(this); ChatScrollProbe.ev("ctrl expCancel") { "left=${expansions.size}" } }
    }

    private inner class Collapse : CollapseHandle {
        override fun finish() {
            val removed = collapses.remove(this)
            ChatScrollProbe.ev("ctrl colFinish") { "removed=$removed left=${collapses.size} status=${follow.status}" }
            if (!removed) return
            follow.onCollapse()
        }
        override fun cancel() { collapses.remove(this); ChatScrollProbe.ev("ctrl colCancel") { "left=${collapses.size}" } }
    }

    // The input adapter reports only actual list movement inside a user-owned transaction.
    val input = MessageScrollInput(list, touch) { away ->
        clearTransitions()
        if (away) requestedBottom = false
        topStage.onUserScroll(list.layoutInfo, bottomPadding)
        val ov = list.layoutInfo.lastItemOverhangPx(bottomPadding)
        ov?.let { follow.onUserScroll(it, away) }
        ChatScrollProbe.ev("ctrl userMove") {
            "away=$away req=$requestedBottom mode=${follow.mode} ov=${ov?.toInt()} idx=${list.firstVisibleItemIndex} off=${list.firstVisibleItemScrollOffset}"
        }
    }

    private suspend fun mutate(allowRequestedOnly: Boolean = false, block: suspend ScrollScope.() -> Unit) {
        val permitted = if (allowRequestedOnly) canMaintain else canFollow
        if (!permitted || list.isScrollInProgress) return
        list.scrollOrYield {
            scroll {
                val stillPermitted = if (allowRequestedOnly) canMaintain else canFollow
                if (stillPermitted) block()
            }
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    suspend fun maintainTail() {
        val distance = list.layoutInfo.lastItemOverhangPx(bottomPadding) ?: return
        if (!requestedBottom && (!canFollow || distance <= 0.5f)) return
        ChatScrollProbe.ev("ctrl maintain") {
            "req=$requestedBottom dist=${distance.toInt()} can=$canFollow prog=${list.isScrollInProgress} uScr=$userScrolling touch=${touch.touching} idx=${list.firstVisibleItemIndex} off=${list.firstVisibleItemScrollOffset} tot=${list.layoutInfo.totalItemsCount}"
        }
        mutate(allowRequestedOnly = requestedBottom) {
            val layout = list.layoutInfo
            val overhang = layout.lastItemOverhangPx(bottomPadding) ?: return@mutate
            if (requestedBottom || !overhang.isFinite()) {
                ChatScrollProbe.ev("ctrl maintainSnap") {
                    "req=$requestedBottom ov=${overhang.toInt()} tot=${layout.totalItemsCount}"
                }
                snapToTail(layout.totalItemsCount - 1)
                requestedBottom = false
            } else if (canFollow && overhang > 0.5f) {
                ChatScrollProbe.ev("ctrl maintainBy") { "ov=${overhang.toInt()}" }
                scrollBy(overhang)
            }
        }
    }

    // The initial placement uses the same permission and mutation entry as later growth.
    // A cancelled/blocked placement still publishes content; layout feedback completes the work.
    @OptIn(ExperimentalFoundationApi::class)
    suspend fun placeAtTail(ownsTail: (Any) -> Boolean, present: () -> Unit) {
        try {
            mutate {
                val layout = list.layoutInfo
                val last = layout.visibleItemsInfo.lastOrNull()
                val index = last?.index?.takeIf { it == layout.totalItemsCount - 1 && ownsTail(last.key) }
                present()
                if (index != null) snapToTail(index)
            }
        } finally {
            present()
        }
    }

    // 先以超大偏移量出真实末底的精确 (index, offset)，再以该精确坐标立即重测一次将 scrollBackAmount 归零。
    // 规避 Compose Foundation 1.13.0 在 SharedTransitionLayout (LookaheadScope) 下免重测快路径
    // copyWithScrollDeltaWithoutRemeasure 原样拷贝旧 scrollBackAmount 导致 10^9 px 回弹弹簧锁死画面。
    @OptIn(ExperimentalFoundationApi::class)
    private fun ScrollScope.snapToTail(lastIndex: Int) {
        val scope = LazyLayoutScrollScope(list, this)
        scope.snapToItem(lastIndex, TailScrollOffset)
        scope.snapToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
    }
}
