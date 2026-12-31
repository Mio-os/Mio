package com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist

import androidx.compose.animation.core.LinearEasing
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
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.component.SwipeTabSync
import com.mine.mio.core.designsystem.component.SwipeableTabsContent
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.style.tweenSpec
import com.mine.mio.core.designsystem.theme.styleColors
import kotlinx.coroutines.channels.Channel
import kotlin.math.roundToInt

private const val BrutalistTabsPagerScrollMs = 180
private val BrutalistAlwaysCollapsed: () -> Float = { 1f }
private val BrutalistZeroCollapse: () -> Float = { 0f }

@Composable
internal fun DevBrutalistSettingsPageImpl(
    title: String,
    onBack: () -> Unit,
    bottomBar: (@Composable () -> Unit)?,
    topBarActions: @Composable RowScope.() -> Unit,
    contentScrollable: Boolean,
    collapsible: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    val density = LocalDensity.current
    val largeTitleHeight = devBrutalistSettingsLargeTitleHeight()
    val largeTitlePx = with(density) { largeTitleHeight.toPx() }.coerceAtLeast(1f)
    val extraPx = largeTitlePx.roundToInt()
    val scrollState = if (contentScrollable) rememberScrollState() else null
    val titleState = if (!contentScrollable && collapsible) rememberDevBrutalistCollapsibleTitleState(largeTitlePx) else null
    val collapseProgress: () -> Float = remember(scrollState, titleState, collapsible, largeTitlePx) {
        when {
            !collapsible -> BrutalistAlwaysCollapsed
            scrollState != null -> ({ (scrollState.value / largeTitlePx).coerceIn(0f, 1f) })
            titleState != null -> ({ titleState.collapseProgress })
            else -> BrutalistAlwaysCollapsed
        }
    }
    val pageBg = LocalSurfaceEngine.current.pageCanvasColor()
    DevBrutalistScaffoldImpl(
        modifier = Modifier,
        topBar = { DevBrutalistSettingsTopBar(title, onBack, collapseProgress, topBarActions, collapsible) },
        bottomBar = bottomBar ?: {},
        snackbarHost = {},
        floatingActionButton = {},
        floatingActionButtonPosition = FabPosition.End,
        containerColor = pageBg,
        contentColor = Color.Unspecified,
        contentWindowInsets = null,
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
                        DevBrutalistLargeTitleHeader(title, collapseProgress, largeTitleHeight, BrutalistLargeTitleScrollStartPad)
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
                    DevBrutalistLargeTitleHeader(
                        title = title,
                        collapseProgress = collapseProgress,
                        height = largeTitleHeight,
                        startPadding = BrutalistLargeTitleStartPad,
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
internal fun DevBrutalistSettingsTabsPageImpl(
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
    val largeTitleHeight = devBrutalistSettingsLargeTitleHeight()
    val largeTitlePx = with(density) { largeTitleHeight.toPx() }.coerceAtLeast(1f)
    val extraPx = largeTitlePx.roundToInt()
    val titleState = rememberDevBrutalistCollapsibleTitleState(largeTitlePx)
    val collapseProgress: () -> Float = remember(titleState) { { titleState.collapseProgress } }
    val keyboardVisible = WindowInsets.ime.getBottom(density) > 0
    val pagerState = tabs?.let { rememberPagerState(initialPage = selectedTab, pageCount = { it.size }) }
    val tabPosition = pagerState?.let { state ->
        remember(state) { derivedStateOf { state.currentPage + state.currentPageOffsetFraction } }
    }
    val sync = remember { SwipeTabSync() }
    var pageWidthPx by remember { mutableFloatStateOf(0f) }
    val dragCommands = remember { Channel<DevBrutalistTabsDragCommand>(Channel.UNLIMITED) }
    val motion = LocalMioStyleKit.current.tokens.motion
    val reducedMotion = LocalReducedMotion.current
    val instantCut by rememberUpdatedState(reducedMotion || motion.paradigm == MotionParadigm.Instant)
    val settleSpec by rememberUpdatedState(
        motion.tweenSpec<Float>(
            durationMillis = BrutalistTabsPagerScrollMs,
            easing = LinearEasing,
            reducedMotion = reducedMotion,
        ),
    )
    LaunchedEffect(pagerState, dragCommands) {
        pagerState?.let { consumeDevBrutalistTabsDragCommands(it, dragCommands, { instantCut }, { settleSpec }) }
    }
    val dragEnabled = pagerState != null && !keyboardVisible
    val pageBg = LocalSurfaceEngine.current.pageCanvasColor()

    DevBrutalistScaffoldImpl(
        modifier = Modifier,
        topBar = { DevBrutalistSettingsTopBar(title, onBack, collapseProgress, topBarActions, collapsible = true) },
        bottomBar = {},
        snackbarHost = {},
        floatingActionButton = {},
        floatingActionButtonPosition = FabPosition.End,
        containerColor = pageBg,
        contentColor = Color.Unspecified,
        contentWindowInsets = null,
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
            DevBrutalistLargeTitleHeader(
                title = title,
                collapseProgress = collapseProgress,
                height = largeTitleHeight,
                startPadding = BrutalistLargeTitleStartPad,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .graphicsLayer { translationY = -titleState.scrollPx },
            )
            tabs?.let { tabLabels ->
                DevBrutalistTabsBottomBar(
                    tabs = tabLabels,
                    maxVisible = maxVisibleTabs,
                    selectedTab = selectedTab,
                    onTabSelect = onTabSelect,
                    leading = bottomBarLeading,
                    trailing = bottomBarTrailing,
                    position = tabPosition,
                    visible = !keyboardVisible,
                    onPositionDrag = if (dragEnabled) { deltaPages ->
                        if (pageWidthPx > 0f) dragCommands.trySend(DevBrutalistTabsDragCommand.Drag(deltaPages * pageWidthPx))
                    } else null,
                    onPositionDragEnd = if (dragEnabled) { targetPage ->
                        sync.onDragEnd()
                        val last = tabLabels.lastIndex.coerceAtLeast(0)
                        dragCommands.trySend(DevBrutalistTabsDragCommand.Settle(targetPage.coerceIn(0, last)))
                    } else null,
                )
            }
        }
    }
}

@Composable
internal fun DevBrutalistTopLevelPageImpl(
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
    val largeTitleHeight = devBrutalistTopLevelLargeTitleHeight()
    val collapsePx = with(density) { largeTitleHeight.toPx() }.coerceAtLeast(1f)
    val extraPx = collapsePx.roundToInt()
    val scrollState = if (contentScrollable) rememberScrollState() else null
    val titleState = if (!contentScrollable && collapsible) rememberDevBrutalistCollapsibleTitleState(collapsePx) else null
    val collapseProgress: () -> Float = remember(scrollState, titleState, collapsible, collapsePx) {
        when {
            !collapsible -> BrutalistZeroCollapse
            scrollState != null -> ({ (scrollState.value / collapsePx).coerceIn(0f, 1f) })
            titleState != null -> ({ titleState.collapseProgress })
            else -> BrutalistZeroCollapse
        }
    }
    val sidePadding = if (applyHorizontalPadding) MaterialTheme.mioSpacing.pageSideInset else 0.dp

    Column(
        modifier = modifier
            .fillMaxSize()
            .then(if (titleState != null) Modifier.nestedScroll(titleState.nestedScrollConnection) else Modifier),
    ) {
        DevBrutalistTopLevelHeader(title, collapseProgress, collapsible, topBarActions)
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
                    DevBrutalistTopLevelLargeTitle(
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
                DevBrutalistTopLevelLargeTitle(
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
internal fun devBrutalistFloatingNavChromeModifier(@Suppress("UNUSED_PARAMETER") shape: Shape): Modifier =
    Modifier.surface(LocalSurfaceEngine.current.surface(SurfaceSlot.BottomBar, null), RectangleShape, hazeState = null)

@Composable
internal fun DevBrutalistScaffoldImpl(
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
internal fun DevBrutalistModalNavigationDrawerImpl(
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
internal fun DevBrutalistTopAppBarImpl(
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
            actionIconContentColor = scheme.onSurface,
        ),
        scrollBehavior = scrollBehavior,
    )
}
