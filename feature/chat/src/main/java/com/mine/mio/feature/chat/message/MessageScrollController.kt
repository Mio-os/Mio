package com.mine.mio.feature.chat.message

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.lazy.LazyLayoutScrollScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

// 滚动环境唯一原子快照（取代原先散落 8 处的独立 mutableStateOf 布尔锁）。
@Immutable
internal data class ScrollEnvironment(
    val foreground: Boolean = true,
    val hasNewer: Boolean = false,
    val rowsPending: Boolean = false,
    val pendingTail: Boolean = false,
    val recovery: HomeTextRecovery? = null,
    val bottomPaddingPx: Float = 0f,
    val autoScrollEnabled: Boolean = true,
    val pinUserMessageEnabled: Boolean = false,
)

internal enum class ScrollBlockReason { Background, NewerPages, PendingRows, HomeRecovery }

// 列表滚动唯一权威状态机（单一真源，彻底替代多处各自拼接 8 个布尔条件）。
internal sealed interface ScrollPhase {
    data class Blocked(val reason: ScrollBlockReason) : ScrollPhase
    data object UserDragging : ScrollPhase
    data object Transitioning : ScrollPhase
    data object JumpingToBottom : ScrollPhase
    data object Following : ScrollPhase
    data object Reading : ScrollPhase
}

internal fun resolveScrollPhase(
    env: ScrollEnvironment,
    follow: FollowState,
    touching: Boolean,
    userScrolling: Boolean,
    expanding: Boolean,
    programmaticPinning: Boolean,
    requestedBottom: Boolean,
): ScrollPhase = when {
    !env.foreground -> ScrollPhase.Blocked(ScrollBlockReason.Background)
    env.hasNewer -> ScrollPhase.Blocked(ScrollBlockReason.NewerPages)
    env.rowsPending -> ScrollPhase.Blocked(ScrollBlockReason.PendingRows)
    follow.protectsHomeRead && (env.pendingTail || env.recovery?.ready != true) ->
        ScrollPhase.Blocked(ScrollBlockReason.HomeRecovery)
    touching || userScrolling -> ScrollPhase.UserDragging
    expanding || programmaticPinning -> ScrollPhase.Transitioning
    requestedBottom -> ScrollPhase.JumpingToBottom
    env.autoScrollEnabled && follow.isFollowing -> ScrollPhase.Following
    else -> ScrollPhase.Reading
}

// One owner for permission, explicit requests and scroll execution. Rendering reports geometry;
// it never decides that a temporary gap means the reader has abandoned the tail.
@Stable
internal class MessageScrollController(
    val list: LazyListState,
    val follow: FollowState,
    val touch: ListTouchFlag,
    val topStage: TopStageAnchor = TopStageAnchor(),
    private val tailSpring: StickToBottomSpring = StickToBottomSpring(),
) {
    var environment by mutableStateOf(ScrollEnvironment())
        private set

    fun syncEnvironment(next: ScrollEnvironment) {
        if (environment != next) environment = next
    }

    var foreground: Boolean
        get() = environment.foreground
        set(value) { environment = environment.copy(foreground = value) }
    var hasNewer: Boolean
        get() = environment.hasNewer
        set(value) { environment = environment.copy(hasNewer = value) }
    var rowsPending: Boolean
        get() = environment.rowsPending
        set(value) { environment = environment.copy(rowsPending = value) }
    var recovery: HomeTextRecovery?
        get() = environment.recovery
        set(value) { environment = environment.copy(recovery = value) }
    var pendingTail: Boolean
        get() = environment.pendingTail
        set(value) { environment = environment.copy(pendingTail = value) }
    var bottomPadding: Float
        get() = environment.bottomPaddingPx
        set(value) { environment = environment.copy(bottomPaddingPx = value) }
    var autoScrollEnabled: Boolean
        get() = environment.autoScrollEnabled
        set(value) { environment = environment.copy(autoScrollEnabled = value) }
    var pinUserMessageEnabled: Boolean
        get() = environment.pinUserMessageEnabled
        set(value) { environment = environment.copy(pinUserMessageEnabled = value) }

    var requestedBottom by mutableStateOf(false)
        private set
    val userScrolling: Boolean get() = input.userScrolling
    private val expansions = mutableStateListOf<Expansion>()
    private val collapses = mutableStateListOf<Collapse>()
    val expanding: Boolean get() = expansions.isNotEmpty() || collapses.isNotEmpty()
    val awaitingExpansion: Boolean get() = expansions.any { it.pendingContent }

    val recoveringHome: Boolean
        get() = follow.protectsHomeRead && (environment.pendingTail || environment.recovery?.ready != true)

    val phase: ScrollPhase
        get() = resolveScrollPhase(
            env = environment,
            follow = follow,
            touching = touch.touching,
            userScrolling = userScrolling,
            expanding = expanding,
            programmaticPinning = topStage.programmaticScrolling,
            requestedBottom = requestedBottom,
        )

    val canFollow: Boolean get() = phase === ScrollPhase.Following

    val canMaintain: Boolean
        get() = phase === ScrollPhase.Following || phase === ScrollPhase.JumpingToBottom

    private fun clearTransitions() {
        expansions.clear()
        collapses.clear()
    }

    fun requestBottom(followAfter: Boolean = autoScrollEnabled) {
        tailSpring.reset()
        if (pinUserMessageEnabled) topStage.unpin() else topStage.clear()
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

    // 发送后用户消息置顶：通过末行 layout 级 minHeight 撑足一屏行程，待末行完成测量后平滑顶至精确顶线
    // （超长消息只露出底部 peekMaxPx）；回复长破一屏后自然溢出并按 autoScrollEnabled 交棒。
    suspend fun pinMessageToTop(
        messageId: String,
        anchorRowIndex: () -> Int,
        peekMaxPx: Int,
    ) {
        clearTransitions()
        requestedBottom = false
        if (autoScrollEnabled) follow.follow() else follow.startDetached("autoScrollOff")
        topStage.programmaticScrolling = true
        tailSpring.reset()
        var userInterrupted = false
        try {
            if (!foreground) return
            stopActiveFling()
            var viewportEnd = list.layoutInfo.viewportEndOffset
            var stageHeight = (viewportEnd - bottomPadding.roundToInt()).coerceAtLeast(0)
            if (stageHeight <= 0) {
                withFrameNanos {}
                viewportEnd = list.layoutInfo.viewportEndOffset
                stageHeight = (viewportEnd - bottomPadding.roundToInt()).coerceAtLeast(0)
            }
            topStage.beginPin(messageId, stageHeight, viewportEndOffsetPx = viewportEnd)
            // 等目标行入列且末行（若当前已在屏内）完成 minHeight 测量后再滚，避免动画被旧滚动行程截断。
            withTimeoutOrNull(300L) {
                snapshotFlow {
                    val info = list.layoutInfo
                    val idx = anchorRowIndex()
                    val lastVisible = info.visibleItemsInfo.lastOrNull()
                    val tailReady = lastVisible == null ||
                        lastVisible.index != info.totalItemsCount - 1 ||
                        lastVisible.size >= topStage.lastRowMinHeightPx - 4
                    idx in 0 until info.totalItemsCount && !rowsPending && tailReady
                }.first { it }
            }
            val targetIndex = anchorRowIndex()
            if (targetIndex < 0) {
                topStage.clear()
                return
            }
            val lastIndex = list.layoutInfo.totalItemsCount - 1
            val fallbackSize = if (targetIndex != lastIndex) {
                list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == targetIndex }?.size ?: 0
            } else {
                0
            }
            val initialOffset = topStage.computeAnchorOffset(fallbackSize, peekMaxPx)
            if (list.firstVisibleItemIndex != targetIndex || list.firstVisibleItemScrollOffset != initialOffset) {
                list.scrollOrYield {
                    animateScrollToItem(targetIndex, initialOffset)
                }
            }
            if (touch.touching || userScrolling) {
                userInterrupted = true
                return
            }
            // 目标项首次从屏外滚入后拿到真实自然高度（超长消息按 peekMaxPx 二次微调顶出偏移）。
            withFrameNanos {}
            val settledIndex = anchorRowIndex()
            if (settledIndex >= 0 && topStage.messageId == messageId) {
                val settledLastIndex = list.layoutInfo.totalItemsCount - 1
                val actualFallback = if (settledIndex != settledLastIndex) {
                    list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == settledIndex }?.size ?: 0
                } else {
                    0
                }
                val finalOffset = topStage.computeAnchorOffset(actualFallback, peekMaxPx)
                if (list.firstVisibleItemIndex != settledIndex || list.firstVisibleItemScrollOffset != finalOffset) {
                    list.scrollOrYield {
                        animateScrollToItem(settledIndex, finalOffset)
                    }
                }
            }
            if (touch.touching || userScrolling) userInterrupted = true
        } finally {
            topStage.finishProgrammaticScroll(messageId, userReleased = userInterrupted)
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
        tailSpring.reset()
        clearTransitions()
        requestedBottom = false
        topStage.unpin()
        follow.holdRead("reading")
    }

    fun restoreRead(wasFollowing: Boolean) {
        tailSpring.reset()
        recovery = null
        requestedBottom = false
        topStage.clear()
        clearTransitions()
        follow.restoreRead(wasFollowing)
    }

    fun beginExpansion(): ExpansionHandle? {
        tailSpring.reset()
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
        tailSpring.reset()
        clearTransitions()
        if (away) requestedBottom = false
        topStage.unpin()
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
        if (!requestedBottom && (!canFollow || distance <= StickToBottomSpring.SettleThresholdPx)) return
        ChatScrollProbe.ev("ctrl maintain") {
            "req=$requestedBottom dist=${distance.toInt()} can=$canFollow prog=${list.isScrollInProgress} uScr=$userScrolling touch=${touch.touching} idx=${list.firstVisibleItemIndex} off=${list.firstVisibleItemScrollOffset} tot=${list.layoutInfo.totalItemsCount}"
        }
        mutate(allowRequestedOnly = requestedBottom) {
            val initialLayout = list.layoutInfo
            val initialOverhang = initialLayout.lastItemOverhangPx(bottomPadding) ?: return@mutate
            if (requestedBottom || !initialOverhang.isFinite()) {
                ChatScrollProbe.ev("ctrl maintainSnap") {
                    "req=$requestedBottom ov=${initialOverhang.toInt()} tot=${initialLayout.totalItemsCount}"
                }
                snapToTail(initialLayout.totalItemsCount - 1)
                requestedBottom = false
                tailSpring.reset()
                return@mutate
            }
            chaseTailWithSpring()
        }
    }

    // 速度惯性阻尼弹簧追底循环（对齐 use-stick-to-bottom）：
    // 持久持有 Default 优先级滚动锁逐 VSYNC 丝滑追赶底边；用户触摸/拖动（UserInput）同毫秒抢占取消并清零动量。
    @OptIn(ExperimentalFoundationApi::class)
    private suspend fun ScrollScope.chaseTailWithSpring() {
        var lastFrameNs = 0L
        try {
            while (canFollow) {
                val frameNs = withFrameNanos { it }
                val dtSec = if (lastFrameNs == 0L) {
                    StickToBottomSpring.DefaultFrameDtSec
                } else {
                    (frameNs - lastFrameNs) / 1_000_000_000f
                }
                lastFrameNs = frameNs
                if (!canFollow) break
                val layout = list.layoutInfo
                if (topStage.holdsTailInStage(layout, bottomPadding)) break
                val overhang = layout.lastItemOverhangPx(bottomPadding) ?: break
                if (requestedBottom || !overhang.isFinite()) {
                    snapToTail(layout.totalItemsCount - 1)
                    requestedBottom = false
                    break
                }
                if (overhang <= StickToBottomSpring.SettleThresholdPx) {
                    if (overhang > 0f) scrollBy(overhang)
                    break
                }
                val step = tailSpring.step(overhang, dtSec)
                if (step <= 0f) break
                val consumed = scrollBy(step)
                if (consumed < 0.01f) break
            }
        } finally {
            tailSpring.reset()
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
