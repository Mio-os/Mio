package com.mine.mio.core.designsystem.theme.style.packs.liquidglass

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.kyant.backdrop.backdrops.layerBackdrop
import com.mine.mio.core.designsystem.component.SwipeTabSync
import com.mine.mio.core.designsystem.component.SwipeableTabsContent
import com.mine.mio.core.designsystem.component.rememberNavGlassBackdrop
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
import kotlinx.coroutines.channels.Channel
import kotlin.math.roundToInt

private val LgFloatingBarMaxElevation = 6.dp
private const val LgTabPagerScrollMillis = 320
private val LgZeroCollapseProgress: () -> Float = { 0f }

/**
 * 液态玻璃独立原生页面壳体渲染器（8 / 8 直实 [MioPageChromeRenderer]，零默认/委派回落）：
 * - 顶层页 / 设置页 / 页签页自持水晶实时折射采样底座与可折叠大标题悬浮胶囊；
 * - 悬浮顶/底胶囊通过 [floatingNavChromeModifier] 在 `navUsesGlass` 开启时挂接液态玻璃折射底座，禁玻璃时内联退回不透明表面；
 * - 主页底栏在 `glassBackdrop != null && navUsesChromaticLens` 时渲染 4 层水晶色散透镜底栏 [LiquidGlassHomeBottomBar]。
 */
object LiquidGlassPageChromeRenderer : MioPageChromeRenderer {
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
        LiquidGlassSettingsFloatingScaffold(
            title = title,
            onBack = onBack,
            topBarActions = topBarActions,
            bottomBar = bottomBar,
        ) { topClearance, bottomInset, backdropMod ->
            if (contentScrollable) {
                LiquidGlassScrollableSettingsBody(
                    title = title,
                    collapsible = collapsible,
                    topClearance = topClearance,
                    bottomInset = bottomInset,
                    modifier = backdropMod,
                    content = content,
                )
            } else {
                LiquidGlassBoundedSettingsBody(
                    title = title,
                    collapsible = collapsible,
                    topClearance = topClearance,
                    bottomInset = bottomInset,
                    modifier = backdropMod,
                    content = content,
                )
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
        val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        val pagerState = tabs?.let { rememberPagerState(initialPage = selectedTab, pageCount = { it.size }) }
        val tabPosition = pagerState?.let { state ->
            remember(state) { derivedStateOf { state.currentPage + state.currentPageOffsetFraction } }
        }
        val sync = remember { SwipeTabSync() }
        var pageWidthPx by remember { mutableFloatStateOf(0f) }
        val dragCommands = remember { Channel<LiquidGlassTabsDragCommand>(Channel.UNLIMITED) }
        val motion = LocalMioStyleKit.current.tokens.motion
        val reducedMotion = LocalReducedMotion.current
        val instantCut by rememberUpdatedState(reducedMotion || motion.paradigm == MotionParadigm.Instant)
        val settleSpec by rememberUpdatedState(
            motion.tweenSpec<Float>(
                durationMillis = LgTabPagerScrollMillis,
                easing = FastOutSlowInEasing,
                reducedMotion = reducedMotion,
            ),
        )
        LaunchedEffect(pagerState, dragCommands) {
            pagerState?.let {
                consumeLiquidGlassTabsDragCommands(
                    pagerState = it,
                    commands = dragCommands,
                    instantCut = { instantCut },
                    settleSpec = { settleSpec },
                )
            }
        }

        LiquidGlassSettingsFloatingScaffold(
            title = title,
            onBack = onBack,
            topBarActions = topBarActions,
            overlay = { glassBackdrop ->
                if (tabs != null) {
                    LiquidGlassTabsBottomBar(
                        tabs = tabs,
                        maxVisible = maxVisibleTabs,
                        selectedTab = selectedTab,
                        onTabSelect = onTabSelect,
                        leading = bottomBarLeading,
                        trailing = bottomBarTrailing,
                        position = tabPosition,
                        onPositionDrag = if (pagerState != null && !keyboardVisible) { deltaPages ->
                            if (pageWidthPx > 0f) {
                                dragCommands.trySend(LiquidGlassTabsDragCommand.Drag(deltaPages * pageWidthPx))
                            }
                        } else {
                            null
                        },
                        onPositionDragEnd = if (pagerState != null && !keyboardVisible) { targetPage ->
                            sync.onDragEnd()
                            val last = tabs.lastIndex.coerceAtLeast(0)
                            dragCommands.trySend(LiquidGlassTabsDragCommand.Settle(targetPage.coerceIn(0, last)))
                        } else {
                            null
                        },
                        glassBackdrop = glassBackdrop,
                    )
                }
            },
        ) { topClearance, _, backdropMod ->
            LiquidGlassSettingsCollapsibleBody(
                title = title,
                topClearance = topClearance,
                modifier = Modifier.onSizeChanged { pageWidthPx = it.width.toFloat() },
            ) {
                Column(modifier = Modifier.fillMaxSize().then(backdropMod)) {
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
        val density = LocalDensity.current
        val pageBg = LocalSurfaceEngine.current.pageCanvasColor()
        val glassBackdrop = rememberNavGlassBackdrop(pageBg)
        val totalBottomInset = bottomOverlayInset + MaterialTheme.mioSpacing.pageBottomInset
        val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val largeTitleHeight = liquidGlassTopLevelLargeTitleHeight()
        val collapsePx = with(density) { largeTitleHeight.toPx() }.coerceAtLeast(1f)
        val extraPx = collapsePx.roundToInt()
        val sidePadding = if (applyHorizontalPadding) MaterialTheme.mioSpacing.pageSideInset else 0.dp
        val floatingClearance = statusBarTop + LiquidGlassTopLevelFloatingBarHeight

        val scrollState = if (contentScrollable) rememberScrollState() else null
        val titleState = if (!contentScrollable && collapsible) rememberLiquidGlassCollapsibleTitleState(collapsePx) else null
        val collapseProgress: () -> Float = remember(scrollState, titleState, collapsible, collapsePx) {
            when {
                !collapsible -> LgZeroCollapseProgress
                scrollState != null -> ({ (scrollState.value / collapsePx).coerceIn(0f, 1f) })
                titleState != null -> ({ titleState.collapseProgress })
                else -> LgZeroCollapseProgress
            }
        }
        val contentBackdropMod = if (glassBackdrop != null) Modifier.layerBackdrop(glassBackdrop) else Modifier

        Box(
            modifier = modifier
                .fillMaxSize()
                .then(if (titleState != null) Modifier.nestedScroll(titleState.nestedScrollConnection) else Modifier),
        ) {
            Box(modifier = Modifier.fillMaxSize().then(contentBackdropMod)) {
                if (scrollState != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .imePadding()
                            .verticalScroll(scrollState)
                            .padding(
                                start = sidePadding,
                                end = sidePadding,
                                top = statusBarTop + LiquidGlassTopLevelFloatingBarTopSpacing,
                                bottom = totalBottomInset,
                            ),
                        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.l),
                    ) {
                        LiquidGlassTopLevelLargeTitleHeader(
                            title = title,
                            collapseProgress = collapseProgress,
                            height = largeTitleHeight,
                        )
                        content(0.dp, totalBottomInset)
                    }
                } else if (collapsible && titleState != null) {
                    val fixedTopInset = floatingClearance + largeTitleHeight
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .imePadding()
                            .layout { measurable, constraints ->
                                val childConstraints = if (constraints.hasBoundedHeight) {
                                    val h = constraints.maxHeight + extraPx
                                    constraints.copy(minHeight = h, maxHeight = h)
                                } else {
                                    constraints
                                }
                                val placeable = measurable.measure(childConstraints)
                                layout(constraints.maxWidth, constraints.maxHeight) {
                                    placeable.placeRelative(0, -titleState.scrollPx.roundToInt())
                                }
                            }
                            .padding(horizontal = sidePadding),
                    ) {
                        content(fixedTopInset, totalBottomInset)
                    }
                    LiquidGlassTopLevelLargeTitleHeader(
                        title = title,
                        collapseProgress = collapseProgress,
                        height = largeTitleHeight,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(
                                start = MaterialTheme.mioSpacing.pageSideInset,
                                end = MaterialTheme.mioSpacing.pageSideInset,
                                top = statusBarTop + LiquidGlassTopLevelFloatingBarTopSpacing,
                            )
                            .graphicsLayer { translationY = -titleState.scrollPx },
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .imePadding()
                            .padding(
                                start = sidePadding,
                                end = sidePadding,
                                top = statusBarTop + LiquidGlassTopLevelFloatingBarTopSpacing,
                            ),
                    ) {
                        LiquidGlassTopLevelLargeTitleHeader(
                            title = title,
                            collapseProgress = LgZeroCollapseProgress,
                            height = largeTitleHeight,
                        )
                        content(MaterialTheme.mioSpacing.s, totalBottomInset)
                    }
                }
            }

            LiquidGlassTopLevelFloatingOverlayBar(
                title = title,
                collapseProgress = collapseProgress,
                topBarActions = topBarActions,
                glassBackdrop = glassBackdrop,
                modifier = Modifier.align(Alignment.TopCenter),
            )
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
        if (glassBackdrop != null && LocalSurfaceEngine.current.navUsesChromaticLens) {
            LiquidGlassHomeBottomBar(
                tabs = tabs,
                selectedTabIndex = selectedTabIndex,
                centerAction = centerAction,
                pagerPosition = pagerPosition,
                glassBackdrop = glassBackdrop,
                modifier = modifier,
            )
        } else {
            Box(modifier = modifier) {
                defaultContent()
            }
        }
    }

    @Composable
    override fun floatingNavChromeModifier(
        shape: Shape,
        glassBackdrop: Backdrop?,
    ): Modifier {
        val engine = LocalSurfaceEngine.current
        return if (engine.navUsesGlass) {
            Modifier.liquidGlassNavBar(backdrop = glassBackdrop, shape = shape)
        } else {
            val raw = engine.surface(SurfaceSlot.BottomBar, null)
            val style = if (raw.elevation > 0.dp) {
                raw.copy(elevation = minOf(raw.elevation, LgFloatingBarMaxElevation))
            } else {
                raw
            }
            Modifier.surface(style, shape)
        }
    }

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
        M3TopAppBar(
            title = title,
            modifier = modifier,
            navigationIcon = navigationIcon,
            actions = actions,
            expandedHeight = expandedHeight,
            windowInsets = windowInsets ?: TopAppBarDefaults.windowInsets,
            colors = colors ?: TopAppBarDefaults.topAppBarColors(),
            scrollBehavior = scrollBehavior,
        )
    }
}
