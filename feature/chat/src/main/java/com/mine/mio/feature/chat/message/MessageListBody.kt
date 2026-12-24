package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.text.LocalBackgroundTextMeasurementExecutor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.layout
import androidx.compose.ui.Alignment
import androidx.compose.ui.FrameRateCategory
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.model.log.ProbeGate
import com.mine.mio.core.renderengine.latex.LocalLatexMeasurer
import com.mine.mio.core.renderengine.latex.rememberLatexEnvironment
import com.mine.mio.core.renderengine.latex.LocalLatexEnvironment

// 流式落屏滑动退让回调：用户主动拖动或惯性滑行期间暂缓流式高度变更，停手立刻补齐（仅响应用户滚动，不拦程序自动跟底）。
internal val LocalStreamScrollPause = staticCompositionLocalOf<((Boolean) -> Unit)?> { null }

// Compose 1.9+ 官方后台文字预测量单线程执行器（进程级守护线程，零页面重建泄漏），
// 在 LazyColumn 预组合阶段提前预热系统字形/换行缓存，减轻主线程 measure 尖峰。
private val ChatTextMeasurementExecutor: java.util.concurrent.Executor by lazy {
    java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "mio-text-measure").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY - 1
        }
    }
}

// 列表壳：公式测量器 + 读位通道下发 + 触摸标志 + 正向 LazyColumn（新内容在底，锚定边 = 首可见项顶边）+ 右下角回底 FAB。
// contentPadding 物理上下语义：top = 视觉顶（滚动可穿入），bottom = 输入栏上方留白（底锚线，与 Effects 读数同源）；
// 短内容贴视觉顶（AI 助手式文档观感：新会话自顶向下写，非 IM 贴底）。
@Composable
internal fun MessageListBody(
    scroll: MessageScrollController,
    innerPadding: PaddingValues,
    listAnchor: ListAnchor,
    probeSlot: Int,
    onJumpToBottom: () -> Unit,
    modifier: Modifier = Modifier,
    contentTopInset: Dp = 0.dp,
    positions: BodyReadPositions,
    rows: List<MessageReadRow>,
    coldTail: Boolean,
    sessionKey: Any? = null,
    generating: Boolean = false,
    hasOlder: Boolean = false,
    hasNewer: Boolean = false,
    loadingOlder: Boolean = false,
    onLoadPage: (Boolean) -> Unit = {},
    onWarmPages: (Boolean) -> Unit = {},
    interaction: MessageInteractionState? = null,
    messageBubbleVisible: Boolean = true,
    content: LazyListScope.() -> Unit,
) {
    val listState = scroll.list
    val touchFlag = scroll.touch
    val paging = rememberPageScroll(listState, rows, hasOlder, hasNewer, onLoadPage, onWarmPages, touchFlag, scroll)
    val placed = remember(listState) { mutableStateOf(listState.layoutInfo.totalItemsCount > 0) }
    val sessionPlaced = remember(listState, sessionKey) { mutableStateOf(false) }
    LaunchedEffect(listState) {
        if (!placed.value) {
            snapshotFlow { listState.layoutInfo.totalItemsCount > 0 }.first { it }
            placed.value = true
            ChatScrollProbe.ev("markdown first body", slot = probeSlot) { "visible=${listState.firstVisibleItemIndex}" }
        }
    }
    val cacheEnabled = placed.value
    val cacheWindow = remember(cacheEnabled) {
        // Compose 1.10+ 官方推荐基线缓存窗（前 0.7 屏 / 后 0.3 屏），避免一次预取多屏重气泡引发主线程尖峰。
        LazyLayoutCacheWindow(aheadFraction = 0.7f, behindFraction = 0.3f, isNonScrollCachingEnabled = cacheEnabled)
    }
    val latexEnvironment = rememberLatexEnvironment()
    val contentViewport = remember { com.mine.mio.core.contentui.render.ContentViewport() }
    val appliedSessionKey = remember { BodySlotRef<Any?>(sessionKey) }
    if (appliedSessionKey.value != sessionKey) {
        SideEffect {
            appliedSessionKey.value = sessionKey
            contentViewport.resetScrollDirection()
        }
    }
    // 滚动方向先于 LazyColumn measure 上报给 ContentViewport，使长消息入屏首帧直接命中将露出的那一端。
    val viewportDirectionObserver = remember(contentViewport) {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            override fun onPreScroll(
                available: androidx.compose.ui.geometry.Offset,
                source: androidx.compose.ui.input.nestedscroll.NestedScrollSource,
            ): androidx.compose.ui.geometry.Offset {
                if (available.y != 0f) contentViewport.recordScrollDelta(-available.y)
                return androidx.compose.ui.geometry.Offset.Zero
            }

            override suspend fun onPreFling(
                available: androidx.compose.ui.unit.Velocity,
            ): androidx.compose.ui.unit.Velocity {
                if (available.y != 0f) contentViewport.recordScrollDelta(-available.y)
                return androidx.compose.ui.unit.Velocity.Zero
            }
        }
    }
    val aboveViewportScrollAdjust: (Int) -> Unit = remember(scroll, listState) {
        { deltaPx ->
            // 仅在非自动跟底态补偿视口上方估算修正，避免干扰程序自动跟底或顶部舞台；
            // dispatchRawDelta(+delta) 推进偏移量并上移内容，抵消上方块增高带来的视觉下推。
            if (deltaPx != 0 && !scroll.follow.isFollowing) {
                listState.dispatchRawDelta(deltaPx.toFloat())
            }
        }
    }
    // 同步活跃滑动状态给 ContentViewport，便于大表在 Fling 期间主动退让到后台预热而非阻塞主线程。
    LaunchedEffect(scroll, contentViewport) {
        snapshotFlow { scroll.userScrolling }
            .distinctUntilChanged()
            .collect { active -> contentViewport.setScrolling(active) }
    }
    DisposableEffect(contentViewport) {
        onDispose { contentViewport.setScrolling(false) }
    }
    // 滑动期流式退让：仅在用户手势拖动 / 惯性 Fling（scroll.userScrolling）期间暂缓流式刷新，
    // 程序自动跟底（maintainTail）不触发暂停；离场时无条件复位防滞留。
    val onStreamScrollPause = LocalStreamScrollPause.current
    if (onStreamScrollPause != null) {
        LaunchedEffect(scroll, onStreamScrollPause) {
            snapshotFlow { scroll.userScrolling }
                .distinctUntilChanged()
                .collect { active -> onStreamScrollPause(active) }
        }
        DisposableEffect(onStreamScrollPause) {
            onDispose { onStreamScrollPause(false) }
        }
    }
    // 取证（随全局 ProbeGate）：jank 心跳 + Body 重组标记（判「content lambda 是否换新实例」）
    ChatScrollJankTickerHost(probeSlot)
    if (ProbeGate.scrollTraceOn) SideEffect { ChatScrollProbe.ev("Body重组", slot = probeSlot) }
    Box(modifier.fillMaxSize()) {
        // 遵守 Android 15+ ARR 规范：触摸滑动/惯性 Fling 由 LazyColumn 与 HWUI 原生自动投票；
        // 非触摸驱动的流式吐字由独立零尺寸叶子节点原地切换 High/Default，避免滑动起止触发 MessageListBody 重组或篡改 LazyColumn 修饰符链。
        GeneratingFrameRateVote(generating = generating)
        CompositionLocalProvider(
            LocalBackgroundTextMeasurementExecutor provides ChatTextMeasurementExecutor,
            LocalLatexMeasurer provides latexEnvironment.measurer,
            LocalLatexEnvironment provides latexEnvironment,
            com.mine.mio.core.contentui.render.LocalContentViewport provides contentViewport,
            com.mine.mio.core.contentui.render.LocalAboveViewportScrollAdjust provides aboveViewportScrollAdjust,
            LocalMessageInteraction provides interaction,
            LocalListAnchor provides listAnchor,
            LocalReadPositions provides positions,
            LocalTopStageAnchor provides scroll.topStage,
        ) {
            NativeMessageSelection(interaction, messageBubbleVisible = messageBubbleVisible) {
                LazyColumn(
                    state = listState,
                    cacheWindow = cacheWindow,
                    overscrollEffect = null,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag(ChatMessageListTestTag)
                        .trackListTouch(touchFlag)
                        .nestedScroll(viewportDirectionObserver)
                        .nestedScroll(scroll.userScrollConnection)
                        .nestedScroll(paging)
                        .padding(top = innerPadding.calculateTopPadding())
                        .layout { measurable, constraints ->
                            // Let the actual first measure resolve the oversized tail offset. In the
                            // predictive pass it would become an animated scroll correction.
                            if (isLookingAhead && coldTail && !sessionPlaced.value) {
                                layout(constraints.maxWidth, constraints.maxHeight) {}
                            } else {
                                val list = measurable.measure(constraints)
                                if (!isLookingAhead && !sessionPlaced.value) {
                                    sessionPlaced.value = true
                                }
                                layout(list.width, list.height) { list.placeRelative(0, 0) }
                            }
                        }
                        .onGloballyPositioned {
                            contentViewport.update(it)
                            positions.viewport = it
                        },
                    contentPadding = PaddingValues(
                        start = Dimens.spacingL,
                        end = Dimens.spacingL,
                        top = Dimens.spacingL + contentTopInset,
                        bottom = bottomAnchorPadding(innerPadding),
                    ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    content = content,
                )
            }
        }

        if (interaction != null) {
            InlineSelectionLifecycle(interaction, listState)
        }

        LoadOlderChip(
            visible = loadingOlder && !listState.canScrollBackward,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = innerPadding.calculateTopPadding() + contentTopInset),
        )

        // 回底 FAB：右下角悬浮于输入栏上方，点击 = 显式回原点（待尾行发布完再执行）
        FollowFab(
            listState = listState,
            scroll = scroll,
            onClick = onJumpToBottom,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(
                    end = Dimens.spacingL,
                    bottom = innerPadding.calculateBottomPadding() + Dimens.spacingL,
                ),
        )
    }
}

// FAB 显隐跟随态读点收口：isFollowing 与 canScrollForward 的组合读只住本壳；
// 物理不变量（!canScrollForward，含不足一屏）兜底：无法继续往下滚时绝不显示回底按钮。
@Composable
private fun FollowFab(
    listState: LazyListState,
    scroll: MessageScrollController,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val canScrollDown by remember(listState) { derivedStateOf { listState.canScrollForward } }
    JumpToBottomFab(
        visible = (!scroll.follow.isFollowing || !scroll.autoScrollEnabled) && canScrollDown,
        onClick = onClick,
        modifier = modifier,
    )
}

internal const val ChatMessageListTestTag = "mio_chat_message_list"

@Composable
private fun GeneratingFrameRateVote(generating: Boolean) {
    Box(
        modifier = Modifier.preferredFrameRate(
            if (generating) FrameRateCategory.High else FrameRateCategory.Default,
        ),
    )
}

private class BodySlotRef<T>(var value: T)
