package com.mine.mio.feature.chat.message

import com.mine.mio.feature.chat.viewstate.TailScrollOffset
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.lazy.LazyLayoutScrollScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

// 滚动环境原子快照。
@Immutable
internal data class ScrollEnvironment(
    val foreground: Boolean = true,
    val hasNewer: Boolean = false,
    val bottomPaddingPx: Float = 0f,
    val autoScrollEnabled: Boolean = true,
    val pinUserMessageEnabled: Boolean = false,
)

internal enum class ScrollBlockReason { Background, NewerPages }

// 列表滚动唯一权威状态机。
internal sealed interface ScrollPhase {
    data class Blocked(val reason: ScrollBlockReason) : ScrollPhase
    data object UserDragging : ScrollPhase
    data object Pinning : ScrollPhase
    data object JumpingToBottom : ScrollPhase
    data object Following : ScrollPhase
    data object Reading : ScrollPhase
}

internal fun resolveScrollPhase(
    env: ScrollEnvironment,
    follow: FollowState,
    touching: Boolean,
    userScrolling: Boolean,
    programmaticPinning: Boolean,
    requestedBottom: Boolean,
): ScrollPhase = when {
    !env.foreground -> ScrollPhase.Blocked(ScrollBlockReason.Background)
    env.hasNewer -> ScrollPhase.Blocked(ScrollBlockReason.NewerPages)
    touching || userScrolling -> ScrollPhase.UserDragging
    programmaticPinning -> ScrollPhase.Pinning
    requestedBottom -> ScrollPhase.JumpingToBottom
    env.autoScrollEnabled && follow.isFollowing -> ScrollPhase.Following
    else -> ScrollPhase.Reading
}

// 聊天列表滚动控制器：依托 Compose 原生 LazyColumn 滚动与 NestedScrollConnection，
// 统一管理跟底弹簧追赶、显式回底与可选的「发送后用户消息置顶」舞台（开关关闭时零介入）。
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

    private var activeFlingCount by mutableIntStateOf(0)
    private val activeFlingJobs = mutableSetOf<Job>()
    val userFlinging: Boolean get() = activeFlingCount > 0
    val userScrolling: Boolean
        get() = userFlinging || touch.pendingFlingHandoff || (touch.touching && list.isScrollInProgress)
    val isSettled: Boolean
        get() = !list.isScrollInProgress && !touch.touching && !userScrolling

    val phase: ScrollPhase
        get() = resolveScrollPhase(
            env = environment,
            follow = follow,
            touching = touch.touching,
            userScrolling = userScrolling,
            programmaticPinning = topStage.programmaticScrolling,
            requestedBottom = requestedBottom,
        )

    val canFollow: Boolean get() = phase === ScrollPhase.Following
    val canMaintain: Boolean get() = phase === ScrollPhase.Following || phase === ScrollPhase.JumpingToBottom

    // 原生 NestedScroll 观察器：仅当手指实际拖动（touch.dragged）或由其发起的惯性滑行（userFlinging）时才认定为人手滚动；
    // 程序自动跟底与子控件 BringIntoView（即使静止手指按屏）均不误判为用户手势。
    val userScrollConnection: NestedScrollConnection = object : NestedScrollConnection {
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            val isUser = (touch.dragged && source == NestedScrollSource.UserInput) ||
                (userFlinging && source == NestedScrollSource.SideEffect)
            if (!isUser) return Offset.Zero
            val delta = consumed.y
            if (delta != 0f) onUserMove(away = delta > 0f)
            return Offset.Zero
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            currentCoroutineContext()[Job]?.let { job ->
                if (activeFlingJobs.add(job)) {
                    activeFlingCount = activeFlingJobs.size
                    job.invokeOnCompletion {
                        if (activeFlingJobs.remove(job)) activeFlingCount = activeFlingJobs.size
                    }
                }
            }
            touch.clearFlingHandoff()
            return Velocity.Zero
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            currentCoroutineContext()[Job]?.let { job ->
                if (activeFlingJobs.remove(job)) activeFlingCount = activeFlingJobs.size
            }
            return Velocity.Zero
        }
    }

    internal fun onUserMove(away: Boolean) {
        tailSpring.reset()
        if (away) requestedBottom = false
        if (topStage.isActive) topStage.unpin()
        val ov = list.layoutInfo.lastItemOverhangPx(bottomPadding)
        ov?.let { follow.onUserScroll(it, away) }
        ChatScrollProbe.ev("ctrl userMove") {
            "away=$away req=$requestedBottom mode=${follow.mode} ov=${ov?.toInt()} idx=${list.firstVisibleItemIndex} off=${list.firstVisibleItemScrollOffset}"
        }
    }

    fun requestBottom(followAfter: Boolean = autoScrollEnabled) {
        tailSpring.reset()
        touch.clearFlingHandoff()
        if (pinUserMessageEnabled) topStage.unpin() else topStage.clear()
        if (followAfter) follow.follow() else follow.startDetached("autoScrollOff")
        requestedBottom = true
        ChatScrollProbe.ev("ctrl requestBottom") {
            "fg=$foreground newer=$hasNewer uScr=$userScrolling prog=${list.isScrollInProgress} idx=${list.firstVisibleItemIndex} off=${list.firstVisibleItemScrollOffset} tot=${list.layoutInfo.totalItemsCount}"
        }
    }

    // 显式回底指令（点击回底 FAB / 发送新消息）：以 UserInput 优先级抢占滚动锁，立即取消在途惯性 fling 并直达最新底。
    @OptIn(ExperimentalFoundationApi::class)
    suspend fun jumpToBottom(followAfter: Boolean = autoScrollEnabled) {
        requestBottom(followAfter)
        if (!foreground) return
        if (hasNewer) {
            stopActiveFling()
            return
        }
        list.scrollOrYield {
            scroll(MutatePriority.UserInput) {
                val layout = list.layoutInfo
                if (layout.totalItemsCount > 0 && requestedBottom) {
                    snapToTail(layout.totalItemsCount - 1)
                    requestedBottom = false
                }
            }
        }
    }

    // 可选功能（设置开关「用户消息置顶」开启时才介入）：将刚发出的用户消息顶至屏幕顶部，下方留出回复生长空间。
    suspend fun pinMessageToTop(
        messageId: String,
        anchorRowIndex: () -> Int,
        peekMaxPx: Int,
    ) {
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
            withTimeoutOrNull(300L) {
                snapshotFlow {
                    val info = list.layoutInfo
                    val idx = anchorRowIndex()
                    val lastVisible = info.visibleItemsInfo.lastOrNull()
                    val tailReady = lastVisible == null ||
                        lastVisible.index != info.totalItemsCount - 1 ||
                        lastVisible.size >= topStage.lastRowMinHeightPx - 4
                    idx in 0 until info.totalItemsCount && tailReady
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
            } else 0
            val initialOffset = topStage.computeAnchorOffset(fallbackSize, peekMaxPx)
            if (list.firstVisibleItemIndex != targetIndex || list.firstVisibleItemScrollOffset != initialOffset) {
                list.scrollOrYield { animateScrollToItem(targetIndex, initialOffset) }
            }
            if (touch.touching || userScrolling) {
                userInterrupted = true
                return
            }
            withFrameNanos {}
            val settledIndex = anchorRowIndex()
            if (settledIndex >= 0 && topStage.messageId == messageId) {
                val settledLastIndex = list.layoutInfo.totalItemsCount - 1
                val actualFallback = if (settledIndex != settledLastIndex) {
                    list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == settledIndex }?.size ?: 0
                } else 0
                val finalOffset = topStage.computeAnchorOffset(actualFallback, peekMaxPx)
                if (list.firstVisibleItemIndex != settledIndex || list.firstVisibleItemScrollOffset != finalOffset) {
                    list.scrollOrYield { animateScrollToItem(settledIndex, finalOffset) }
                }
            }
            if (touch.touching || userScrolling) userInterrupted = true
        } finally {
            topStage.finishProgrammaticScroll(messageId, userReleased = userInterrupted)
        }
    }

    suspend fun stopActiveFling() {
        touch.clearFlingHandoff()
        if (!list.isScrollInProgress && !userScrolling) return
        list.scrollOrYield { scroll(MutatePriority.UserInput) {} }
    }

    fun read() {
        tailSpring.reset()
        requestedBottom = false
        if (topStage.isActive) topStage.unpin()
        follow.holdRead("reading")
    }

    // 手动展开思考/工具卡片时暂停跟底，让正向列表自然向下生长不拽回底部；收起缩回视口后 onLayout 自然复跟。
    fun onManualExpand() {
        tailSpring.reset()
        follow.pauseForExpansion()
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
        val distance = list.layoutInfo.tailChaseOverhangPx(bottomPadding) ?: return
        if (!requestedBottom && (!canFollow || distance <= StickToBottomSpring.SettleThresholdPx)) return
        mutate(allowRequestedOnly = requestedBottom) {
            val initialLayout = list.layoutInfo
            val initialOverhang = initialLayout.tailChaseOverhangPx(bottomPadding) ?: return@mutate
            if (requestedBottom || !initialOverhang.isFinite()) {
                snapToTail(initialLayout.totalItemsCount - 1)
                requestedBottom = false
                tailSpring.reset()
                return@mutate
            }
            chaseTailWithSpring()
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    private suspend fun ScrollScope.chaseTailWithSpring() {
        var lastFrameNs = 0L
        var idleCoastSec = 0f
        var emptyEmitFrames = 0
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
                val overhang = layout.tailChaseOverhangPx(bottomPadding) ?: break
                if (requestedBottom || !overhang.isFinite()) {
                    snapToTail(layout.totalItemsCount - 1)
                    requestedBottom = false
                    break
                }
                if (overhang <= StickToBottomSpring.SettleThresholdPx) {
                    if (overhang > 0f) scrollBy(overhang)
                    tailSpring.clearAccumulated()
                    emptyEmitFrames = 0
                    // 贴底后短暂自然滑行衰减动量（≤60ms），紧接着来新行时无缝续滑，避免一行一顿急停急启；
                    // 期间用户任意触摸或离底会立刻打断（canFollow 瞬变 false + scroll(Default) 立即让权）。
                    tailSpring.decay(dtSec)
                    idleCoastSec += dtSec
                    if (idleCoastSec >= StickToBottomSpring.IdleCoastWindowSec ||
                        tailSpring.velocityPxPerSec < StickToBottomSpring.RestVelocityPxPerSec
                    ) {
                        break
                    }
                    continue
                }
                idleCoastSec = 0f
                val step = tailSpring.step(overhang, dtSec)
                if (step <= 0f) {
                    // 小数像素正在累积桶内凑整（120Hz 尾段常见），继续等下一 VSYNC 帧；兜底防死等。
                    if (++emptyEmitFrames >= 60) {
                        scrollBy(overhang)
                        break
                    }
                    continue
                }
                emptyEmitFrames = 0
                val consumed = scrollBy(step)
                if (consumed < 0.01f) break
            }
        } finally {
            tailSpring.reset()
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    private fun ScrollScope.snapToTail(lastIndex: Int) {
        val scope = LazyLayoutScrollScope(list, this)
        scope.snapToItem(lastIndex, TailScrollOffset)
        scope.snapToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
    }
}
