package com.mine.mio.core.designsystem.theme.style.packs.debug

import com.mine.mio.core.designsystem.theme.styleColors
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DrawerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FabPosition
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.motion.mioPressFeedback
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioChatStageRenderer
import com.mine.mio.core.designsystem.theme.style.MioHomeNavCenterAction
import com.mine.mio.core.designsystem.theme.style.MioHomeNavTabItem
import com.mine.mio.core.designsystem.theme.style.MioPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.SurfaceFill
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceStroke
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist.DevBrutalistModalNavigationDrawerImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist.DevBrutalistScaffoldImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist.DevBrutalistSettingsPageImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist.DevBrutalistSettingsTabsPageImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist.DevBrutalistTopAppBarImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist.DevBrutalistTopLevelPageImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist.devBrutalistFloatingNavChromeModifier
import com.mine.mio.core.designsystem.theme.style.surface
import dev.chrisbanes.haze.HazeState

private val BrutalistTopBarControlHeight = 52.dp
private val BrutalistBarSidePad = 12.dp
private val BrutalistBarTopPad = 6.dp
private val BrutalistTopBarShadowClearance = 8.dp
private val BrutalistTopBarTotalHeight = BrutalistTopBarControlHeight + BrutalistBarTopPad + BrutalistTopBarShadowClearance
private val BrutalistMessagePadH = 12.dp
private val BrutalistMessagePadV = 8.dp
private val BrutalistUserStripeWidth = 4.dp
private val BrutalistComposerPad = 10.dp
private val BrutalistPillMinHeight = 32.dp
private val BrutalistPillPadH = 10.dp
private val BrutalistPillPadV = 6.dp
private val BrutalistPillIconSize = 14.dp
private val BrutalistStatusSquareSize = 6.dp
private val BrutalistHomeBarMarginH = 12.dp
private val BrutalistHomeBarMarginBottom = 10.dp
private val BrutalistHomeBarHeight = 58.dp
private val BrutalistHomeIconSize = 22.dp
private val BrutalistCenterBtnSize = 44.dp
private const val BrutalistDrawerWidthFraction = 0.82f
private const val ExpandedChevronRotationDeg = 90f

@Immutable
internal object DevBrutalistChatStageRenderer : MioChatStageRenderer {
    override val topBarHeight: Dp = BrutalistTopBarTotalHeight

    @Composable
    override fun TopBar(
        topInsetHeight: Dp,
        hazeState: HazeState?,
        modifier: Modifier,
        leadingSlot: @Composable RowScope.() -> Unit,
        titleSlot: @Composable RowScope.() -> Unit,
        trailingSlot: @Composable RowScope.() -> Unit,
    ) {
        val barStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, null)
        Row(
            modifier = modifier
                .fillMaxWidth()
                .padding(
                    start = BrutalistBarSidePad,
                    end = BrutalistBarSidePad,
                    top = topInsetHeight + BrutalistBarTopPad,
                )
                .height(BrutalistTopBarControlHeight)
                .surface(barStyle, RectangleShape, hazeState = null)
                .padding(horizontal = MaterialTheme.mioSpacing.s),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, content = leadingSlot)
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
                content = titleSlot,
            )
            Row(verticalAlignment = Alignment.CenterVertically, content = trailingSlot)
        }
    }

    @Composable
    override fun MessageFrame(
        isUser: Boolean,
        openTop: Boolean,
        openBottom: Boolean,
        isSliced: Boolean,
        surfaceVisible: Boolean,
        hazeState: HazeState?,
        shape: Shape,
        modifier: Modifier,
        content: @Composable () -> Unit,
    ) {
        val engine = LocalSurfaceEngine.current
        val borderWidth = currentBrutalistBorderWidth()
        val borderColor = engine.dividerColor()
        val stripeColor = if (isUser) BrutalistYellow else borderColor
        val frameStyle = SurfaceStyle(
            fill = SurfaceFill.Solid(MaterialTheme.styleColors.colorScheme.surface),
            stroke = SurfaceStroke(borderWidth, borderColor),
        )
        val frameModifier = if (isSliced) modifier.fillMaxWidth() else modifier
        Box(
            modifier = frameModifier
                .surface(
                    style = frameStyle,
                    shape = RectangleShape,
                    hazeState = null,
                    openTop = openTop,
                    openBottom = openBottom,
                )
                .drawWithContent {
                    drawContent()
                    val borderPx = borderWidth.toPx()
                    val stripePx = BrutalistUserStripeWidth.toPx()
                    drawRect(
                        color = stripeColor,
                        topLeft = Offset(borderPx, 0f),
                        size = Size(stripePx, size.height),
                    )
                }
                .padding(
                    start = borderWidth + BrutalistUserStripeWidth + BrutalistMessagePadH,
                    end = BrutalistMessagePadH,
                    top = if (openTop) 0.dp else BrutalistMessagePadV,
                    bottom = if (openBottom) 0.dp else BrutalistMessagePadV,
                ),
        ) {
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.styleColors.colorScheme.onSurface) {
                content()
            }
        }
    }

    @Composable
    override fun ComposerChrome(
        hazeState: HazeState?,
        hasFocusedInput: Boolean,
        imeProgress: Float,
        modifier: Modifier,
        attachmentsSlot: @Composable () -> Unit,
        inputSlot: @Composable () -> Unit,
        bottomRowSlot: @Composable () -> Unit,
    ) {
        val style = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, null)
        Column(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = BrutalistBarSidePad, vertical = BrutalistBarTopPad)
                .surface(style, RectangleShape, hazeState = null)
                .padding(BrutalistComposerPad),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
        ) {
            attachmentsSlot()
            inputSlot()
            bottomRowSlot()
        }
    }

    @Composable
    override fun DrawerChrome(
        modifier: Modifier,
        roundedEnd: Boolean,
        content: @Composable ColumnScope.() -> Unit,
    ) {
        val style = LocalSurfaceEngine.current.surface(SurfaceSlot.DialogSurface, null)
        Surface(
            modifier = modifier
                .fillMaxWidth(BrutalistDrawerWidthFraction)
                .fillMaxHeight()
                .surface(style, RectangleShape, hazeState = null),
            shape = RectangleShape,
            color = Color.Transparent,
            contentColor = MaterialTheme.styleColors.colorScheme.onSurface,
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                content = content,
            )
        }
    }

    @Composable
    override fun TurnProcessPill(
        label: String,
        running: Boolean,
        expanded: Boolean,
        onClick: () -> Unit,
        modifier: Modifier,
        failed: Boolean,
        hazeState: HazeState?,
        leadingIcon: ImageVector?,
    ) {
        val interaction = remember { MutableInteractionSource() }
        val baseStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Pill, null)
        val style = when {
            failed -> baseStyle.copy(fill = SurfaceFill.Solid(BrutalistFailedBg))
            expanded -> baseStyle.copy(fill = SurfaceFill.Solid(MaterialTheme.styleColors.colorScheme.inverseSurface))
            else -> baseStyle
        }
        val fg = when {
            failed -> Color.White
            expanded -> MaterialTheme.styleColors.colorScheme.inverseOnSurface
            else -> LocalSurfaceEngine.current.selectedCardContentColor()
        }
        Row(
            modifier = modifier
                .heightIn(min = BrutalistPillMinHeight)
                .mioPressFeedback(interaction)
                .surface(style, RectangleShape, hazeState = null)
                .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
                .padding(horizontal = BrutalistPillPadH, vertical = BrutalistPillPadV),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (running) {
                Box(modifier = Modifier.size(BrutalistStatusSquareSize).background(fg, RectangleShape))
            }
            val resolvedIcon = leadingIcon ?: if (failed) LocalMioIconPack.current.resolve(MioIconKey.Warning) else null
            if (resolvedIcon != null) {
                Icon(resolvedIcon, contentDescription = null, tint = fg, modifier = Modifier.size(BrutalistPillIconSize))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                imageVector = LocalMioIconPack.current.resolve(MioIconKey.ChevronRight),
                contentDescription = null,
                tint = fg,
                modifier = Modifier
                    .size(BrutalistPillIconSize)
                    .graphicsLayer { rotationZ = if (expanded) ExpandedChevronRotationDeg else 0f },
            )
        }
    }
}

@Immutable
internal object DevBrutalistPageChromeRenderer : MioPageChromeRenderer {
    @Composable
    override fun SettingsPage(
        title: String, onBack: () -> Unit, bottomBar: (@Composable () -> Unit)?,
        topBarActions: @Composable RowScope.() -> Unit, contentScrollable: Boolean, collapsible: Boolean,
        content: @Composable ColumnScope.() -> Unit,
    ) = DevBrutalistSettingsPageImpl(title, onBack, bottomBar, topBarActions, contentScrollable, collapsible, content)

    @Composable
    override fun SettingsTabsPage(
        title: String, onBack: () -> Unit, tabs: List<String>?, selectedTab: Int, onTabSelect: (Int) -> Unit,
        topBarActions: @Composable RowScope.() -> Unit, bottomBarLeading: (@Composable () -> Unit)?,
        bottomBarTrailing: (@Composable () -> Unit)?, maxVisibleTabs: Int, contentSwipeEnabled: Boolean,
        content: @Composable ColumnScope.(Int) -> Unit,
    ) = DevBrutalistSettingsTabsPageImpl(
        title, onBack, tabs, selectedTab, onTabSelect, topBarActions,
        bottomBarLeading, bottomBarTrailing, maxVisibleTabs, contentSwipeEnabled, content,
    )

    @Composable
    override fun TopLevelPage(
        title: String, bottomOverlayInset: Dp, modifier: Modifier, topBarActions: @Composable RowScope.() -> Unit,
        contentScrollable: Boolean, collapsible: Boolean, applyHorizontalPadding: Boolean,
        content: @Composable ColumnScope.(topInset: Dp, bottomInset: Dp) -> Unit,
    ) = DevBrutalistTopLevelPageImpl(
        title, bottomOverlayInset, modifier, topBarActions, contentScrollable, collapsible, applyHorizontalPadding, content,
    )

    @Composable
    override fun floatingNavChromeModifier(shape: Shape, glassBackdrop: Backdrop?): Modifier =
        devBrutalistFloatingNavChromeModifier(shape)

    @Composable
    override fun Scaffold(
        modifier: Modifier, topBar: @Composable () -> Unit, bottomBar: @Composable () -> Unit,
        snackbarHost: @Composable () -> Unit, floatingActionButton: @Composable () -> Unit,
        floatingActionButtonPosition: FabPosition, containerColor: Color, contentColor: Color,
        contentWindowInsets: WindowInsets?, content: @Composable (PaddingValues) -> Unit,
    ) = DevBrutalistScaffoldImpl(
        modifier, topBar, bottomBar, snackbarHost, floatingActionButton,
        floatingActionButtonPosition, containerColor, contentColor, contentWindowInsets, content,
    )

    @Composable
    override fun ModalNavigationDrawer(
        drawerContent: @Composable () -> Unit, modifier: Modifier, drawerState: DrawerState?,
        gesturesEnabled: Boolean, scrimColor: Color, content: @Composable () -> Unit,
    ) = DevBrutalistModalNavigationDrawerImpl(drawerContent, modifier, drawerState, gesturesEnabled, scrimColor, content)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun TopAppBar(
        title: @Composable () -> Unit, modifier: Modifier, navigationIcon: @Composable () -> Unit,
        actions: @Composable RowScope.() -> Unit, expandedHeight: Dp, windowInsets: WindowInsets?,
        colors: TopAppBarColors?, scrollBehavior: TopAppBarScrollBehavior?,
    ) = DevBrutalistTopAppBarImpl(title, modifier, navigationIcon, actions, expandedHeight, windowInsets, colors, scrollBehavior)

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
        val engine = LocalSurfaceEngine.current
        val barStyle = engine.surface(SurfaceSlot.BottomBar, null)
        val borderWidth = currentBrutalistBorderWidth()
        val borderColor = engine.dividerColor()
        Box(
            modifier = modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(
                    start = BrutalistHomeBarMarginH,
                    end = BrutalistHomeBarMarginH,
                    bottom = BrutalistHomeBarMarginBottom,
                ),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(BrutalistHomeBarHeight)
                    .surface(barStyle, RectangleShape, hazeState = null),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tabs.take(2).forEachIndexed { idx, tab ->
                    BrutalistNavTab(tab, idx == selectedTabIndex, borderWidth, borderColor)
                }
                val centerInteraction = remember { MutableInteractionSource() }
                Box(modifier = Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    Box(
                        modifier = Modifier
                            .size(BrutalistCenterBtnSize)
                            .testTag(centerAction.testTag)
                            .mioPressFeedback(centerInteraction)
                            .background(MaterialTheme.styleColors.colorScheme.primaryContainer, RectangleShape)
                            .border(borderWidth, borderColor, RectangleShape)
                            .clickable(
                                interactionSource = centerInteraction,
                                indication = null,
                                role = Role.Button,
                                onClick = centerAction.onClick,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = LocalMioIconPack.current.resolve(centerAction.iconKey),
                            contentDescription = centerAction.contentDescription,
                            tint = MaterialTheme.styleColors.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(BrutalistHomeIconSize),
                        )
                    }
                }
                tabs.drop(2).take(2).forEachIndexed { idx, tab ->
                    BrutalistNavTab(tab, idx + 2 == selectedTabIndex, borderWidth, borderColor)
                }
            }
        }
    }
}

@Composable
private fun RowScope.BrutalistNavTab(
    tab: MioHomeNavTabItem,
    selected: Boolean,
    borderWidth: Dp,
    borderColor: Color,
) {
    val interaction = remember { MutableInteractionSource() }
    val bg = if (selected) MaterialTheme.styleColors.colorScheme.primaryContainer else Color.Transparent
    val fg = if (selected) MaterialTheme.styleColors.colorScheme.onPrimaryContainer else MaterialTheme.styleColors.colorScheme.onSurface
    Box(
        modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .testTag(tab.testTag)
            .mioPressFeedback(interaction)
            .background(bg, RectangleShape)
            .then(if (selected) Modifier.border(borderWidth, borderColor, RectangleShape) else Modifier)
            .clickable(interactionSource = interaction, indication = null, role = Role.Tab, onClick = tab.onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = LocalMioIconPack.current.resolve(tab.iconKey),
            contentDescription = tab.contentDescription,
            tint = fg,
            modifier = Modifier.size(BrutalistHomeIconSize),
        )
    }
}
