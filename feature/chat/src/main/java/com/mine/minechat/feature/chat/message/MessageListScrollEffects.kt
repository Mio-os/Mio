package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import com.mine.minechat.core.designsystem.component.LocalNavForeground
import com.mine.minechat.feature.chat.component.DepartureRead
import com.mine.minechat.feature.chat.component.LocalHomeChatWindow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.log.ProbeGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.isActive

// 跟随带（dp）：末条底边探出锚线超过此值 = 脱离（软阈值，MUI 150px / stick-to-bottom 70px 同量级）
internal val FollowBandDp = 24.dp

// 复跟带（dp）= 跟随带一半：滞回防边界抖动
internal val AttachBandDp = 12.dp

// 贴底容差（px）：位置记忆「贴底哨兵」判据（不是跟随判据）
private const val BottomTolerancePx = 8

// 主动钉底阈值（px）：探出锚线超过此值才补滚（吸收亚像素噪声）
private const val PinThresholdPx = 0.5f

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

// 消息列表全部滚动副作用（正向布局，新内容在底，锚定边 = 首可见项顶边）：
// 跟随 = 主动贴底——增长/IME/新消息按探出量补一记挂起式滚动，晚到的只有新内容、旧内容零位移（无抖）；
// 读位冻结零机器——脱离后增长发生在锚点之下，画面物理冻结（2026-11-09 用户拍板弃 reverseLayout：
// 它把底钉成滚动原点，item 内增长必然顶走上方读位，滚动侧补偿结构性晚一帧必成两帧振荡）。
// 程序滚动只剩显式意图（发送回底 / 回底 FAB）与跟随钉底，全部挂起式让位手势；无 fire-and-forget 电平。
@Composable
internal fun MessageListScrollEffects(
    listState: LazyListState,
    followState: FollowState,
    touchFlag: ListTouchFlag,
    sid: String,
    savedScroll: SavedScrollStore?,
    probeSlot: Int,
    bottomPaddingPx: Float,
    sentMessageId: String?,
    hasNewer: Boolean,
    positions: BodyReadPositions,
    messages: List<ChatMessage>,
    rows: List<MessageReadRow>,
    restoredPosition: SavedScroll? = null,
) {
    val latestFollow by rememberUpdatedState(followState)
    val latestPadding by rememberUpdatedState(bottomPaddingPx)
    val latestHasNewer by rememberUpdatedState(hasNewer)
    val latestMessages by rememberUpdatedState(messages)
    val latestSendId by rememberUpdatedState(sentMessageId)
    var handledSend by rememberSaveable(sid) { mutableStateOf<String?>(null) }

    val pendingTail by rememberUpdatedState(LocalPendingTail.current)
    val latestRows by rememberUpdatedState(rows)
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
                val position = when {
                    row?.slice == null -> read.copy(block = null)
                    restoredPosition?.anchorId == read.anchorId && restoredPosition.block != null -> restoredPosition
                    else -> read
                }
                val key = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == listState.firstVisibleItemIndex }?.key
                val source = position.dataIndexOf(latestMessages)?.let(latestMessages::get) ?: return@let null
                val following = latestFollow.isFollowing
                latestSendId?.let { handledSend = it }
                latestFollow.restoreRead(following)
                DepartureRead(position, following, key as? String ?: read.anchorId, listState.firstVisibleItemScrollOffset, source)
            }
        }
        home.onDeparture = reader
        onDispose { if (home.onDeparture === reader) home.onDeparture = null }
    }

    // 1. 位置记录：贴底记哨兵，否则记首可见消息 id + 偏移；首帧布局前不记
    if (savedScroll != null) {
        LaunchedEffect(listState, sid) {
            snapshotFlow {
                val layout = listState.layoutInfo
                if (!latestHasNewer && layout.isAtBottom(latestPadding)) SavedScroll.Bottom else capture()
            }
                .filterNotNull()
                .drop(1)
                .collect { savedScroll[sid] = it }
        }
    }

    // 2. 跟随态 + 主动钉底（同一效应同一读数口，无竞态）：跟随中且无人碰屏时增长先补平、不进态机
    //    （增长/IME 不误判离底）；手势/惯性/读位回带才把 overhang 喂给态机（滞回判脱离/复跟）；
    //    手指在屏但未确认滚动 = 意图未确认不作数（静止按屏期间的增长既不钉也不判）
    val foreground = LocalNavForeground.current
    LaunchedEffect(listState, followState, foreground) {
        if (home != null && !foreground) return@LaunchedEffect
        var wasScrolling = false
        var userScroll = false
        var previousItemCount = 0
        var previousViewport = -1
        var previousPadding = -1
        snapshotFlow { Triple(listState.layoutInfo, latestHasNewer, latestFollow.isExpanding) }.collect { (layout, newer, expanding) ->
            if (newer) {
                previousItemCount = layout.totalItemsCount
                latestFollow.startDetached()
                return@collect
            }
            val overhang = layout.lastItemOverhangPx(latestPadding) ?: return@collect
            if (latestFollow.resolveReturn(overhang)) return@collect
            // 取证：每段滚动收尾吐一次正文构建/富内容账面（flush 内部空账早退，闸关零成本）
            val scrolling = listState.isScrollInProgress
            val touching = touchFlag.touching
            if (wasScrolling && !scrolling) RichPerfProbe.flush("滚动停")
            wasScrolling = scrolling
            userScroll = scrolling && (touching || userScroll)
            // 取证行整调用点包闸：sumOf 有迭代分配，闸关时不许跑
            if (ProbeGate.ON) ChatScrollProbe.pass(
                probeSlot,
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset,
                layout.visibleItemsInfo.firstOrNull()?.offset ?: 0,
                overhang,
                touching,
                scrolling,
                latestFollow.isFollowing,
                layout.visibleItemsInfo.size,
                layout.visibleItemsInfo.sumOf { it.size },
            )
            // Manual growth gets one decision at full size and one layout read after settling.
            // Actual gestures can still move and reattach the list during the animation.
            if (expanding && !userScroll) return@collect
            val oldItemCount = previousItemCount
            previousItemCount = layout.totalItemsCount
            val protectingReturn = latestFollow.protectsHomeRead
            if (protectingReturn && pendingTail || touching && !scrolling) return@collect
            if (protectingReturn && latestFollow.isFollowing && overhang > PinThresholdPx &&
                (latestFollow.visibleWriters > 0 || overhang.isFinite() &&
                    overhang >= (layout.viewportEndOffset - latestPadding) / 2 && oldItemCount > 0 &&
                    layout.viewportSize.height == previousViewport && layout.afterContentPadding == previousPadding && !touching && !scrolling)) {
                latestFollow.holdRead()
            }
            previousViewport = layout.viewportSize.height
            previousPadding = layout.afterContentPadding
            val canPin = latestFollow.isFollowing && !touching && !scrolling
            if (!overhang.isFinite()) {
                // 跟随中的新尾项可能尚未入屏。旧末项仍可见才继续追尾。
                val appended = oldItemCount > 0 && layout.totalItemsCount > oldItemCount &&
                    layout.visibleItemsInfo.last().index >= oldItemCount - 1
                if (canPin && appended && (!protectingReturn || layout.totalItemsCount == oldItemCount + 1)) {
                    listState.scrollOrYield { scrollToItem(layout.totalItemsCount - 1, TailScrollOffset) }
                } else if (protectingReturn) latestFollow.holdRead()
                else latestFollow.startDetached()
            } else if (canPin && overhang > PinThresholdPx) {
                ChatScrollProbe.ev("PIN", slot = probeSlot) { "scrollBy=${overhang.toInt()}px" }
                listState.scrollOrYield { scrollBy(overhang) }
            } else {
                latestFollow.onOverhang(overhang, fromUserScroll = userScroll)
            }
        }
    }

    // 3. 主动发送等自己的消息进入尾部窗口，再按当次布局的末行回底。
    val sendReady = sentMessageId != null && sentMessageId != handledSend && foreground && !hasNewer &&
        rows.any { messages[it.index].id == sentMessageId }
    if (sendReady) LaunchedEffect(listState, sentMessageId) {
        ChatScrollProbe.ev("newMsg回底", slot = probeSlot) { "total=${latestRows.size}" }
        latestFollow.follow()
        listState.scrollOrYield { scrollToItem(latestRows.lastIndex, TailScrollOffset) }
        handledSend = sentMessageId
    }

}
