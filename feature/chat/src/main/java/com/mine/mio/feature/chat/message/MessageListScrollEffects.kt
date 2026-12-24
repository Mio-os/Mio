package com.mine.mio.feature.chat.message

import com.mine.mio.feature.chat.viewstate.SavedScroll
import com.mine.mio.feature.chat.viewstate.SavedScrollStore
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import com.mine.mio.core.designsystem.component.LocalNavForeground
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

private class BoundScrollSlot(
    var sid: String,
    var follow: FollowState,
    var paddingPx: Float,
    var hasNewer: Boolean,
    var messages: List<ChatMessage>,
    var rows: List<MessageReadRow>,
    var positions: BodyReadPositions,
)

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
    positions: BodyReadPositions,
    messages: List<ChatMessage>,
    rows: List<MessageReadRow>,
    autoScroll: Boolean = true,
    pinUserMessage: Boolean = false,
    peekMaxPx: Int = 0,
    instanceKey: Any? = sid,
) {
    val listState = scroll.list
    val followState = scroll.follow
    // 按 instanceKey 绑定当前槽位的会话上下文：当外层常驻 MessageList 切会话换 instanceKey 时，
    // 旧槽位 DisposableEffect.onDispose 仍精确写入旧会话 sid，绝不向新会话串写滚动位。
    val boundSlot = remember(instanceKey) {
        BoundScrollSlot(
            sid = sid,
            follow = followState,
            paddingPx = bottomPaddingPx,
            hasNewer = hasNewer,
            messages = messages,
            rows = rows,
            positions = positions,
        )
    }
    boundSlot.sid = sid
    boundSlot.follow = followState
    boundSlot.paddingPx = bottomPaddingPx
    boundSlot.hasNewer = hasNewer
    boundSlot.messages = messages
    boundSlot.rows = rows
    boundSlot.positions = positions
    var handledSend by rememberSaveable(instanceKey) { mutableStateOf<String?>(null) }

    val foreground = LocalNavForeground.current
    SideEffect {
        scroll.syncEnvironment(
            ScrollEnvironment(
                foreground = foreground,
                hasNewer = hasNewer,
                bottomPaddingPx = bottomPaddingPx,
                autoScrollEnabled = autoScroll,
                pinUserMessageEnabled = pinUserMessage,
            ),
        )
        if (!pinUserMessage && scroll.topStage.isActive) {
            scroll.topStage.clear()
        } else if (scroll.topStage.isActive) {
            scroll.topStage.syncBottomPadding(bottomPaddingPx)
        }
    }

    fun capture(slot: BoundScrollSlot): SavedScroll? {
        val layout = listState.layoutInfo
        val firstIndex = listState.firstVisibleItemIndex
        val first = layout.visibleItemsInfo.firstOrNull { it.index == firstIndex } ?: return null
        val message = messageIdForReadKey(first.key as String)
        val index = readAnchorIndex(message, firstIndex, slot.rows, slot.messages)
        if (index < 0) return null
        return SavedScroll(message, listState.firstVisibleItemScrollOffset,
            slot.positions.capture(message, layout.beforeContentPadding),
            layout.visibleItemsInfo.lastOrNull()?.let { messageIdForReadKey(it.key as String) },
            slot.messages.getOrNull(index - 1)?.id)
    }

    // 1. 位置记录：用户处于跟底态或贴底时记贴底哨兵，否则记首可见消息 id + 偏移；首帧布局前不记。
    // 仅在滚动停稳与离场时抓一次坐标，避免 120Hz 滑动每帧遍历块坐标并反复取消重建去抖协程。
    if (savedScroll != null) {
        fun snapshotPosition(slot: BoundScrollSlot): SavedScroll? {
            val layout = listState.layoutInfo
            if (layout.visibleItemsInfo.isEmpty()) return null
            return if (!slot.hasNewer && (slot.follow.isFollowing || layout.isAtBottom(slot.paddingPx))) {
                SavedScroll.Bottom
            } else {
                capture(slot)
            }
        }
        val settledInitialized = remember(listState, instanceKey) { BooleanArray(1) }
        LaunchedEffect(listState, instanceKey) {
            snapshotFlow {
                val settled = scroll.isSettled
                if (!settled) {
                    null
                } else {
                    SettledScrollAnchor(
                        index = listState.firstVisibleItemIndex,
                        offset = listState.firstVisibleItemScrollOffset,
                        canScrollForward = listState.canScrollForward,
                        itemCount = listState.layoutInfo.totalItemsCount,
                        atBottomEligible = !boundSlot.hasNewer,
                    )
                }
            }
                .filterNotNull()
                .collect {
                    val position = snapshotPosition(boundSlot) ?: return@collect
                    if (!settledInitialized[0]) {
                        settledInitialized[0] = true
                        return@collect
                    }
                    savedScroll[boundSlot.sid] = position
                }
        }
        DisposableEffect(savedScroll, listState, instanceKey) {
            onDispose {
                snapshotPosition(boundSlot)?.let { savedScroll[boundSlot.sid] = it }
            }
        }
    }

    val latestRows by rememberUpdatedState(rows)
    val latestMessages by rememberUpdatedState(messages)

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
