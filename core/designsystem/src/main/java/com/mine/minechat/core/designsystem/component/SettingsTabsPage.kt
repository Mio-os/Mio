package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.solidColor
import com.mine.minechat.core.model.PageLayoutMode
import kotlinx.coroutines.channels.Channel

// 页签式设置/编辑页统一骨架：按 LocalPageLayoutMode 在简洁（折叠顶栏）与进阶（透明悬浮顶栏）间分流。
@Composable
fun SettingsTabsPage(
    title: String,
    onBack: () -> Unit,
    tabs: List<String>? = null,
    selectedTab: Int = 0,
    onTabSelect: (Int) -> Unit = {},
    topBarActions: @Composable RowScope.() -> Unit = {},
    bottomBarLeading: (@Composable () -> Unit)? = null,
    bottomBarTrailing: (@Composable () -> Unit)? = null,
    maxVisibleTabs: Int = DefaultVisibleTabs,
    contentSwipeEnabled: Boolean = true,
    content: @Composable ColumnScope.(Int) -> Unit,
) {
    if (LocalPageLayoutMode.current == PageLayoutMode.Simple) {
        SimpleSettingsTabsPage(
            title, onBack, tabs, selectedTab, onTabSelect, topBarActions,
            bottomBarLeading, bottomBarTrailing, maxVisibleTabs, contentSwipeEnabled, content,
        )
        return
    }
    val density = LocalDensity.current
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val topClearance = statusBarTop + SettingsFloatingTopBarHeight
    val headerTotalInset = topClearance + SettingsFloatingLargeTitleHeight
    val largeTitlePx = with(density) { SettingsFloatingLargeTitleHeight.toPx() }.coerceAtLeast(1f)
    val keyboardVisible = WindowInsets.ime.getBottom(density) > 0
    val pagerState = tabs?.let { rememberPagerState(initialPage = selectedTab, pageCount = { it.size }) }
    val activePage = pagerState?.currentPage ?: selectedTab
    val (titleScrollPx, nestedScrollConnection) = rememberRealScrollTitleTracker(
        activePageProvider = { activePage },
        largeTitlePx = largeTitlePx,
    )
    val titleCollapseProgress = (titleScrollPx / largeTitlePx).coerceIn(0f, 1f)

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
    val glassBackdrop = if (LocalSurfaceEngine.current.isGlass) {
        rememberLayerBackdrop {
            drawRect(pageBg)
            drawContent()
        }
    } else null

    Scaffold(
        containerColor = pageBg,
        contentWindowInsets = WindowInsets(0),
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .onSizeChanged { pageWidthPx = it.width.toFloat() }
                .nestedScroll(nestedScrollConnection),
        ) {
            CompositionLocalProvider(LocalSettingsTabsTopInset provides headerTotalInset) {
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
            if (titleCollapseProgress < 1f) {
                SettingsFloatingLargeTitle(
                    title = title,
                    collapseProgress = titleCollapseProgress,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(top = topClearance)
                        .graphicsLayer { translationY = -titleScrollPx },
                )
            }
            SettingsFloatingTopBar(
                title = title,
                onBack = onBack,
                collapseProgress = titleCollapseProgress,
                topBarActions = topBarActions,
                glassBackdrop = glassBackdrop,
                modifier = Modifier.align(Alignment.TopCenter),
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

@Preview(showBackground = true)
@Composable
private fun SettingsTabsPagePreview() {
    MineChatTheme {
        SettingsTabsPage(
            title = "条目详情",
            tabs = listOf("基础", "激活", "其他"),
            selectedTab = 0,
            onTabSelect = {},
            onBack = {},
        ) { _ ->
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(
                        start = Dimens.pageSideInset,
                        end = Dimens.pageSideInset,
                        top = LocalSettingsTabsTopInset.current,
                        bottom = Dimens.segmentTabClearance,
                    ),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
            ) {
                EditorTextField(label = "名称", value = "示例条目", onValueChange = {})
                EditorTextField(label = "内容", value = "多行文本", onValueChange = {}, minLines = 6)
            }
        }
    }
}
