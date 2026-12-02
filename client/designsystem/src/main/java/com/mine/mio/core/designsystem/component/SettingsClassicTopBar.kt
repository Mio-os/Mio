package com.mine.mio.core.designsystem.component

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
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarState
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.mine.mio.core.designsystem.R
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SchemeColorSlot
import com.mine.mio.core.designsystem.theme.style.solidColor
import com.mine.mio.core.designsystem.theme.style.solidStyle
import com.mine.mio.core.designsystem.theme.style.surface
import kotlinx.coroutines.channels.Channel

private val SettingsTopBarHeight = 56.dp
private val SettingsLargeTitleExtra = 44.dp

@Composable
internal fun rememberSettingsTopAppBarState(): TopAppBarState {
    val density = LocalDensity.current
    return rememberTopAppBarState(
        initialHeightOffsetLimit = -with(density) { SettingsLargeTitleExtra.toPx() },
    )
}

// 简洁版折叠顶栏：传统实色返回栏 + 大标题随上滑收进返回栏
@Composable
internal fun SettingsCollapsingTopBar(
    title: String,
    onBack: () -> Unit,
    topAppBarState: TopAppBarState,
    actions: @Composable RowScope.() -> Unit = {},
    collapsible: Boolean = true,
) {
    val collapsedFraction = if (collapsible) topAppBarState.collapsedFraction else 1f
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .surface(solidStyle(SchemeColorSlot.SurfaceContainer), RectangleShape)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(SettingsTopBarHeight),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = AppIcons.Back,
                    contentDescription = stringResource(R.string.settings_back),
                )
            }
            if (collapsible) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.alpha(collapsedFraction),
                )
            } else {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            actions()
        }
        if (collapsible) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(SettingsLargeTitleExtra * (1f - collapsedFraction)),
                contentAlignment = Alignment.BottomStart,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier
                        .padding(start = 20.dp, bottom = 6.dp)
                        .alpha(1f - collapsedFraction),
                )
            }
        }
    }
}

// 简洁版 SettingsPage：原版折叠顶栏 + Scaffold，LocalSettingsTabsTopInset 恒 0dp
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
    val topAppBarState = rememberSettingsTopAppBarState()
    val scrollBehavior = if (collapsible) {
        TopAppBarDefaults.exitUntilCollapsedScrollBehavior(topAppBarState)
    } else {
        TopAppBarDefaults.pinnedScrollBehavior(topAppBarState)
    }
    Scaffold(
        containerColor = solidColor(SchemeColorSlot.SurfaceContainer),
        topBar = {
            SettingsCollapsingTopBar(
                title = title,
                onBack = onBack,
                topAppBarState = topAppBarState,
                actions = topBarActions,
                collapsible = collapsible,
            )
        },
        bottomBar = bottomBar ?: {},
    ) { innerPadding ->
        CompositionLocalProvider(LocalSettingsTabsTopInset provides 0.dp) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
                    .imePadding()
                    .nestedScroll(scrollBehavior.nestedScrollConnection)
                    .then(if (contentScrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier)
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

// 简洁版 SettingsTabsPage：原版折叠顶栏 + 悬浮底部页签条，LocalSettingsTabsTopInset 恒 0dp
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
    val topAppBarState = rememberSettingsTopAppBarState()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(topAppBarState)
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val pagerState = tabs?.let { rememberPagerState(initialPage = selectedTab, pageCount = { it.size }) }
    val tabPosition = pagerState?.let { state ->
        remember(state) { derivedStateOf { state.currentPage + state.currentPageOffsetFraction } }
    }
    val sync = remember { SwipeTabSync() }
    var pageWidthPx by remember { mutableFloatStateOf(0f) }
    val dragCommands = remember { Channel<TabsDragCommand>(Channel.UNLIMITED) }
    LaunchedEffect(pagerState, dragCommands) {
        pagerState?.let { consumeTabsDragCommands(it, dragCommands) }
    }
    val dragEnabled = pagerState != null && !keyboardVisible
    val pageBg = solidColor(SchemeColorSlot.SurfaceContainer)
    val glassBackdrop = if (tabs != null && LocalSurfaceEngine.current.isGlass) {
        rememberLayerBackdrop {
            drawRect(pageBg)
            drawContent()
        }
    } else null

    Scaffold(
        containerColor = pageBg,
        topBar = {
            SettingsCollapsingTopBar(
                title = title,
                onBack = onBack,
                topAppBarState = topAppBarState,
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
                .nestedScroll(scrollBehavior.nestedScrollConnection),
        ) {
            CompositionLocalProvider(LocalSettingsTabsTopInset provides 0.dp) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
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
