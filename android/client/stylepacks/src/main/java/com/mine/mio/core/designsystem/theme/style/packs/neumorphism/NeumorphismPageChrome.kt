package com.mine.mio.core.designsystem.theme.style.packs.neumorphism

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DrawerDefaults
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FabPosition
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer as M3ModalNavigationDrawer
import androidx.compose.material3.Scaffold as M3Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.TopAppBar as M3TopAppBar
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.contentColorFor
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.component.SwipeTabSync
import com.mine.mio.core.designsystem.component.SwipeableTabsContent
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioHomeNavCenterAction
import com.mine.mio.core.designsystem.theme.style.MioHomeNavTabItem
import com.mine.mio.core.designsystem.theme.style.MioPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.style.tweenSpec
import com.mine.mio.core.designsystem.theme.styleColors
import kotlinx.coroutines.channels.Channel
import kotlin.math.roundToInt

private const val NeuTabsPagerScrollMs = 320
private val NeuAlwaysCollapsed: () -> Float = { 1f }
private val NeuZeroCollapse: () -> Float = { 0f }

/**
 * 纯新拟态独立原生页面壳体渲染器（8 / 8 直实 [MioPageChromeRenderer]，零默认回落）：
 * 经典一体哑光母板顶栏、2dp 蚀刻底缝、内凹底部页签条与双影浮雕导航壳。
 */
@Immutable
object NeumorphismPageChromeRenderer : MioPageChromeRenderer {
    @Composable
    override fun SettingsPage(
        title: String,
        onBack: () -> Unit,
        bottomBar: (@Composable () -> Unit)?,
        topBarActions: @Composable RowScope.() -> Unit,
        contentScrollable: Boolean,
        collapsible: Boolean,
        content: @Composable ColumnScope.() -> Unit,
    ) {
        val density = LocalDensity.current
        val largeTitleHeight = neuSettingsLargeTitleHeight()
        val largeTitlePx = with(density) { largeTitleHeight.toPx() }.coerceAtLeast(1f)
        val extraPx = largeTitlePx.roundToInt()
        val scrollState = if (contentScrollable) rememberScrollState() else null
        val titleState = if (!contentScrollable && collapsible) rememberNeuCollapsibleTitleState(largeTitlePx) else null
        val collapseProgress: () -> Float = remember(scrollState, titleState, collapsible, largeTitlePx) {
            when {
                !collapsible -> NeuAlwaysCollapsed
                scrollState != null -> ({ (scrollState.value / largeTitlePx).coerceIn(0f, 1f) })
                titleState != null -> ({ titleState.collapseProgress })
                else -> NeuAlwaysCollapsed
            }
        }
        val pageBg = LocalSurfaceEngine.current.pageCanvasColor()
        Scaffold(
            containerColor = pageBg,
            topBar = { NeuSettingsTopBar(title, onBack, collapseProgress, topBarActions, collapsible) },
            bottomBar = bottomBar ?: {},
        ) { innerPadding ->
            CompositionLocalProvider(LocalSettingsTabsTopInset provides 0.dp) {
                when {
                    scrollState != null -> Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .consumeWindowInsets(innerPadding)
                            .imePadding()
                            .verticalScroll(scrollState)
                            .padding(
                                start = MaterialTheme.mioSpacing.pageSideInset,
                                end = MaterialTheme.mioSpacing.pageSideInset,
                                bottom = MaterialTheme.mioSpacing.pageBottomInset,
                            ),
                        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.l),
                    ) {
                        if (collapsible) {
                            NeuLargeTitleHeader(title, collapseProgress, largeTitleHeight, NeuLargeTitleScrollStartPad)
                        }
                        content()
                    }
                    titleState != null -> Box(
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
                                    start = MaterialTheme.mioSpacing.pageSideInset,
                                    end = MaterialTheme.mioSpacing.pageSideInset,
                                    bottom = MaterialTheme.mioSpacing.pageBottomInset,
                                ),
                            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.l),
                            content = content,
                        )
                        NeuLargeTitleHeader(
                            title = title,
                            collapseProgress = collapseProgress,
                            height = largeTitleHeight,
                            startPadding = NeuLargeTitleStartPad,
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .graphicsLayer { translationY = -titleState.scrollPx },
                        )
                    }
                    else -> Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .consumeWindowInsets(innerPadding)
                            .imePadding()
                            .padding(
                                start = MaterialTheme.mioSpacing.pageSideInset,
                                end = MaterialTheme.mioSpacing.pageSideInset,
                                bottom = MaterialTheme.mioSpacing.pageBottomInset,
                            ),
                        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.l),
                        content = content,
                    )
                }
            }
        }
    }

    @Composable
    override fun SettingsTabsPage(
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
        val largeTitleHeight = neuSettingsLargeTitleHeight()
        val largeTitlePx = with(density) { largeTitleHeight.toPx() }.coerceAtLeast(1f)
        val extraPx = largeTitlePx.roundToInt()
        val titleState = rememberNeuCollapsibleTitleState(largeTitlePx)
        val collapseProgress: () -> Float = remember(titleState) { { titleState.collapseProgress } }
        val keyboardVisible = WindowInsets.ime.getBottom(density) > 0
        val pagerState = tabs?.let { rememberPagerState(initialPage = selectedTab, pageCount = { it.size }) }
        val tabPosition = pagerState?.let { state ->
            remember(state) { derivedStateOf { state.currentPage + state.currentPageOffsetFraction } }
        }
        val sync = remember { SwipeTabSync() }
        var pageWidthPx by remember { mutableFloatStateOf(0f) }
        val dragCommands = remember { Channel<NeuTabsDragCommand>(Channel.UNLIMITED) }
        val motion = LocalMioStyleKit.current.tokens.motion
        val reducedMotion = LocalReducedMotion.current
        val instantCut by rememberUpdatedState(reducedMotion || motion.paradigm == MotionParadigm.Instant)
        val settleSpec by rememberUpdatedState(
            motion.tweenSpec<Float>(
                durationMillis = NeuTabsPagerScrollMs,
                easing = FastOutSlowInEasing,
                reducedMotion = reducedMotion,
            ),
        )
        LaunchedEffect(pagerState, dragCommands) {
            pagerState?.let { consumeNeuTabsDragCommands(it, dragCommands, { instantCut }, { settleSpec }) }
        }
        val dragEnabled = pagerState != null && !keyboardVisible
        val pageBg = LocalSurfaceEngine.current.pageCanvasColor()

        Scaffold(
            containerColor = pageBg,
            topBar = { NeuSettingsTopBar(title, onBack, collapseProgress, topBarActions, collapsible = true) },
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
                            },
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
                NeuLargeTitleHeader(
                    title = title,
                    collapseProgress = collapseProgress,
                    height = largeTitleHeight,
                    startPadding = NeuLargeTitleStartPad,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .graphicsLayer { translationY = -titleState.scrollPx },
                )
                tabs?.let { tabLabels ->
                    NeuTabsBottomBar(
                        tabs = tabLabels,
                        maxVisible = maxVisibleTabs,
                        selectedTab = selectedTab,
                        onTabSelect = onTabSelect,
                        leading = bottomBarLeading,
                        trailing = bottomBarTrailing,
                        position = tabPosition,
                        visible = !keyboardVisible,
                        onPositionDrag = if (dragEnabled) { deltaPages ->
                            if (pageWidthPx > 0f) dragCommands.trySend(NeuTabsDragCommand.Drag(deltaPages * pageWidthPx))
                        } else null,
                        onPositionDragEnd = if (dragEnabled) { targetPage ->
                            sync.onDragEnd()
                            val last = tabLabels.lastIndex.coerceAtLeast(0)
                            dragCommands.trySend(NeuTabsDragCommand.Settle(targetPage.coerceIn(0, last)))
                        } else null,
                    )
                }
            }
        }
    }

    @Composable
    override fun TopLevelPage(
        title: String,
        bottomOverlayInset: Dp,
        modifier: Modifier,
        topBarActions: @Composable RowScope.() -> Unit,
        contentScrollable: Boolean,
        collapsible: Boolean,
        applyHorizontalPadding: Boolean,
        content: @Composable ColumnScope.(topInset: Dp, bottomInset: Dp) -> Unit,
    ) {
        val totalBottomInset = bottomOverlayInset + MaterialTheme.mioSpacing.pageBottomInset
        val density = LocalDensity.current
        val largeTitleHeight = neuTopLevelLargeTitleHeight()
        val collapsePx = with(density) { largeTitleHeight.toPx() }.coerceAtLeast(1f)
        val extraPx = collapsePx.roundToInt()
        val scrollState = if (contentScrollable) rememberScrollState() else null
        val titleState = if (!contentScrollable && collapsible) rememberNeuCollapsibleTitleState(collapsePx) else null
        val collapseProgress: () -> Float = remember(scrollState, titleState, collapsible, collapsePx) {
            when {
                !collapsible -> NeuZeroCollapse
                scrollState != null -> ({ (scrollState.value / collapsePx).coerceIn(0f, 1f) })
                titleState != null -> ({ titleState.collapseProgress })
                else -> NeuZeroCollapse
            }
        }
        val sidePadding = if (applyHorizontalPadding) MaterialTheme.mioSpacing.pageSideInset else 0.dp

        Column(
            modifier = modifier
                .fillMaxSize()
                .then(if (titleState != null) Modifier.nestedScroll(titleState.nestedScrollConnection) else Modifier),
        ) {
            NeuTopLevelHeader(title, collapseProgress, collapsible, topBarActions)
            when {
                scrollState != null -> Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .imePadding()
                        .verticalScroll(scrollState)
                        .padding(
                            start = sidePadding,
                            end = sidePadding,
                            top = if (collapsible) 0.dp else MaterialTheme.mioSpacing.s,
                            bottom = totalBottomInset,
                        ),
                    verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.l),
                ) {
                    if (collapsible) {
                        NeuTopLevelLargeTitle(
                            title = title,
                            collapseProgress = collapseProgress,
                            height = largeTitleHeight,
                            modifier = if (applyHorizontalPadding) Modifier else Modifier.padding(horizontal = MaterialTheme.mioSpacing.pageSideInset),
                        )
                    }
                    content(0.dp, totalBottomInset)
                }
                titleState != null -> Box(
                    modifier = Modifier.weight(1f).fillMaxWidth().imePadding().clipToBounds(),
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
                            .padding(horizontal = sidePadding),
                    ) { content(MaterialTheme.mioSpacing.s, totalBottomInset) }
                    NeuTopLevelLargeTitle(
                        title = title,
                        collapseProgress = collapseProgress,
                        height = largeTitleHeight,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(horizontal = MaterialTheme.mioSpacing.pageSideInset)
                            .graphicsLayer { translationY = -titleState.scrollPx },
                    )
                }
                else -> Column(
                    modifier = Modifier.weight(1f).fillMaxWidth().imePadding().padding(horizontal = sidePadding),
                ) { content(MaterialTheme.mioSpacing.s, totalBottomInset) }
            }
        }
    }

    @Composable
    override fun HomeBottomBar(
        tabs: List<MioHomeNavTabItem>,
        selectedTabIndex: Int,
        centerAction: MioHomeNavCenterAction,
        pagerPosition: (() -> Float)?,
        glassBackdrop: Backdrop?,
        modifier: Modifier,
        defaultContent: @Composable () -> Unit,
    ) {
        Box(modifier = modifier) {
            defaultContent()
        }
    }

    @Composable
    override fun floatingNavChromeModifier(
        shape: Shape,
        glassBackdrop: Backdrop?,
    ): Modifier = Modifier.surface(LocalSurfaceEngine.current.surface(SurfaceSlot.BottomBar, null), shape)

    @Composable
    override fun Scaffold(
        modifier: Modifier,
        topBar: @Composable () -> Unit,
        bottomBar: @Composable () -> Unit,
        snackbarHost: @Composable () -> Unit,
        floatingActionButton: @Composable () -> Unit,
        floatingActionButtonPosition: FabPosition,
        containerColor: Color,
        contentColor: Color,
        contentWindowInsets: WindowInsets?,
        content: @Composable (PaddingValues) -> Unit,
    ) {
        val resolvedContainer = if (containerColor != Color.Unspecified) {
            containerColor
        } else {
            LocalSurfaceEngine.current.pageCanvasColor()
        }
        val resolvedContent = if (contentColor != Color.Unspecified) {
            contentColor
        } else {
            contentColorFor(resolvedContainer)
        }
        M3Scaffold(
            modifier = modifier,
            topBar = topBar,
            bottomBar = bottomBar,
            snackbarHost = snackbarHost,
            floatingActionButton = floatingActionButton,
            floatingActionButtonPosition = floatingActionButtonPosition,
            containerColor = resolvedContainer,
            contentColor = resolvedContent,
            contentWindowInsets = contentWindowInsets ?: ScaffoldDefaults.contentWindowInsets,
            content = content,
        )
    }

    @Composable
    override fun ModalNavigationDrawer(
        drawerContent: @Composable () -> Unit,
        modifier: Modifier,
        drawerState: DrawerState?,
        gesturesEnabled: Boolean,
        scrimColor: Color,
        content: @Composable () -> Unit,
    ) {
        M3ModalNavigationDrawer(
            drawerContent = drawerContent,
            modifier = modifier,
            drawerState = drawerState ?: rememberDrawerState(DrawerValue.Closed),
            gesturesEnabled = gesturesEnabled,
            scrimColor = if (scrimColor != Color.Unspecified) scrimColor else DrawerDefaults.scrimColor,
            content = content,
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun TopAppBar(
        title: @Composable () -> Unit,
        modifier: Modifier,
        navigationIcon: @Composable () -> Unit,
        actions: @Composable RowScope.() -> Unit,
        expandedHeight: Dp,
        windowInsets: WindowInsets?,
        colors: TopAppBarColors?,
        scrollBehavior: TopAppBarScrollBehavior?,
    ) {
        val pageBg = LocalSurfaceEngine.current.pageCanvasColor()
        val scheme = MaterialTheme.styleColors.colorScheme
        M3TopAppBar(
            title = title,
            modifier = modifier,
            navigationIcon = navigationIcon,
            actions = actions,
            expandedHeight = expandedHeight,
            windowInsets = windowInsets ?: TopAppBarDefaults.windowInsets,
            colors = colors ?: TopAppBarDefaults.topAppBarColors(
                containerColor = pageBg,
                scrolledContainerColor = pageBg,
                titleContentColor = scheme.onSurface,
                navigationIconContentColor = scheme.onSurface,
                actionIconContentColor = scheme.onSurfaceVariant,
            ),
            scrollBehavior = scrollBehavior,
        )
    }
}
