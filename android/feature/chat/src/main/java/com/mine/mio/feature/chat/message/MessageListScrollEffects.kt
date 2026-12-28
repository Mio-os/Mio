package com.mine.mio.feature.chat.message

import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.feature.chat.viewstate.SavedScroll
import com.mine.mio.feature.chat.viewstate.SavedScrollStore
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
// 近尾离屏平滑追赶容许的尾项缺失上限（如流式爆发将末行 #ftr 短暂推出视口 1~2 行时，仍用弹簧平滑追回，禁止硬 snap 瞬移）
private const val NearTailMaxMissingItems = 2
// 每缺失一个近尾项的保守高度下界估算（px），驱动弹簧平滑滚动直至真实末项重新入屏接管精确测距
private const val NearTailFallbackItemPx = 64f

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

// 专供弹簧追底使用的距离估算：保留 lastItemOverhangPx 的 +Infinity 离底语义，
// 仅在真实末项落后视口 1..2 行时返回有限下界，防止流式突发把末行短暂推出视口即触发 snapToTail 锯齿跳屏。
internal fun LazyListLayoutInfo.tailChaseOverhangPx(bottomPaddingPx: Float): Float? {
    val last = visibleItemsInfo.lastOrNull() ?: return null
    val anchor = viewportEndOffset - bottomPaddingPx
    val missing = (totalItemsCount - 1) - last.index
    if (missing <= 0) return (last.offset + last.size) - anchor
    if (missing <= NearTailMaxMissingItems) {
        val visibleOverhang = ((last.offset + last.size) - anchor).coerceAtLeast(0f)
        return visibleOverhang + missing * NearTailFallbackItemPx
    }
    return Float.POSITIVE_INFINITY
}

// 末条底边是否贴到锚线（位置记忆的「贴底哨兵」判据，不是跟随判据）
internal fun LazyListLayoutInfo.isAtBottom(bottomPaddingPx: Float): Boolean {
    val overhang = lastItemOverhangPx(bottomPaddingPx) ?: return false
    return overhang <= BottomTolerancePx
}

// 根据首可见列表行解析对应真实消息下标；当列表刚前插历史或重切行导致下标瞬态滞后一帧时回退按 id 查表。
internal fun readAnchorIndex(
    messageId: String,
    firstRow: Int,
    rows: List<ChatRowAnchor>,
    messages: List<ChatMessage>,
): Int {
    val row = rows.getOrNull(firstRow)
    if (row != null) {
        val index = row.messageIndex
        if (row.messageId == messageId || messages.getOrNull(index)?.id == messageId) return index
    }
    return messages.indexOfFirst { it.id == messageId }
}

private fun ChatRowAnchor.resolveMessageId(messages: List<ChatMessage>): String =
    messageId.ifEmpty { messages.getOrNull(messageIndex)?.id.orEmpty() }

private data class BoundScrollSnapshot(
    val sid: String,
    val follow: FollowState,
    val paddingPx: Float,
    val hasNewer: Boolean,
    val messages: List<ChatMessage>,
    val rows: List<ChatRowAnchor>,
)

private class BoundScrollSlot(
    var snapshot: BoundScrollSnapshot,
    var savedOnDeactivate: Boolean = false,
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
    messages: List<ChatMessage>,
    rows: List<ChatRowAnchor>,
    autoScroll: Boolean = true,
    pinUserMessage: Boolean = false,
    peekMaxPx: Int = 0,
    instanceKey: Any? = sid,
    active: Boolean = true,
) {
    val listState = scroll.list
    val followState = scroll.follow
    val currentSnapshot = BoundScrollSnapshot(
        sid = sid,
        follow = followState,
        paddingPx = bottomPaddingPx,
        hasNewer = hasNewer,
        messages = messages,
        rows = rows,
    )
    val boundSlot = remember(instanceKey) { BoundScrollSlot(currentSnapshot) }
    var handledSend by rememberSaveable(instanceKey) { mutableStateOf<String?>(null) }

    val foreground = LocalNavForeground.current
    val effectiveForeground = foreground && active

    fun capture(slot: BoundScrollSnapshot): SavedScroll? {
        val layout = listState.layoutInfo
        val firstIndex = listState.firstVisibleItemIndex
        val first = layout.visibleItemsInfo.firstOrNull { it.index == firstIndex } ?: return null
        val firstKey = first.key as String
        val firstRow = slot.rows.getOrNull(firstIndex)
        val message = firstRow?.resolveMessageId(slot.messages)?.takeIf { it.isNotEmpty() }
            ?: firstKey.substringBefore('#')
        val index = readAnchorIndex(message, firstIndex, slot.rows, slot.messages)
        if (index < 0) return null
        val lastVisibleId = layout.visibleItemsInfo.lastOrNull()?.let { item ->
            slot.rows.getOrNull(item.index)?.resolveMessageId(slot.messages)?.takeIf { it.isNotEmpty() }
                ?: (item.key as String).substringBefore('#')
        }
        return SavedScroll(
            anchorId = message,
            offset = listState.firstVisibleItemScrollOffset,
            rowKey = firstKey.takeIf { it != message },
            lastVisibleId = lastVisibleId,
            previousId = slot.messages.getOrNull(index - 1)?.id,
        )
    }

    fun snapshotPosition(slot: BoundScrollSnapshot): SavedScroll? {
        val layout = listState.layoutInfo
        if (layout.visibleItemsInfo.isEmpty()) return null
        return if (!slot.hasNewer && (slot.follow.isFollowing || layout.isAtBottom(slot.paddingPx))) {
            SavedScroll.Bottom
        } else {
            capture(slot)
        }
    }

    SideEffect {
        boundSlot.snapshot = currentSnapshot
        if (active) {
            boundSlot.savedOnDeactivate = false
        } else if (savedScroll != null && !boundSlot.savedOnDeactivate) {
            boundSlot.savedOnDeactivate = true
            snapshotPosition(currentSnapshot)?.let { savedScroll[currentSnapshot.sid] = it }
        }
        scroll.syncEnvironment(
            ScrollEnvironment(
                foreground = effectiveForeground,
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

    if (savedScroll != null) {
        val settledInitialized = remember(listState, instanceKey) { BooleanArray(1) }
        LaunchedEffect(listState, instanceKey, active) {
            if (!active) return@LaunchedEffect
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
                        atBottomEligible = !boundSlot.snapshot.hasNewer,
                    )
                }
            }
                .filterNotNull()
                .collect {
                    val snap = boundSlot.snapshot
                    val position = snapshotPosition(snap) ?: return@collect
                    if (!settledInitialized[0]) {
                        settledInitialized[0] = true
                        return@collect
                    }
                    savedScroll[snap.sid] = position
                }
        }
        DisposableEffect(savedScroll, listState, instanceKey) {
            onDispose {
                if (!boundSlot.savedOnDeactivate) {
                    val snap = boundSlot.snapshot
                    snapshotPosition(snap)?.let { savedScroll[snap.sid] = it }
                }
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
            latestRows.indexOfFirst { it.resolveMessageId(latestMessages) == targetId }
        },
        peekMaxPx = peekMaxPx,
    )

    val sendInRows = sentMessageId != null && rows.asReversed().any { it.resolveMessageId(messages) == sentMessageId }
    LaunchedEffect(listState, sentMessageId, effectiveForeground, sendInRows) {
        if (sentMessageId == null || !effectiveForeground || !sendInRows || sentMessageId == handledSend) return@LaunchedEffect
        handledSend = sentMessageId
        if (scroll.pinUserMessageEnabled) {
            ChatScrollProbe.ev("newMsg置顶", slot = probeSlot) { "total=${latestRows.size} auto=${scroll.autoScrollEnabled}" }
            scroll.pinMessageToTop(
                messageId = sentMessageId,
                anchorRowIndex = { latestRows.indexOfFirst { it.resolveMessageId(latestMessages) == sentMessageId } },
                peekMaxPx = peekMaxPx,
            )
        } else {
            ChatScrollProbe.ev("newMsg回底", slot = probeSlot) { "total=${latestRows.size} auto=${scroll.autoScrollEnabled}" }
            scroll.jumpToBottom(followAfter = scroll.autoScrollEnabled)
        }
    }
}
