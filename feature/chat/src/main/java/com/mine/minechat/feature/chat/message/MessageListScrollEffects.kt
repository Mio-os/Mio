package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter

// 底边贴底容差（px）：末项底边距锚线在此内 = 在底部（rikkahub 同款 8px——容差只吸收亚像素/半行余量）
private const val BottomTolerancePx = 8

// 「最近滚动过」窗口（ms）：FAB 只在这个窗口 + 不在底部时显示（rikkahub 同款 1500ms）
private const val RecentScrollMs = 1500L

// 更早页预取触发带（条）：首可见项下标 ≤ 此值即视为快翻到顶了
private const val olderPrefetchThreshold = 6

// 无状态几何判定：末项底边是否贴到锚线（视口底 − 底部 contentPadding），跟随语义的唯一真相源
internal fun LazyListState.isAtBottom(bottomPaddingPx: Float): Boolean {
    val last = layoutInfo.visibleItemsInfo.lastOrNull() ?: return false
    val anchor = layoutInfo.viewportEndOffset - bottomPaddingPx
    return last.offset + last.size <= anchor + BottomTolerancePx
}

// 消息列表全部滚动副作用（无状态跟随）：自动跟随钉底、IME 补偿、位置记录、
// 会话定位、发送回底、预取更早页；显式滚动由 MessageList 直接 scrollToItem
@Composable
internal fun MessageListScrollEffects(
    listState: LazyListState,
    sid: String,
    messageCount: Int,
    savedScroll: SavedScrollStore?,
    bottomPaddingPx: Float,
    awaitingFirstToken: Boolean,
    hasOlder: Boolean,
    onLoadOlder: () -> Unit,
    // 恢复完成闸：定位效应跑完置 true，记录效应据此放行
    positioned: androidx.compose.runtime.MutableState<Boolean>,
) {
    val density = LocalDensity.current
    val latestPadding by rememberUpdatedState(bottomPaddingPx)

    // 1. 自动跟随：布局变化且贴底时钉底
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo }
            .collect {
                if (!listState.isScrollInProgress && listState.isAtBottom(latestPadding)) {
                    listState.requestScrollToItem(listState.layoutInfo.totalItemsCount + 4)
                }
            }
    }

    // 2. IME 补偿：键盘高度差值直滚，仅贴底时补
    val ime = WindowInsets.ime
    var imeHeight by remember { mutableIntStateOf(0) }
    LaunchedEffect(density) {
        snapshotFlow { ime.getBottom(density) }
            .collect { keyboardHeight ->
                if (keyboardHeight != imeHeight) {
                    if (listState.isAtBottom(latestPadding)) {
                        listState.scrollBy((keyboardHeight - imeHeight).toFloat())
                    }
                    imeHeight = keyboardHeight
                }
            }
    }

    // 3. 位置记录：贴底哨兵 / index+offset
    if (savedScroll != null) {
        LaunchedEffect(listState, sid) {
            snapshotFlow {
                if (listState.isAtBottom(latestPadding)) {
                    SavedScroll.Bottom
                } else {
                    SavedScroll(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
                }
            }
                .drop(1)
                .filter { positioned.value }
                .collect { savedScroll[sid] = it }
        }
    }

    // 4. 会话定位：恢复记忆位置（无记忆/哨兵 → 钉底），完成才开记录闸
    LaunchedEffect(sid, messageCount > 0) {
        if (messageCount == 0) return@LaunchedEffect
        positioned.value = false
        val saved = savedScroll?.get(sid)
            ?.takeIf { it != SavedScroll.Bottom && it.index < messageCount }
        if (saved != null) {
            listState.scrollToItem(saved.index, saved.offset)
        } else {
            listState.scrollToItem(messageCount + 4)
        }
        positioned.value = true
    }

    // 5. 发送回底：awaitingFirstToken 上升沿直接钉底
    LaunchedEffect(awaitingFirstToken) {
        if (awaitingFirstToken) {
            listState.scrollToItem(listState.layoutInfo.totalItemsCount + 4)
        }
    }

    // 6. 预取更早页：首可见项进顶部带时回调上层
    val loadOlder by rememberUpdatedState(onLoadOlder)
    LaunchedEffect(listState, sid, hasOlder) {
        if (!hasOlder) return@LaunchedEffect
        snapshotFlow { listState.firstVisibleItemIndex <= olderPrefetchThreshold }
            .filter { it }
            .distinctUntilChanged()
            .collect { loadOlder() }
    }
}

// 「最近滚动过」：滚动结束后 RecentScrollMs 内为真，供 FAB 显隐防闪烁
@Composable
internal fun rememberRecentScroll(listState: LazyListState): Boolean {
    var recent by remember { mutableStateOf(false) }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }
            .collect { scrolling ->
                if (scrolling) {
                    recent = true
                } else {
                    delay(RecentScrollMs)
                    recent = false
                }
            }
    }
    return recent
}
