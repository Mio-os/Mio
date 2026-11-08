package com.mine.minechat.feature.chat.message

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.isActive

// 跟随带（dp）：原点项内偏移超过此值 = 脱离（软阈值，MUI 150px / stick-to-bottom 70px 同量级）
internal val FollowBandDp = 24.dp

// 复跟带（dp）= 跟随带一半：滞回防边界抖动
internal val AttachBandDp = 12.dp

// 更早页预取触发带（条）：末可见项（历史端）下标距链首 ≤ 此值 = 快翻到顶了
private const val olderPrefetchThreshold = 6

// 程序滚动统一口：用户手势持有滚动锁时让位（只吞本次），effect 本体被销毁时照常向上抛
internal suspend fun LazyListState.scrollOrYield(block: suspend LazyListState.() -> Unit) {
    try {
        block()
    } catch (e: CancellationException) {
        if (!currentCoroutineContext().isActive) throw e
    }
}

// 消息列表全部滚动副作用（反转布局，原点 = index 0 = 视觉底）：
// 流式增长/图片落地/展开收起天然钉底（原点不动，零滚动调用）；程序滚动只有显式意图
// （发送回底 / 回底 FAB / 跟随中新消息 / 跟随带内扫残差），全部挂起式让位手势——
// 无 fire-and-forget 电平，「派发时合法、生效时在手势中」一类事故结构性不存在。
// ⚠ 读位冻结禁止用滚动补偿（2026-11-09 真机打回）：snapshotFlow 读到的是增长已画完的帧，
// scrollBy 落在下一帧 ⇒ 每 delta 两帧振荡（一抖一抖）；唯一无抖物理 = 锚定原生（零滚动调用），
// 读位若要真冻结，唯一正解是把增长源拆出锚点所在 item（详版 → 全账 §13.4）。
// 2026-11-08 官方对齐（JetChat Conversation.kt）：回底只挂用户显式意图——
// 旧「awaitingFirstToken 上升沿回底」已退役（内核相位轮间闪变会拽走在读历史的用户）。
@Composable
internal fun MessageListScrollEffects(
    listState: LazyListState,
    followState: FollowState,
    touchFlag: ListTouchFlag,
    sid: String,
    savedScroll: SavedScrollStore?,
    lastMessageId: String?,
    lastIsUserSend: Boolean,
    hasOlder: Boolean,
    onLoadOlder: () -> Unit,
) {
    val latestFollow by rememberUpdatedState(followState)

    // 1. 位置记录：原点项可见记哨兵，否则记首可见消息 id + 偏移；首帧布局前不记
    if (savedScroll != null) {
        LaunchedEffect(listState, sid) {
            snapshotFlow {
                val first = listState.layoutInfo.visibleItemsInfo.firstOrNull() ?: return@snapshotFlow null
                if (first.index == 0) SavedScroll.Bottom
                else SavedScroll(first.key as String, listState.firstVisibleItemScrollOffset)
            }
                .filterNotNull()
                .drop(1)
                .collect { savedScroll[sid] = it }
        }
    }

    // 2. 跟随态：滚动位驱动越带脱离 / 回带复跟（首发射 = 首帧就位的位置，天然正确）
    LaunchedEffect(listState, followState) {
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .collect { (index, offset) -> latestFollow.onScrollPosition(index, offset.toFloat()) }
    }

    // 3. 新消息回原点（JetChat resetScroll 同构）：末条 id 变时——用户发送（source=user 的用户行
    //    = 发送/插话落行）无条件复跟回原点；助手侧变化（新回复/重生成/换版本）只在跟随时保持
    //    原点，读历史不打扰；程序化轮（schedule/goal/子代理）的用户行不算发送、永不拽人
    val latestLastId by rememberUpdatedState(lastMessageId)
    val latestLastIsUserSend by rememberUpdatedState(lastIsUserSend)
    LaunchedEffect(listState, followState) {
        snapshotFlow { latestLastId }
            .drop(1)
            .collect {
                if (latestLastIsUserSend) latestFollow.follow()
                if (latestFollow.isFollowing) listState.scrollOrYield { scrollToItem(0) }
            }
    }

    // 4. 跟随带内扫残差：内容变化（流式/图片/展开）时把原点项内偏移相对扫平（非电平，让位手势）；
    //    三重现场闸与显式意图一致：手指在屏 / 滚动中（含惯性）一律不碰
    LaunchedEffect(listState, followState) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo }.collect {
            if (!latestFollow.isFollowing || touchFlag.touching || listState.isScrollInProgress) {
                return@collect
            }
            if (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset > 0) {
                listState.scrollOrYield { scrollBy(-listState.firstVisibleItemScrollOffset.toFloat()) }
            }
        }
    }

    // 5. 预取更早页：末可见项进历史端带（上升沿，防连环加载）
    val loadOlder by rememberUpdatedState(onLoadOlder)
    LaunchedEffect(listState, sid, hasOlder) {
        if (!hasOlder) return@LaunchedEffect
        snapshotFlow {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()
            (last?.index ?: 0) >= listState.layoutInfo.totalItemsCount - 1 - olderPrefetchThreshold
        }
            .filter { it }
            .distinctUntilChanged()
            .collect { loadOlder() }
    }
}
