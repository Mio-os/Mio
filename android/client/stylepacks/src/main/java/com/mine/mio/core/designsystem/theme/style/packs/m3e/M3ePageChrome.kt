package com.mine.mio.core.designsystem.theme.style.packs.m3e

import com.mine.mio.core.designsystem.theme.styleColors
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.mine.mio.core.designsystem.R
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.component.SwipeTabSync
import com.mine.mio.core.designsystem.component.SwipeableTabsContent
import com.mine.mio.core.designsystem.component.floatingBarSurfaceStyle
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.ClassicPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.DelegatingPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioHomeNavCenterAction
import com.mine.mio.core.designsystem.theme.style.MioHomeNavTabItem
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.SurfaceFill
import com.mine.mio.core.designsystem.theme.style.mioTween
import com.mine.mio.core.designsystem.theme.style.surface

private val BackButtonStartPadding = 8.dp
private val BackButtonTouchSize = 44.dp
private val BackButtonIconSize = 20.dp
private val TabsToolbarBottomMargin = 16.dp
private val TabButtonMinHeight = 44.dp
private const val M3eTabsToolbarTransitionMillis = 200

object M3ePageChromeRenderer : DelegatingPageChromeRenderer(ClassicPageChromeRenderer) {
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
        val pageBg = LocalSurfaceEngine.current.pageCanvasColor()
        val scrollBehavior = if (collapsible) TopAppBarDefaults.exitUntilCollapsedScrollBehavior() else null
        Scaffold(
            modifier = scrollBehavior?.let { Modifier.nestedScroll(it.nestedScrollConnection) } ?: Modifier,
            containerColor = pageBg,
            topBar = { M3eTopBar(title, pageBg, collapsible, onBack, topBarActions, scrollBehavior) },
            bottomBar = bottomBar ?: {},
        ) { innerPadding ->
            CompositionLocalProvider(LocalSettingsTabsTopInset provides 0.dp) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .consumeWindowInsets(innerPadding)
                        .imePadding()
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
        val pageBg = LocalSurfaceEngine.current.pageCanvasColor()
        val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
        val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        val pagerState = tabs?.let { rememberPagerState(initialPage = selectedTab, pageCount = { it.size }) }
        val sync = remember { SwipeTabSync() }
        Scaffold(
            modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
            containerColor = pageBg,
            topBar = { M3eTopBar(title, pageBg, true, onBack, topBarActions, scrollBehavior) },
        ) { innerPadding ->
            Box(Modifier.fillMaxSize().padding(innerPadding).consumeWindowInsets(innerPadding).imePadding()) {
                CompositionLocalProvider(LocalSettingsTabsTopInset provides 0.dp) {
                    Column(Modifier.fillMaxSize()) {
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
                if (tabs != null) {
                    M3eTabsFloatingToolbar(
                        tabs = tabs,
                        selectedTab = selectedTab,
                        onTabSelect = onTabSelect,
                        visible = !keyboardVisible,
                        leading = bottomBarLeading,
                        trailing = bottomBarTrailing,
                        modifier = Modifier.align(Alignment.BottomCenter),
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
        val totalBottomInset = bottomOverlayInset + Dimens.pageBottomInset
        val pageBg = LocalSurfaceEngine.current.pageCanvasColor()
        val sidePadding = if (applyHorizontalPadding) Dimens.pageSideInset else 0.dp
        val scrollBehavior = if (collapsible) TopAppBarDefaults.exitUntilCollapsedScrollBehavior() else null
        Column(
            modifier
                .fillMaxSize()
                .then(scrollBehavior?.let { Modifier.nestedScroll(it.nestedScrollConnection) } ?: Modifier),
        ) {
            M3eTopBar(title, pageBg, collapsible, null, topBarActions, scrollBehavior)
            val bodyMod = Modifier.weight(1f).fillMaxWidth().imePadding()
            if (contentScrollable) {
                Column(
                    bodyMod
                        .verticalScroll(rememberScrollState())
                        .padding(
                            start = sidePadding,
                            end = sidePadding,
                            top = Dimens.spacingS,
                            bottom = totalBottomInset,
                        ),
                    verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
                ) { content(0.dp, totalBottomInset) }
            } else {
                Column(bodyMod.padding(horizontal = sidePadding)) { content(Dimens.spacingS, totalBottomInset) }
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
        M3eHomeBottomBar(
            tabs = tabs,
            selectedTabIndex = selectedTabIndex,
            centerAction = centerAction,
            pagerPosition = pagerPosition,
            modifier = modifier,
        )
    }

    @Composable
    override fun floatingNavChromeModifier(
        shape: Shape,
        glassBackdrop: Backdrop?,
    ): Modifier = Modifier.surface(floatingBarSurfaceStyle(LocalSurfaceEngine.current), shape)
}

@Composable
private fun M3eTopBar(
    title: String,
    pageBg: Color,
    large: Boolean,
    onBack: (() -> Unit)?,
    actions: @Composable RowScope.() -> Unit,
    scrollBehavior: TopAppBarScrollBehavior?,
) {
    val scheme = MaterialTheme.styleColors.colorScheme
    val titleSlot: @Composable () -> Unit = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    val navSlot: @Composable () -> Unit = { if (onBack != null) M3eBackButton(onBack) }
    val barColors = TopAppBarDefaults.topAppBarColors(
        containerColor = pageBg,
        scrolledContainerColor = scheme.surfaceContainer,
        titleContentColor = scheme.onSurface,
        navigationIconContentColor = scheme.onSurface,
        actionIconContentColor = scheme.onSurfaceVariant,
    )
    if (large) {
        LargeFlexibleTopAppBar(
            title = titleSlot,
            navigationIcon = navSlot,
            actions = actions,
            colors = barColors,
            scrollBehavior = scrollBehavior,
        )
    } else {
        TopAppBar(
            title = titleSlot,
            navigationIcon = navSlot,
            actions = actions,
            colors = barColors,
        )
    }
}

@Composable
private fun M3eTabsFloatingToolbar(
    tabs: List<String>,
    selectedTab: Int,
    onTabSelect: (Int) -> Unit,
    visible: Boolean,
    leading: (@Composable () -> Unit)?,
    trailing: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val instant = LocalReducedMotion.current ||
        LocalMioStyleKit.current.tokens.motion.paradigm == MotionParadigm.Instant
    AnimatedVisibility(
        visible = visible,
        enter = if (instant) {
            EnterTransition.None
        } else {
            expandVertically(mioTween(M3eTabsToolbarTransitionMillis)) + fadeIn(mioTween(M3eTabsToolbarTransitionMillis))
        },
        exit = if (instant) {
            ExitTransition.None
        } else {
            shrinkVertically(mioTween(M3eTabsToolbarTransitionMillis)) + fadeOut(mioTween(M3eTabsToolbarTransitionMillis))
        },
        modifier = modifier
            .navigationBarsPadding()
            .padding(horizontal = Dimens.pageSideInset, vertical = TabsToolbarBottomMargin),
    ) {
        val bottomBarSurface = LocalSurfaceEngine.current.surface(
            com.mine.mio.core.designsystem.theme.style.SurfaceSlot.BottomBar,
            null,
        )
        val toolbarBg = (bottomBarSurface.fill as? SurfaceFill.Solid)?.color
            ?: MaterialTheme.styleColors.colorScheme.surfaceContainerHigh
        HorizontalFloatingToolbar(
            expanded = true,
            colors = FloatingToolbarDefaults.standardFloatingToolbarColors(
                toolbarContainerColor = toolbarBg,
                toolbarContentColor = MaterialTheme.styleColors.colorScheme.onSurface,
            ),
            leadingContent = leading?.let { slot -> { slot() } },
            trailingContent = trailing?.let { slot -> { slot() } },
        ) {
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tabs.forEachIndexed { index, label ->
                    ToggleButton(
                        checked = index == selectedTab,
                        onCheckedChange = { onTabSelect(index) },
                        modifier = Modifier.heightIn(min = TabButtonMinHeight),
                        shapes = connectedButtonShapesFor(index, tabs.size),
                        colors = ToggleButtonDefaults.colors(
                            containerColor = Color.Transparent,
                            contentColor = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
                            checkedContainerColor = MaterialTheme.styleColors.colorScheme.secondaryContainer,
                            checkedContentColor = MaterialTheme.styleColors.colorScheme.onSecondaryContainer,
                        ),
                    ) { Text(label, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                }
            }
        }
    }
}

@Composable
private fun M3eBackButton(onBack: () -> Unit) {
    val isForeground = LocalNavForeground.current
    FilledTonalIconButton(
        onClick = { if (isForeground) onBack() },
        shapes = IconButtonDefaults.shapes(),
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = MaterialTheme.styleColors.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.styleColors.colorScheme.onSurface,
        ),
        modifier = Modifier.padding(start = BackButtonStartPadding).size(BackButtonTouchSize),
    ) {
        Icon(
            imageVector = LocalMioIconPack.current.resolve(MioIconKey.Back),
            contentDescription = stringResource(R.string.settings_back),
            modifier = Modifier.size(BackButtonIconSize),
        )
    }
}
