package com.mine.mio.core.designsystem.component

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.mine.mio.core.designsystem.R
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.SchemeColorSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceFill
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.style.solidColor
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.style.tweenSpec
import kotlinx.coroutines.channels.Channel
import kotlin.math.ceil
import kotlin.math.roundToInt

private val SettingsTopBarHeight = 56.dp
private val SettingsLargeTitleExtra = 44.dp
private val ClassicLargeTitleStartPadding = 20.dp
private val ClassicLargeTitleScrollStartPadding = 4.dp
private val ClassicLargeTitleBottomPadding = 6.dp
private const val ClassicLargeTitleFadeRate = 1.4f
private val ClassicAlwaysCollapsed: () -> Float = { 1f }

// 大标题槽位高随当前字体放缩自适应：1.0x 下与 SettingsLargeTitleExtra 像素一致，大字号放缩下向上取整像素防裁剪。
@Composable
internal fun settingsClassicLargeTitleHeight(): Dp {
    val density = LocalDensity.current
    val lineHeight = MaterialTheme.typography.headlineMedium.lineHeight
    val textHeight = if (lineHeight.isSpecified) with(density) { ceil(lineHeight.toPx()).toDp() } else 0.dp
    return maxOf(SettingsLargeTitleExtra, textHeight + ClassicLargeTitleBottomPadding)
}

// 简洁版固定高度顶栏：高度恒为状态栏 + 56dp，杜绝在 Scaffold.topBar 内动态改高度引发整页每帧重排；
// 折叠态小标题透明度仅在绘制期 graphicsLayer 内读取。
@Composable
internal fun SettingsCollapsingTopBar(
    title: String,
    onBack: () -> Unit,
    collapseProgress: () -> Float,
    actions: @Composable RowScope.() -> Unit = {},
    collapsible: Boolean = true,
) {
    val barBg = LocalSurfaceEngine.current.pageCanvasColor(solidColor(SchemeColorSlot.SurfaceContainer))
    val isForeground = LocalNavForeground.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .surface(SurfaceStyle(SurfaceFill.Solid(barBg)), RectangleShape)
            .statusBarsPadding()
            .height(SettingsTopBarHeight),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MioIconButton(onClick = { if (isForeground) onBack() }) {
            Icon(
                imageVector = LocalMioIconPack.current.resolve(MioIconKey.Back),
                contentDescription = stringResource(R.string.settings_back),
            )
        }
        if (collapsible) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .graphicsLayer { alpha = collapseProgress() },
            )
        } else {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        actions()
    }
}

@Composable
private fun ClassicLargeTitleHeader(
    title: String,
    collapseProgress: () -> Float,
    height: Dp = settingsClassicLargeTitleHeight(),
    startPadding: Dp = ClassicLargeTitleStartPadding,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height),
        contentAlignment = Alignment.BottomStart,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(start = startPadding, bottom = ClassicLargeTitleBottomPadding)
                .graphicsLayer {
                    alpha = (1f - collapseProgress() * ClassicLargeTitleFadeRate).coerceIn(0f, 1f)
                },
        )
    }
}

// 简洁版 SettingsPage：固定 56dp 顶栏 + 随滚动平滑淡出的大标题（零 Scaffold 高度重排与组合期滚动读取）
@Composable
internal fun SimpleSettingsPage(
    title: String,
    onBack: () -> Unit,
    bottomBar: (@Composable () -> Unit)?,
    topBarActions: @Composable RowScope.() -> Unit,
    contentScrollable: Boolean,
    collapsible: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    val density = LocalDensity.current
    val largeTitleHeight = settingsClassicLargeTitleHeight()
    val largeTitlePx = with(density) { largeTitleHeight.toPx() }.coerceAtLeast(1f)
    val extraPx = largeTitlePx.roundToInt()
    val scrollState = if (contentScrollable) rememberScrollState() else null
    val titleState = if (!contentScrollable && collapsible) rememberCollapsibleTitleState(largeTitlePx) else null
    val collapseProgress: () -> Float = remember(scrollState, titleState, collapsible, largeTitlePx) {
        when {
            !collapsible -> ClassicAlwaysCollapsed
            scrollState != null -> ({ (scrollState.value / largeTitlePx).coerceIn(0f, 1f) })
            titleState != null -> ({ titleState.collapseProgress })
            else -> ClassicAlwaysCollapsed
        }
    }

    val pageBg = LocalSurfaceEngine.current.pageCanvasColor(solidColor(SchemeColorSlot.SurfaceContainer))
    Scaffold(
        containerColor = pageBg,
        topBar = {
            SettingsCollapsingTopBar(
                title = title,
                onBack = onBack,
                collapseProgress = collapseProgress,
                actions = topBarActions,
                collapsible = collapsible,
            )
        },
        bottomBar = bottomBar ?: {},
    ) { innerPadding ->
        CompositionLocalProvider(LocalSettingsTabsTopInset provides 0.dp) {
            if (scrollState != null) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .consumeWindowInsets(innerPadding)
                        .imePadding()
                        .verticalScroll(scrollState)
                        .padding(
                            start = Dimens.pageSideInset,
                            end = Dimens.pageSideInset,
                            bottom = Dimens.pageBottomInset,
                        ),
                    verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
                ) {
                    if (collapsible) {
                        ClassicLargeTitleHeader(
                            title = title,
                            collapseProgress = collapseProgress,
                            height = largeTitleHeight,
                            startPadding = ClassicLargeTitleScrollStartPadding,
                        )
                    }
                    content()
                }
            } else if (titleState != null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .consumeWindowInsets(innerPadding)
                        .imePadding()
                        .nestedScroll(titleState.nestedScrollConnection)
                        .clipToBounds(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .layout { measurable, constraints ->
                                val placeable = measurable.measure(constraints)
                                layout(constraints.maxWidth, constraints.maxHeight) {
                                    placeable.placeRelative(0, extraPx - titleState.scrollPx.roundToInt())
                                }
                            }
                            .padding(
                                start = Dimens.pageSideInset,
                                end = Dimens.pageSideInset,
                                bottom = Dimens.pageBottomInset,
                            ),
                        verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
                        content = content,
                    )
                    ClassicLargeTitleHeader(
                        title = title,
                        collapseProgress = collapseProgress,
                        height = largeTitleHeight,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .graphicsLayer { translationY = -titleState.scrollPx },
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .consumeWindowInsets(innerPadding)
                        .imePadding()
                        .padding(
                            start = Dimens.pageSideInset,
                            end = Dimens.pageSideInset,
                            bottom = Dimens.pageBottomInset,
                        ),
                    verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
                    content = content,
                )
            }
        }
    }
}

// 简洁版 SettingsTabsPage：固定 56dp 顶栏 + placement 阶段折叠大标题 + 悬浮底部页签条，LocalSettingsTabsTopInset 恒 0dp
@Composable
internal fun SimpleSettingsTabsPage(
    title: String,
    onBack: () -> Unit,
    tabs: List<String>?,
    selectedTab: Int,
    onTabSelect: (Int) -> Unit,
    topBarActions: @Composable RowScope.() -> Unit,
    bottomBarLeading: (@Composable () -> Unit)?,
    bottomBarTrailing: (@Composable () -> Unit)?,
    maxVisibleTabs: Int,
    contentSwipeEnabled: Boolean,
    content: @Composable ColumnScope.(Int) -> Unit,
) {
    val density = LocalDensity.current
    val largeTitleHeight = settingsClassicLargeTitleHeight()
    val largeTitlePx = with(density) { largeTitleHeight.toPx() }.coerceAtLeast(1f)
    val extraPx = largeTitlePx.roundToInt()
    val titleState = rememberCollapsibleTitleState(largeTitlePx)
    val collapseProgress: () -> Float = remember(titleState) { { titleState.collapseProgress } }
    val keyboardVisible = WindowInsets.ime.getBottom(density) > 0
    val pagerState = tabs?.let { rememberPagerState(initialPage = selectedTab, pageCount = { it.size }) }
    val tabPosition = pagerState?.let { state ->
        remember(state) { derivedStateOf { state.currentPage + state.currentPageOffsetFraction } }
    }
    val sync = remember { SwipeTabSync() }
    var pageWidthPx by remember { mutableFloatStateOf(0f) }
    val dragCommands = remember { Channel<TabsDragCommand>(Channel.UNLIMITED) }
    val motion = LocalMioStyleKit.current.tokens.motion
    val reducedMotion = LocalReducedMotion.current
    val instantCut by rememberUpdatedState(reducedMotion || motion.paradigm == MotionParadigm.Instant)
    val settleSpec by rememberUpdatedState(
        motion.tweenSpec<Float>(
            durationMillis = TabPagerScrollMillis,
            easing = FastOutSlowInEasing,
            reducedMotion = reducedMotion,
        ),
    )
    LaunchedEffect(pagerState, dragCommands) {
        pagerState?.let {
            consumeTabsDragCommands(
                pagerState = it,
                commands = dragCommands,
                instantCut = { instantCut },
                settleSpec = { settleSpec },
            )
        }
    }
    val dragEnabled = pagerState != null && !keyboardVisible
    val pageBg = LocalSurfaceEngine.current.pageCanvasColor(solidColor(SchemeColorSlot.SurfaceContainer))
    val glassBackdrop = rememberNavGlassBackdrop(pageBg, enabled = tabs != null)

    Scaffold(
        containerColor = pageBg,
        topBar = {
            SettingsCollapsingTopBar(
                title = title,
                onBack = onBack,
                collapseProgress = collapseProgress,
                actions = topBarActions,
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding()
                .onSizeChanged { pageWidthPx = it.width.toFloat() }
                .nestedScroll(titleState.nestedScrollConnection)
                .clipToBounds(),
        ) {
            CompositionLocalProvider(LocalSettingsTabsTopInset provides 0.dp) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(constraints)
                            layout(constraints.maxWidth, constraints.maxHeight) {
                                placeable.placeRelative(0, extraPx - titleState.scrollPx.roundToInt())
                            }
                        }
                        .then(if (glassBackdrop != null) Modifier.layerBackdrop(glassBackdrop) else Modifier),
                ) {
                    if (pagerState == null) {
                        content(selectedTab)
                    } else {
                        SwipeableTabsContent(
                            pagerState = pagerState,
                            tabs = tabs.orEmpty(),
                            selectedTab = selectedTab,
                            onTabSelect = onTabSelect,
                            sync = sync,
                            userScrollEnabled = contentSwipeEnabled && !keyboardVisible,
                            content = content,
                        )
                    }
                }
            }
            ClassicLargeTitleHeader(
                title = title,
                collapseProgress = collapseProgress,
                height = largeTitleHeight,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .graphicsLayer { translationY = -titleState.scrollPx },
            )
            tabs?.let {
                TabsBottomBar(
                    tabs = it,
                    maxVisible = maxVisibleTabs,
                    selectedTab = selectedTab,
                    onTabSelect = onTabSelect,
                    leading = bottomBarLeading,
                    trailing = bottomBarTrailing,
                    position = tabPosition,
                    onPositionDrag = if (dragEnabled) { deltaPages ->
                        if (pageWidthPx > 0f) dragCommands.trySend(TabsDragCommand.Drag(deltaPages * pageWidthPx))
                    } else null,
                    onPositionDragEnd = if (dragEnabled) { targetPage ->
                        sync.onDragEnd()
                        val last = it.lastIndex.coerceAtLeast(0)
                        dragCommands.trySend(TabsDragCommand.Settle(targetPage.coerceIn(0, last)))
                    } else null,
                    glassBackdrop = glassBackdrop,
                )
            }
        }
    }
}
