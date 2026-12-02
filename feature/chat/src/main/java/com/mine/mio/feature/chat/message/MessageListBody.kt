package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.layout
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.model.log.ProbeGate
import com.mine.mio.core.renderengine.latex.LocalLatexMeasurer
import com.mine.mio.core.renderengine.latex.rememberLatexEnvironment
import com.mine.mio.core.renderengine.latex.LocalLatexEnvironment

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
    pagePending: Boolean,
    coldTail: Boolean,
    hasOlder: Boolean = false,
    hasNewer: Boolean = false,
    loadingOlder: Boolean = false,
    onLoadPage: (Boolean) -> Unit = {},
    onWarmPages: (Boolean) -> Unit = {},
    interaction: MessageInteractionState? = null,
    content: LazyListScope.() -> Unit,
) {
    val listState = scroll.list
    val rawTail = LocalTailChange.current?.current
    val touchFlag = scroll.touch
    val scrollInput = rememberMessageScrollInputModifier(scroll.input)
    val bodyPages = remember(positions) { BodyPagingEdges(positions) }
    val paging = rememberPageScroll(listState, rows, hasOlder, hasNewer, onLoadPage, onWarmPages, touchFlag, scroll.input, bodyPages, pagePending, interaction)
    val placed = remember(listState) { mutableStateOf(false) }
    LaunchedEffect(listState) {
        if (!placed.value) {
            snapshotFlow { listState.layoutInfo.totalItemsCount > 0 }.first { it }
            placed.value = true
            ChatScrollProbe.ev("markdown first body", slot = probeSlot) { "visible=${listState.firstVisibleItemIndex}" }
        }
    }
    val cacheEnabled = placed.value
    val cacheWindow = remember(cacheEnabled) {
        LazyLayoutCacheWindow(aheadFraction = 0.5f, behindFraction = 0.2f, isNonScrollCachingEnabled = cacheEnabled)
    }
    val latexEnvironment = rememberLatexEnvironment()
    val contentViewport = remember { com.mine.mio.core.contentui.render.ContentViewport() }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val stageSlackDp = with(density) { scroll.topStage.slackPx.toDp() }
    val streamPlacement = remember(scroll, scope) {
        StreamTailPlacement(scroll, scope)
    }
    // 取证（随全局 ProbeGate）：jank 心跳 + Body 重组标记（判「content lambda 是否换新实例」）
    ChatScrollJankTickerHost(probeSlot)
    if (ProbeGate.ON) SideEffect { ChatScrollProbe.ev("Body重组", slot = probeSlot) }
    Box(modifier.fillMaxSize()) {
        CompositionLocalProvider(
            LocalLatexMeasurer provides latexEnvironment.measurer,
            LocalLatexEnvironment provides latexEnvironment,
            com.mine.mio.core.contentui.render.LocalContentViewport provides contentViewport,
            LocalMessageInteraction provides interaction,
            LocalListAnchor provides listAnchor,
            LocalReadPositions provides positions,
            LocalBodyPaging provides bodyPages,
            LocalMessageScrollInput provides scroll.input,
            LocalStreamForeground provides rememberStreamForeground(),
            LocalStreamTailPlacement provides streamPlacement,
        ) {
            NativeMessageSelection(interaction) {
                LazyColumn(
                    state = listState,
                    cacheWindow = cacheWindow,
                    userScrollEnabled = false,
                    overscrollEffect = null,
                    modifier = Modifier
                        .fillMaxSize()
                        .homeRecoveryLayout(rawTail)
                        .nestedScroll(paging)
                        .then(scrollInput)
                        .padding(top = innerPadding.calculateTopPadding())
                        .layout { measurable, constraints ->
                            // Let the actual first measure resolve the oversized tail offset. In the
                            // predictive pass it would become an animated scroll correction.
                            if (isLookingAhead && coldTail && !placed.value) {
                                layout(constraints.maxWidth, constraints.maxHeight) {}
                            } else {
                                val list = measurable.measure(constraints)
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
                        bottom = bottomAnchorPadding(innerPadding) + stageSlackDp,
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
        visible = (!scroll.follow.isFollowing || !scroll.autoScrollEnabled || scroll.awaitingExpansion) && canScrollDown,
        onClick = onClick,
        modifier = modifier,
    )
}
