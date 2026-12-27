package com.mine.mio.core.designsystem.theme.style.packs.m3e

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.mine.mio.core.designsystem.R
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.component.SwipeTabSync
import com.mine.mio.core.designsystem.component.SwipeableTabsContent
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.MioHomeNavCenterAction
import com.mine.mio.core.designsystem.theme.style.MioHomeNavTabItem
import com.mine.mio.core.designsystem.theme.style.MioPageChromeRenderer
import kotlin.math.abs
import kotlin.math.roundToInt

private val BackButtonStartPadding = 8.dp
private val BackButtonTouchSize = 44.dp
private val BackButtonIconSize = 20.dp
private val TabsToolbarBottomMargin = 16.dp
private val TabButtonMinHeight = 44.dp
private val HomeBarMarginH = 16.dp
private val HomeBarBottomMargin = 14.dp
private val HomeBarHeight = 64.dp
private val HomeBarInnerPadding = 8.dp
private val HomeBarShadowElevation = 8.dp
private val HomeBarIndicatorHeight = 44.dp
private val HomeBarIndicatorInsetH = 4.dp
private val HomeBarTabTouchHeight = 48.dp
private val HomeBarTabIconSize = 23.dp
private val HomeBarOrbSize = 48.dp
private val HomeBarOrbIconSize = 22.dp
private val HomeBarOrbRestCorner = 16.dp
private const val HomeBarTotalSlots = 5
private const val HomeBarCenterSlot = 2
private const val HomeBarPressScaleOrb = 0.90f
private const val HomeBarPressScaleTab = 0.92f

object M3ePageChromeRenderer : MioPageChromeRenderer {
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
        val pageBg = MaterialTheme.colorScheme.surfaceContainerLow
        val scrollBehavior = if (collapsible) TopAppBarDefaults.exitUntilCollapsedScrollBehavior() else null
        Scaffold(
            modifier = scrollBehavior?.let { Modifier.nestedScroll(it.nestedScrollConnection) } ?: Modifier,
            containerColor = pageBg,
            topBar = { M3eTopBar(title, pageBg, collapsible, onBack, topBarActions, scrollBehavior) },
            bottomBar = bottomBar ?: {},
        ) { innerPadding ->
            CompositionLocalProvider(LocalSettingsTabsTopInset provides 0.dp) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(innerPadding).consumeWindowInsets(innerPadding).imePadding()
                        .then(if (contentScrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                        .padding(start = Dimens.pageSideInset, end = Dimens.pageSideInset, bottom = Dimens.pageBottomInset),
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
        val pageBg = MaterialTheme.colorScheme.surfaceContainerLow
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
                        if (pagerState == null) content(selectedTab)
                        else SwipeableTabsContent(pagerState, tabs.orEmpty(), selectedTab, onTabSelect, sync, contentSwipeEnabled && !keyboardVisible, content)
                    }
                }
                if (tabs != null) {
                    M3eTabsFloatingToolbar(tabs, selectedTab, onTabSelect, !keyboardVisible, bottomBarLeading, bottomBarTrailing, Modifier.align(Alignment.BottomCenter))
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
        val pageBg = MaterialTheme.colorScheme.surfaceContainerLow
        val sidePadding = if (applyHorizontalPadding) Dimens.pageSideInset else 0.dp
        val scrollBehavior = if (collapsible) TopAppBarDefaults.exitUntilCollapsedScrollBehavior() else null
        Column(modifier.fillMaxSize().then(scrollBehavior?.let { Modifier.nestedScroll(it.nestedScrollConnection) } ?: Modifier)) {
            M3eTopBar(title, pageBg, true, null, topBarActions, scrollBehavior)
            val bodyMod = Modifier.weight(1f).fillMaxWidth().imePadding()
            if (contentScrollable) {
                Column(
                    bodyMod.verticalScroll(rememberScrollState()).padding(start = sidePadding, end = sidePadding, top = Dimens.spacingS, bottom = totalBottomInset),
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
        val animatedSlot by animateFloatAsState(tabIndexToSlot(selectedTabIndex).toFloat(), MaterialTheme.motionScheme.fastSpatialSpec(), label = "m3eHomeBarSlot")
        val displaySlot = pagerPosition?.let { pagePositionToM3eSlot(it()) } ?: animatedSlot
        Box(modifier.fillMaxWidth().navigationBarsPadding().padding(start = HomeBarMarginH, end = HomeBarMarginH, bottom = HomeBarBottomMargin)) {
            BoxWithConstraints(
                modifier = Modifier.fillMaxWidth().height(HomeBarHeight).shadow(HomeBarShadowElevation, CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape).padding(horizontal = HomeBarInnerPadding),
                contentAlignment = Alignment.CenterStart,
            ) {
                val slotWidth = maxWidth / HomeBarTotalSlots
                val indicatorWidth = (slotWidth - HomeBarIndicatorInsetH * 2).coerceAtLeast(HomeBarIndicatorHeight)
                val indicatorInset = (slotWidth - indicatorWidth) / 2f
                Box(
                    Modifier.offset { IntOffset((slotWidth.toPx() * displaySlot + indicatorInset.toPx()).roundToInt(), 0) }
                        .width(indicatorWidth).height(HomeBarIndicatorHeight).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
                )
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    tabs.take(2).forEachIndexed { idx, tab -> M3eHomeTabButton(tab, m3eSlotEmphasis(displaySlot, idx)) }
                    M3eHomeCenterOrb(centerAction)
                    tabs.drop(2).take(2).forEachIndexed { idx, tab -> M3eHomeTabButton(tab, m3eSlotEmphasis(displaySlot, idx + 3)) }
                }
            }
        }
    }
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
    val scheme = MaterialTheme.colorScheme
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
    AnimatedVisibility(
        visible = visible,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
        modifier = modifier.navigationBarsPadding().padding(horizontal = Dimens.pageSideInset, vertical = TabsToolbarBottomMargin),
    ) {
        HorizontalFloatingToolbar(
            expanded = true,
            colors = FloatingToolbarDefaults.standardFloatingToolbarColors(
                toolbarContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                toolbarContentColor = MaterialTheme.colorScheme.onSurface,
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
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                            checkedContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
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
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        modifier = Modifier.padding(start = BackButtonStartPadding).size(BackButtonTouchSize),
    ) {
        Icon(LocalMioIconPack.current.resolve(MioIconKey.Back), stringResource(R.string.settings_back), Modifier.size(BackButtonIconSize))
    }
}

@Composable
private fun RowScope.M3eHomeTabButton(tab: MioHomeNavTabItem, emphasis: Float) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) HomeBarPressScaleTab else 1f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "m3eTabScale")
    val tint = lerp(MaterialTheme.colorScheme.onSurfaceVariant, MaterialTheme.colorScheme.onSecondaryContainer, emphasis)
    Box(
        Modifier.weight(1f).height(HomeBarTabTouchHeight).testTag(tab.testTag)
            .graphicsLayer { scaleX = scale; scaleY = scale }.clip(CircleShape)
            .clickable(interactionSource = interaction, indication = null, role = Role.Tab, onClick = tab.onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(LocalMioIconPack.current.resolve(tab.iconKey), tab.contentDescription, Modifier.size(HomeBarTabIconSize), tint = tint)
    }
}

@Composable
private fun RowScope.M3eHomeCenterOrb(action: MioHomeNavCenterAction) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) HomeBarPressScaleOrb else 1f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "m3eOrbScale")
    val restShape = remember { RoundedCornerShape(HomeBarOrbRestCorner) }
    val pressedShape = MaterialShapes.Cookie6Sided.toShape()
    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(HomeBarOrbSize).testTag(action.testTag)
                .graphicsLayer { scaleX = scale; scaleY = scale }.clip(if (pressed) pressedShape else restShape)
                .background(MaterialTheme.colorScheme.primary)
                .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = action.onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(LocalMioIconPack.current.resolve(action.iconKey), action.contentDescription, Modifier.size(HomeBarOrbIconSize), tint = MaterialTheme.colorScheme.onPrimary)
        }
    }
}

private fun tabIndexToSlot(tabIndex: Int): Int = if (tabIndex <= 1) tabIndex.coerceAtLeast(0) else if (tabIndex == 2) 3 else 4

private fun pagePositionToM3eSlot(pos: Float): Float = pos.coerceIn(0f, 3f).let { c ->
    when {
        c <= 1f -> c
        c <= 2f -> 1f + (c - 1f) * 2f
        else -> 3f + (c - 2f)
    }
}

private fun m3eSlotEmphasis(displaySlot: Float, slotIndex: Int): Float =
    if (slotIndex == HomeBarCenterSlot) 0f else (1f - abs(displaySlot - slotIndex)).coerceIn(0f, 1f)
