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

// One owner for permission, explicit requests and scroll execution. Rendering reports geometry;
// it never decides that a temporary gap means the reader has abandoned the tail.
@Stable
internal class MessageScrollController(
    val list: LazyListState,
    val follow: FollowState,
    val touch: ListTouchFlag,
) {
    var foreground by mutableStateOf(true)
    var hasNewer by mutableStateOf(false)
    var rowsPending by mutableStateOf(false)
    var recovery by mutableStateOf<HomeTextRecovery?>(null)
    var pendingTail by mutableStateOf(false)
    var bottomPadding by mutableStateOf(0f)
    var requestedBottom by mutableStateOf(false)
        private set
    val userScrolling: Boolean get() = input.userScrolling
    private val expansions = mutableStateListOf<Expansion>()
    val expanding: Boolean get() = expansions.isNotEmpty()
    val awaitingExpansion: Boolean get() = expansions.any { it.pendingContent }

    val canFollow: Boolean get() = follow.isFollowing && foreground && !hasNewer && !rowsPending &&
        !touch.touching && !userScrolling && expansions.isEmpty() && !recoveringHome

    val recoveringHome: Boolean get() = follow.protectsHomeRead && (pendingTail || recovery?.ready != true)

    fun requestBottom() {
        expansions.clear()
        follow.follow()
        requestedBottom = true
        ChatScrollProbe.ev("ctrl requestBottom") {
            "fg=$foreground newer=$hasNewer pend=$rowsPending rec=$recoveringHome uScr=$userScrolling prog=${list.isScrollInProgress} idx=${list.firstVisibleItemIndex} off=${list.firstVisibleItemScrollOffset} tot=${list.layoutInfo.totalItemsCount}"
        }
    }

    // 显式回底指令（点击回底 FAB / 发送新消息）：以同级 UserInput 抢占 LazyListState 互斥锁，
    // 立即取消在途惯性 fling 并当场回底，避免惯性期间被 !userScrolling 拦下形成延时跳底与连点穿透。
    @OptIn(ExperimentalFoundationApi::class)
    suspend fun jumpToBottom() {
        requestBottom()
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

    suspend fun stopActiveFling() {
        if (!list.isScrollInProgress && !userScrolling) return
        ChatScrollProbe.ev("ctrl stopFling") { "prog=${list.isScrollInProgress} uScr=$userScrolling" }
        list.scrollOrYield {
            scroll(MutatePriority.UserInput) {}
        }
        ChatScrollProbe.ev("ctrl stopFlingDone") { "prog=${list.isScrollInProgress} uScr=$userScrolling" }
    }

    fun read() {
        expansions.clear()
        requestedBottom = false
        follow.holdRead("reading")
    }

    fun restoreRead(wasFollowing: Boolean) {
        recovery = null
        requestedBottom = false
        expansions.clear()
        follow.restoreRead(wasFollowing)
    }

    fun beginExpansion(): ExpansionHandle? {
        if (!follow.isFollowing) return null
        val before = list.layoutInfo.lastItemOverhangPx(bottomPadding) ?: return null
        return Expansion(before).also(expansions::add)
    }

    private inner class Expansion(private val before: Float) : ExpansionHandle {
        var pendingContent by mutableStateOf(false)
            private set
        override fun onPendingContent() { if (this in expansions) pendingContent = true }
        override fun onMeasured(deltaPx: Float) {
            if (this !in expansions) return
            pendingContent = false
            follow.onExpansion(before + deltaPx)
        }
        override fun finish() { expansions.remove(this) }
        override fun cancel() { expansions.remove(this) }
    }

    // The input adapter reports only actual list movement inside a user-owned transaction.
    val input = MessageScrollInput(list, touch) { away ->
        expansions.clear()
        if (away) requestedBottom = false
        val ov = list.layoutInfo.lastItemOverhangPx(bottomPadding)
        ov?.let { follow.onUserScroll(it, away) }
        ChatScrollProbe.ev("ctrl userMove") {
            "away=$away req=$requestedBottom mode=${follow.mode} ov=${ov?.toInt()} idx=${list.firstVisibleItemIndex} off=${list.firstVisibleItemScrollOffset}"
        }
    }

    private suspend fun mutate(block: suspend ScrollScope.() -> Unit) {
        if (!canFollow || list.isScrollInProgress) return
        list.scrollOrYield {
            scroll {
                if (canFollow) block()
            }
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    suspend fun maintainTail() {
        val distance = list.layoutInfo.lastItemOverhangPx(bottomPadding) ?: return
        if (!requestedBottom && distance <= 0.5f) return
        ChatScrollProbe.ev("ctrl maintain") {
            "req=$requestedBottom dist=${distance.toInt()} can=$canFollow prog=${list.isScrollInProgress} uScr=$userScrolling touch=${touch.touching} idx=${list.firstVisibleItemIndex} off=${list.firstVisibleItemScrollOffset} tot=${list.layoutInfo.totalItemsCount}"
        }
        mutate {
            val layout = list.layoutInfo
            val overhang = layout.lastItemOverhangPx(bottomPadding) ?: return@mutate
            if (requestedBottom || !overhang.isFinite()) {
                ChatScrollProbe.ev("ctrl maintainSnap") {
                    "req=$requestedBottom ov=${overhang.toInt()} tot=${layout.totalItemsCount}"
                }
                snapToTail(layout.totalItemsCount - 1)
                requestedBottom = false
            } else if (overhang > 0.5f) {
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
