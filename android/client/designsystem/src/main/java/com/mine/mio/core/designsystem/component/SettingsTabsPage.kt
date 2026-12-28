package com.mine.mio.core.designsystem.component

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import com.kyant.backdrop.Backdrop
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.tweenSpec
import kotlinx.coroutines.channels.Channel

// 页签式设置/编辑页统一骨架：委托当前骨相 LocalMioStyleKit.chromeRenderer 渲染。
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
    LocalMioStyleKit.current.chromeRenderer.SettingsTabsPage(
        title = title,
        onBack = onBack,
        tabs = tabs,
        selectedTab = selectedTab,
        onTabSelect = onTabSelect,
        topBarActions = topBarActions,
        bottomBarLeading = bottomBarLeading,
        bottomBarTrailing = bottomBarTrailing,
        maxVisibleTabs = maxVisibleTabs,
        contentSwipeEnabled = contentSwipeEnabled,
        content = content,
    )
}

@Composable
internal fun FloatingSettingsTabsPage(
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

    SettingsFloatingScaffold(
        title = title,
        onBack = onBack,
        topBarActions = topBarActions,
        overlay = { glassBackdrop ->
            if (tabs != null) {
                SettingsTabsBottomOverlay(
                    tabs = tabs, maxVisibleTabs = maxVisibleTabs, selectedTab = selectedTab,
                    onTabSelect = onTabSelect, leading = bottomBarLeading, trailing = bottomBarTrailing,
                    position = tabPosition, dragEnabled = pagerState != null && !keyboardVisible,
                    pageWidthPx = pageWidthPx, sync = sync, dragCommands = dragCommands,
                    glassBackdrop = glassBackdrop,
                )
            }
        },
    ) { topClearance, _, backdropMod ->
        SettingsTabsCollapsibleHost(
            title = title, topClearance = topClearance, backdropMod = backdropMod,
            pagerState = pagerState, tabs = tabs, selectedTab = selectedTab, onTabSelect = onTabSelect,
            sync = sync, userScrollEnabled = contentSwipeEnabled && !keyboardVisible,
            onWidthMeasured = { pageWidthPx = it }, content = content,
        )
    }
}

@Composable
private fun BoxScope.SettingsTabsBottomOverlay(
    tabs: List<String>,
    maxVisibleTabs: Int,
    selectedTab: Int,
    onTabSelect: (Int) -> Unit,
    leading: (@Composable () -> Unit)?,
    trailing: (@Composable () -> Unit)?,
    position: State<Float>?,
    dragEnabled: Boolean,
    pageWidthPx: Float,
    sync: SwipeTabSync,
    dragCommands: Channel<TabsDragCommand>,
    glassBackdrop: Backdrop?,
) {
    TabsBottomBar(
        tabs = tabs,
        maxVisible = maxVisibleTabs,
        selectedTab = selectedTab,
        onTabSelect = onTabSelect,
        leading = leading,
        trailing = trailing,
        position = position,
        onPositionDrag = if (dragEnabled) { deltaPages ->
            if (pageWidthPx > 0f) dragCommands.trySend(TabsDragCommand.Drag(deltaPages * pageWidthPx))
        } else null,
        onPositionDragEnd = if (dragEnabled) { targetPage ->
            sync.onDragEnd()
            val last = tabs.lastIndex.coerceAtLeast(0)
            dragCommands.trySend(TabsDragCommand.Settle(targetPage.coerceIn(0, last)))
        } else null,
        glassBackdrop = glassBackdrop,
    )
}

@Composable
private fun SettingsTabsCollapsibleHost(
    title: String,
    topClearance: androidx.compose.ui.unit.Dp,
    backdropMod: Modifier,
    pagerState: PagerState?,
    tabs: List<String>?,
    selectedTab: Int,
    onTabSelect: (Int) -> Unit,
    sync: SwipeTabSync,
    userScrollEnabled: Boolean,
    onWidthMeasured: (Float) -> Unit,
    content: @Composable ColumnScope.(Int) -> Unit,
): () -> Float = SettingsCollapsibleBody(
    title = title,
    topClearance = topClearance,
    modifier = Modifier.onSizeChanged { onWidthMeasured(it.width.toFloat()) },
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
                userScrollEnabled = userScrollEnabled,
                content = content,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsTabsPagePreview() {
    MioTheme {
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
