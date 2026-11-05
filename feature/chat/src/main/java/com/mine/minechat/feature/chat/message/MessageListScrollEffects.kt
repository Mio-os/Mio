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

/**
 * **在底部吗？** —— 无状态几何判定，跟随语义的唯一真相源（rikkahub 同构）。
 *
 * 不维护任何 `following` 布尔：每次需要时**当场量一次**末项底边到锚线（视口底 − 底部 contentPadding）
 * 的距离。由此：
 * - 用户滚走 → 此函数返回 false → 自动跟随天然停（不需要“脱离判据”）；
 * - 滚回底部 → 返回 true → 下一次布局变化天然钉回（不需要“回归判据”）；
 * - 展开卡片把底边推出屏 → false → 不钉（不需要读位闸）；
 * - 收起回来 → true → 钉回（不需要补钉）。
 */
internal fun LazyListState.isAtBottom(bottomPaddingPx: Float): Boolean {
    val last = layoutInfo.visibleItemsInfo.lastOrNull() ?: return false
    val anchor = layoutInfo.viewportEndOffset - bottomPaddingPx
    return last.offset + last.size <= anchor + BottomTolerancePx
}

/**
 * [MessageList] 的全部滚动副作用——**无状态跟随**（2026-11-05 按 rikkahub 结构重写）：
 *
 * 1. **自动跟随**（整个跟随语义的全部代码）：布局有任何变化（流式 chunk / 图片落地 / 展开
 *    收起 / 底栏增减 / 消息增删——`visibleItemsInfo` 全部覆盖）且不在滚动中且在底部
 *    ⇒ `requestScrollToItem(count + 4)` 钉底（越界即 clamp 到末项底边 + contentPadding）。
 *    `requestScrollToItem` 是“下一次测量消费”的电平 ⇒ 与增长同帧落地，无首帧下垂。
 * 2. **IME 补偿**：键盘高度差值直滚（贴底时才补——读历史的人不被键盘拽动）。
 * 3. **位置记录**：贴底记 [SavedScroll.Bottom] 哨兵，否则记 index+offset。
 * 4. **会话定位**：恢复记忆位置（无记忆/哨兵 → 钉底），恢复完成才开记录闸。
 * 5. **发送回底**：`awaitingFirstToken` 上升沿 = 用户明确意图，直接钉底。
 * 6. **预取更早页**：首可见项进入顶部带 → 回调上层。
 *
 * 显式滚动（FAB 回底 / 发送）由 [MessageList] 直接 `scrollToItem`；本文件零状态机、
 * 零指令队列、零闸门——用户滚动的优先级由框架的“程序滚动让位手势”天然保证。
 */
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
    /** 恢复完成闸：定位效应跑完置 true，记录效应据此放行（防恢复前的旧位置覆盖记忆）。 */
    positioned: androidx.compose.runtime.MutableState<Boolean>,
) {
    val density = LocalDensity.current
    val latestPadding by rememberUpdatedState(bottomPaddingPx)

    // ── 1. 自动跟随：跟随语义的全部 ─────────────────────────────────────────────
    // visibleItemsInfo 在**任何**影响布局的变化后都会换新实例（item 尺寸/位移/数量），
    // 因此这一个收集器天然覆盖旧机器的意图②④、点火①②、heightLanded、BottomInsetDelta 全部场景。
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo }
            .collect {
                if (!listState.isScrollInProgress && listState.isAtBottom(latestPadding)) {
                    listState.requestScrollToItem(listState.layoutInfo.totalItemsCount + 4)
                }
            }
    }

    // ── 2. IME 补偿：键盘差值直滚（rikkahub ImeLazyListAutoScroller 同构 + 贴底条件）────
    // 只在贴底时补：读历史的人键盘弹起不该被拽。收起方向差值为负、向上滚相抵，同一条线。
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

    // ── 3. 位置记录：贴底哨兵 / index+offset ─────────────────────────────────────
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

    // ── 4. 会话定位：恢复记忆位置（无记忆/哨兵/越界 → 钉底），完成才开记录闸 ─────────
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

    // ── 5. 发送回底：awaitingFirstToken 上升沿 = 「刚点了发送，给我看最新」 ──────────
    LaunchedEffect(awaitingFirstToken) {
        if (awaitingFirstToken) {
            listState.scrollToItem(listState.layoutInfo.totalItemsCount + 4)
        }
    }

    // ── 6. 预取更早页：首可见项进顶部带 → 拼接更早一页（上升沿，防连环加载） ──────────
    val loadOlder by rememberUpdatedState(onLoadOlder)
    LaunchedEffect(listState, sid, hasOlder) {
        if (!hasOlder) return@LaunchedEffect
        snapshotFlow { listState.firstVisibleItemIndex <= olderPrefetchThreshold }
            .filter { it }
            .distinctUntilChanged()
            .collect { loadOlder() }
    }
}

/**
 * 「最近滚动过」：任何滚动（含惯性）结束后 [RecentScrollMs] 内为真。
 * FAB 显隐用它防闪烁——流式期自动钉底造成的瞬时离底不会点亮 FAB（那不是用户滚的）。
 */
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
