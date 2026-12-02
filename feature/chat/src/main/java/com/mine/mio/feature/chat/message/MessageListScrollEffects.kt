package com.mine.mio.feature.chat.message

import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.feature.chat.component.DepartureRead
import com.mine.mio.feature.chat.component.LocalHomeChatWindow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.unit.dp
import com.mine.mio.core.model.ChatMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.isActive

// 用户滑离与手动展开的脱离带；内容自动增长不能据此取消跟随。
internal val FollowBandDp = 24.dp

// 复跟带（dp）= 跟随带一半：滞回防边界抖动
internal val AttachBandDp = 12.dp

// 贴底容差（px）：位置记忆「贴底哨兵」判据（不是跟随判据）
private const val BottomTolerancePx = 8

private data class SettledScrollAnchor(
    val index: Int,
    val offset: Int,
    val canScrollForward: Boolean,
    val itemCount: Int,
    val atBottomEligible: Boolean,
)

// 程序滚动统一口：用户手势持有滚动锁时让位（只吞本次），effect 本体被销毁时照常向上抛
internal suspend fun LazyListState.scrollOrYield(block: suspend LazyListState.() -> Unit) {
    try {
        block()
    } catch (e: CancellationException) {
        if (!currentCoroutineContext().isActive) throw e
    }
}

// 有布局但真实末项在屏外时视为远离底部，不能拿视口内另一项的底边代替。
internal fun LazyListLayoutInfo.lastItemOverhangPx(bottomPaddingPx: Float): Float? {
    val last = visibleItemsInfo.lastOrNull() ?: return null
    if (last.index != totalItemsCount - 1) return Float.POSITIVE_INFINITY
    val anchor = viewportEndOffset - bottomPaddingPx
    return (last.offset + last.size) - anchor
}

// 末条底边是否贴到锚线（位置记忆的「贴底哨兵」判据，不是跟随判据）
internal fun LazyListLayoutInfo.isAtBottom(bottomPaddingPx: Float): Boolean {
    val overhang = lastItemOverhangPx(bottomPaddingPx) ?: return false
    return overhang <= BottomTolerancePx
}

// Layout may still report an older row after history is prepended or a body page is split.
internal fun readAnchorIndex(
    messageId: String,
    firstRow: Int,
    rows: List<MessageReadRow>,
    messages: List<ChatMessage>,
): Int {
    val index = rows.getOrNull(firstRow)?.index
    if (index != null && messages.getOrNull(index)?.id == messageId) return index
    return messages.indexOfFirst { it.id == messageId }
}

// 保存读位、接入 Home 生命周期与发送事件；跟随反馈和滚动执行交给统一控制器。
@Composable
internal fun MessageListScrollEffects(
    scroll: MessageScrollController,
    sid: String,
    savedScroll: SavedScrollStore?,
    probeSlot: Int,
    bottomPaddingPx: Float,
    sentMessageId: String?,
    hasNewer: Boolean,
    rowsPending: Boolean = false,
    positions: BodyReadPositions,
    messages: List<ChatMessage>,
    rows: List<MessageReadRow>,
    restoredPosition: SavedScroll? = null,
    autoScroll: Boolean = true,
    pinUserMessage: Boolean = false,
    peekMaxPx: Int = 0,
) {
    val listState = scroll.list
    val followState = scroll.follow
    val latestFollow by rememberUpdatedState(followState)
    val latestPadding by rememberUpdatedState(bottomPaddingPx)
    val latestHasNewer by rememberUpdatedState(hasNewer)
    val latestMessages by rememberUpdatedState(messages)
    val latestSendId by rememberUpdatedState(sentMessageId)
    var handledSend by rememberSaveable(sid) { mutableStateOf<String?>(null) }

    val foreground = LocalNavForeground.current
    val pendingTail = LocalPendingTail.current
    val recovery = LocalHomeTextRecovery.current
    SideEffect {
        scroll.foreground = foreground
        scroll.hasNewer = hasNewer
        scroll.rowsPending = rowsPending
        scroll.pendingTail = pendingTail
        scroll.recovery = recovery
        scroll.bottomPadding = bottomPaddingPx
        scroll.autoScrollEnabled = autoScroll
        scroll.pinUserMessageEnabled = pinUserMessage
        if (!pinUserMessage && scroll.topStage.isActive) {
            scroll.topStage.clear()
        } else if (scroll.topStage.isActive) {
            scroll.topStage.syncBottomPadding(bottomPaddingPx)
        }
    }

    val latestRows by rememberUpdatedState(rows)
    val latestRestored by rememberUpdatedState(restoredPosition)
    fun capture(): SavedScroll? {
        val layout = listState.layoutInfo
        val firstIndex = listState.firstVisibleItemIndex
        val first = layout.visibleItemsInfo.firstOrNull { it.index == firstIndex } ?: return null
        val message = messageIdForReadKey(first.key as String)
        val index = readAnchorIndex(message, firstIndex, latestRows, latestMessages)
        if (index < 0) return null
        return SavedScroll(message, listState.firstVisibleItemScrollOffset,
            positions.capture(message, layout.beforeContentPadding),
            layout.visibleItemsInfo.lastOrNull()?.let { messageIdForReadKey(it.key as String) },
            latestMessages.getOrNull(index - 1)?.id)
    }
    val home = LocalHomeChatWindow.current
    if (home != null) DisposableEffect(home, listState, sid) {
        val reader: (String) -> DepartureRead? = { session ->
            if (session != sid) null else capture()?.let { read ->
                val row = latestRows.getOrNull(listState.firstVisibleItemIndex)
                val restored = latestRestored
                val position = when {
                    row?.slice == null -> read.copy(block = null)
                    read.block != null -> read
                    row.slice.restore != null && restored?.anchorId == read.anchorId && restored.block != null -> restored
                    else -> read
                }
                val key = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == listState.firstVisibleItemIndex }?.key
                val source = position.dataIndexOf(latestMessages)?.let(latestMessages::get) ?: return@let null
                val following = latestFollow.isFollowing
                latestSendId?.let { handledSend = it }
                scroll.restoreRead(following)
                DepartureRead(position, following, key as? String ?: read.anchorId, listState.firstVisibleItemScrollOffset, source)
            }
        }
        home.onDeparture = reader
        onDispose { if (home.onDeparture === reader) home.onDeparture = null }
    }

    // 1. 位置记录：贴底记哨兵，否则记首可见消息 id + 偏移；首帧布局前不记。
    // 仅在滚动停稳与离场时抓一次坐标，避免 120Hz 滑动每帧遍历块坐标并反复取消重建去抖协程。
    if (savedScroll != null) {
        fun snapshotPosition(): SavedScroll? {
            val layout = listState.layoutInfo
            return if (!latestHasNewer && !scroll.rowsPending && layout.isAtBottom(latestPadding)) {
                SavedScroll.Bottom
            } else {
                capture()
            }
        }
        val settledInitialized = remember(listState, sid) { BooleanArray(1) }
        LaunchedEffect(listState, sid) {
            snapshotFlow {
                val settled = !listState.isScrollInProgress && !scroll.touch.touching && !scroll.userScrolling
                if (!settled) {
                    null
                } else {
                    SettledScrollAnchor(
                        index = listState.firstVisibleItemIndex,
                        offset = listState.firstVisibleItemScrollOffset,
                        canScrollForward = listState.canScrollForward,
                        itemCount = listState.layoutInfo.totalItemsCount,
                        atBottomEligible = !latestHasNewer && !scroll.rowsPending,
                    )
                }
            }
                .filterNotNull()
                .collect {
                    val position = snapshotPosition() ?: return@collect
                    if (!settledInitialized[0]) {
                        settledInitialized[0] = true
                        return@collect
                    }
                    savedScroll[sid] = position
                }
        }
        DisposableEffect(savedScroll, listState, sid) {
            onDispose {
                if (settledInitialized[0] && !scroll.rowsPending && !scroll.recoveringHome) {
                    snapshotPosition()?.let { savedScroll[sid] = it }
                }
            }
        }
    }

    MessageFollowEffect(
        scroll = scroll,
        probeSlot = probeSlot,
        anchorRowIndex = {
            val targetId = scroll.topStage.messageId ?: return@MessageFollowEffect -1
            latestRows.indexOfLast { latestMessages.getOrNull(it.index)?.id == targetId }
        },
        peekMaxPx = peekMaxPx,
    )

    // 3. 主动发送等自己的消息进入尾部窗口，按 2x2 滚动行为矩阵置顶或回底。
    // 注意：handledSend 不可放在控制 LaunchedEffect 存活的 if 条件里，否则首行赋值 handledSend = sentMessageId
    // 会立即把 LaunchedEffect 移出组合并取消在途的 pinMessageToTop / animateScrollToItem。
    val sendInRows = sentMessageId != null && rows.any { messages.getOrNull(it.index)?.id == sentMessageId }
    LaunchedEffect(listState, sentMessageId, foreground, sendInRows) {
        if (sentMessageId == null || !foreground || !sendInRows || sentMessageId == handledSend) return@LaunchedEffect
        handledSend = sentMessageId
        if (scroll.pinUserMessageEnabled) {
            ChatScrollProbe.ev("newMsg置顶", slot = probeSlot) { "total=${latestRows.size} auto=${scroll.autoScrollEnabled}" }
            scroll.pinMessageToTop(
                messageId = sentMessageId,
                anchorRowIndex = { latestRows.indexOfLast { latestMessages.getOrNull(it.index)?.id == sentMessageId } },
                peekMaxPx = peekMaxPx,
            )
        } else {
            ChatScrollProbe.ev("newMsg回底", slot = probeSlot) { "total=${latestRows.size} auto=${scroll.autoScrollEnabled}" }
            scroll.jumpToBottom(followAfter = scroll.autoScrollEnabled)
        }
    }

}
