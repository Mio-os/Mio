package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.mine.mio.core.designsystem.component.DefaultVisibleTabs
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.component.SettingsCollapsibleBody
import com.mine.mio.core.designsystem.component.SettingsFloatingLargeTitle
import com.mine.mio.core.designsystem.component.SettingsFloatingScaffold
import com.mine.mio.core.designsystem.component.SimpleSettingsPage
import com.mine.mio.core.designsystem.component.SimpleSettingsTabsPage
import com.mine.mio.core.designsystem.component.SwipeTabSync
import com.mine.mio.core.designsystem.component.SwipeableTabsContent
import com.mine.mio.core.designsystem.component.TabsBottomBar
import com.mine.mio.core.designsystem.component.TabsDragCommand
import com.mine.mio.core.designsystem.component.TopLevelPage as ComponentTopLevelPage
import com.mine.mio.core.designsystem.component.consumeTabsDragCommands
import com.mine.mio.core.designsystem.component.settingsFloatingLargeTitleHeight
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import kotlinx.coroutines.channels.Channel

private val ScrollableLargeTitleExtraStart = 4.dp
private val AlwaysCollapsedProgress: () -> Float = { 1f }

@Immutable
data class MioHomeNavTabItem(
    val id: String,
    val iconKey: MioIconKey,
    val contentDescription: String,
    val testTag: String,
    val onClick: () -> Unit,
)

@Immutable
data class MioHomeNavCenterAction(
    val iconKey: MioIconKey,
    val contentDescription: String,
    val testTag: String,
    val onClick: () -> Unit,
)

/**
 * Page chrome rendering socket owned by `MioStyleKit`.
 * Delegates top-level / settings / tabbed scaffolds and home bottom bar rendering to the active kit.
 */
@Immutable
interface MioPageChromeRenderer {
    @Composable
    fun SettingsPage(
        title: String,
        onBack: () -> Unit,
        bottomBar: (@Composable () -> Unit)? = null,
        topBarActions: @Composable RowScope.() -> Unit = {},
        contentScrollable: Boolean = true,
        collapsible: Boolean = true,
        content: @Composable ColumnScope.() -> Unit,
    )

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
    )

    @Composable
    fun TopLevelPage(
        title: String,
        bottomOverlayInset: Dp = 0.dp,
        modifier: Modifier = Modifier,
        topBarActions: @Composable RowScope.() -> Unit = {},
        contentScrollable: Boolean = true,
        collapsible: Boolean = true,
        applyHorizontalPadding: Boolean = true,
        content: @Composable ColumnScope.(topInset: Dp, bottomInset: Dp) -> Unit,
    )

    @Composable
    fun HomeBottomBar(
        tabs: List<MioHomeNavTabItem>,
        selectedTabIndex: Int,
        centerAction: MioHomeNavCenterAction,
        pagerPosition: (() -> Float)? = null,
        glassBackdrop: Backdrop? = null,
        modifier: Modifier = Modifier,
        defaultContent: @Composable () -> Unit,
    ) {
        defaultContent()
    }
}

object ClassicPageChromeRenderer : MioPageChromeRenderer {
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
        SimpleSettingsPage(
            title = title,
            onBack = onBack,
            bottomBar = bottomBar,
            topBarActions = topBarActions,
            contentScrollable = contentScrollable,
            collapsible = collapsible,
            content = content,
        )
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
        SimpleSettingsTabsPage(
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
        // Temporary pass-through until SimpleTopLevelPage is made internal in TopLevelPage.kt (Task 3).
        ComponentTopLevelPage(
            title = title,
            bottomOverlayInset = bottomOverlayInset,
            modifier = modifier,
            topBarActions = topBarActions,
            contentScrollable = contentScrollable,
            collapsible = collapsible,
            applyHorizontalPadding = applyHorizontalPadding,
            content = content,
        )
    }
}

object FloatingPageChromeRenderer : MioPageChromeRenderer {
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
        SettingsFloatingScaffold(
            title = title,
            onBack = onBack,
            topBarActions = topBarActions,
            bottomBar = bottomBar,
        ) { topClearance, bottomInset, backdropMod ->
            if (contentScrollable) {
                val scrollState = rememberScrollState()
                val largeTitleHeight = settingsFloatingLargeTitleHeight()
                val largeTitlePx = with(LocalDensity.current) { largeTitleHeight.toPx() }.coerceAtLeast(1f)
                val collapseProgress: () -> Float = remember(scrollState, collapsible, largeTitlePx) {
                    { if (!collapsible) 1f else (scrollState.value / largeTitlePx).coerceIn(0f, 1f) }
                }
                Box(modifier = backdropMod.fillMaxSize().imePadding()) {
                    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                        val minScrollableHeight = if (collapsible) maxHeight + largeTitleHeight else maxHeight
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(scrollState)
                                .heightIn(min = minScrollableHeight)
                                .padding(
                                    start = Dimens.pageSideInset,
                                    end = Dimens.pageSideInset,
                                    top = topClearance,
                                    bottom = bottomInset,
                                ),
                            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
                        ) {
                            if (collapsible) {
                                SettingsFloatingLargeTitle(
                                    title = title,
                                    collapseProgress = collapseProgress,
                                    height = largeTitleHeight,
                                    startPadding = ScrollableLargeTitleExtraStart,
                                )
                            }
                            content()
                        }
                    }
                }
                collapseProgress
            } else if (!collapsible) {
                CompositionLocalProvider(LocalSettingsTabsTopInset provides topClearance) {
                    Column(
                        modifier = backdropMod
                            .fillMaxSize()
                            .imePadding()
                            .padding(
                                start = Dimens.pageSideInset,
                                end = Dimens.pageSideInset,
                                bottom = bottomInset,
                            ),
                        verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
                        content = content,
                    )
                }
                AlwaysCollapsedProgress
            } else {
                SettingsCollapsibleBody(title = title, topClearance = topClearance) {
                    Column(
                        modifier = backdropMod
                            .fillMaxSize()
                            .padding(
                                start = Dimens.pageSideInset,
                                end = Dimens.pageSideInset,
                                bottom = bottomInset,
                            ),
                        verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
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

        SettingsFloatingScaffold(
            title = title,
            onBack = onBack,
            topBarActions = topBarActions,
            overlay = { glassBackdrop ->
                if (tabs != null) {
                    val dragEnabled = pagerState != null && !keyboardVisible
                    TabsBottomBar(
                        tabs = tabs,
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
                            val last = tabs.lastIndex.coerceAtLeast(0)
                            dragCommands.trySend(TabsDragCommand.Settle(targetPage.coerceIn(0, last)))
                        } else null,
                        glassBackdrop = glassBackdrop,
                    )
                }
            },
        ) { topClearance, _, backdropMod ->
            SettingsCollapsibleBody(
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
        // Temporary pass-through until AdvancedTopLevelPage is made internal in TopLevelPage.kt (Task 3).
        ComponentTopLevelPage(
            title = title,
            bottomOverlayInset = bottomOverlayInset,
            modifier = modifier,
            topBarActions = topBarActions,
            contentScrollable = contentScrollable,
            collapsible = collapsible,
            applyHorizontalPadding = applyHorizontalPadding,
            content = content,
        )
    }
}
