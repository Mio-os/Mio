package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter

// 贴底容差（px）：只吸收亚像素/半行余量，供位置记忆判「贴底哨兵」
private const val BottomTolerancePx = 8

// 跟随带（dp）：末条底边离锚线在此内 = 仍在跟随；软阈值（MUI 150px / stick-to-bottom 70px 同量级）
internal val FollowBandDp = 24.dp

// 复跟带（dp）= 跟随带一半：离开 24dp 才算脱离、回到 12dp 才算复跟（滞回，防边界抖动）
internal val AttachBandDp = 12.dp

// 更早页预取触发带（条）：首可见项下标 ≤ 此值即视为快翻到顶了
private const val olderPrefetchThreshold = 6

// 末条底边探出锚线多少 px：>0 = 离底多远；null = 尚未布局
internal fun LazyListState.lastItemOverhangPx(bottomPaddingPx: Float): Float? {
    val last = layoutInfo.visibleItemsInfo.lastOrNull() ?: return null
    val anchor = layoutInfo.viewportEndOffset - bottomPaddingPx
    return (last.offset + last.size) - anchor
}

// 末项底边是否贴到锚线（位置记忆的「贴底哨兵」判据，不是跟随判据）
internal fun LazyListState.isAtBottom(bottomPaddingPx: Float): Boolean {
    val overhang = lastItemOverhangPx(bottomPaddingPx) ?: return false
    return overhang <= BottomTolerancePx
}

// 消息列表全部滚动副作用：跟随态由几何越带/回带驱动，程序滚动只在「跟随 + 无人碰屏 + 不在滚」时发。
@Composable
internal fun MessageListScrollEffects(
    listState: LazyListState,
    followState: FollowState,
    touchFlag: ListTouchFlag,
    sid: String,
    savedScroll: SavedScrollStore?,
    bottomPaddingPx: Float,
    awaitingFirstToken: Boolean,
    hasOlder: Boolean,
    onLoadOlder: () -> Unit,
    // 恢复完成闸：首次布局跑完置 true，记录效应据此放行
    positioned: MutableState<Boolean>,
) {
    val density = LocalDensity.current
    val latestPadding by rememberUpdatedState(bottomPaddingPx)
    val latestFollow by rememberUpdatedState(followState)

    // 1. 位置记录：贴底记哨兵，否则记 index+offset；首帧布局完成才开闸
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

    // 2. 跟随态：几何越带 = 用户把列表带走，回带 = 复跟；首次真实布局完成才算恢复到位
    LaunchedEffect(listState, followState) {
        snapshotFlow { listState.lastItemOverhangPx(latestPadding) }
            .collect { overhang ->
                if (overhang != null) {
                    if (!positioned.value) positioned.value = true
                    latestFollow.onGeometry(overhang)
                    // 落点已被本次测量消费，在飞标记随之失效
                    latestFollow.takePendingPin()
                }
            }
    }

    // 3. 手指落下：确有在飞钉底电平才把它改写回当前静止位置，否则它会在下一次测量里把人拽回底
    LaunchedEffect(listState, touchFlag, followState) {
        snapshotFlow { touchFlag.touching }.collect { touching ->
            if (touching && latestFollow.takePendingPin()) {
                listState.requestScrollToItem(
                    listState.firstVisibleItemIndex,
                    listState.firstVisibleItemScrollOffset,
                )
            }
        }
    }

    // 4. 自动跟随：跟随中 + 无人碰屏 + 不在滚 + 内容探出锚线 ⇒ 合流钉底（与涨幅同一次测量落地）
    LaunchedEffect(listState, followState) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo }.collect {
            if (!latestFollow.isFollowing || touchFlag.touching || listState.isScrollInProgress) {
                return@collect
            }
            val overhang = listState.lastItemOverhangPx(latestPadding) ?: return@collect
            if (overhang > 0f) {
                latestFollow.markPinIssued()
                listState.requestScrollToItem(listState.layoutInfo.totalItemsCount + 4)
            }
        }
    }

    // 5. IME：只在跟随且无人碰屏时按差值直滚（读历史的人不被键盘拽）
    val ime = WindowInsets.ime
    var imeHeight by remember { mutableIntStateOf(0) }
    LaunchedEffect(density) {
        snapshotFlow { ime.getBottom(density) }.collect { keyboardHeight ->
            if (keyboardHeight != imeHeight) {
                if (latestFollow.isFollowing && !touchFlag.touching && listState.isAtBottom(latestPadding)) {
                    listState.scrollBy((keyboardHeight - imeHeight).toFloat())
                }
                imeHeight = keyboardHeight
            }
        }
    }

    // 6. 发送回底：awaitingFirstToken 上升沿 = 用户要最新 ⇒ 显式复跟 + 到底
    LaunchedEffect(awaitingFirstToken) {
        if (awaitingFirstToken) {
            latestFollow.follow()
            listState.scrollToItem(listState.layoutInfo.totalItemsCount + 4)
        }
    }

    // 7. 预取更早页：首可见项进顶部带（上升沿，防连环加载）
    val loadOlder by rememberUpdatedState(onLoadOlder)
    LaunchedEffect(listState, sid, hasOlder) {
        if (!hasOlder) return@LaunchedEffect
        snapshotFlow { listState.firstVisibleItemIndex <= olderPrefetchThreshold }
            .filter { it }
            .distinctUntilChanged()
            .collect { loadOlder() }
    }
}