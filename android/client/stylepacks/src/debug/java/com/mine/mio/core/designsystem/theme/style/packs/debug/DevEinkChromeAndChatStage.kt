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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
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
import com.mine.mio.core.designsystem.theme.style.packs.debug.eink.DevEinkModalNavigationDrawerImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.eink.DevEinkScaffoldImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.eink.DevEinkSettingsPageImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.eink.DevEinkSettingsTabsPageImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.eink.DevEinkTopAppBarImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.eink.DevEinkTopLevelPageImpl
import com.mine.mio.core.designsystem.theme.style.packs.debug.eink.devEinkFloatingNavChromeModifier
import com.mine.mio.core.designsystem.theme.style.surface
import dev.chrisbanes.haze.HazeState

private val EinkTopBarHeight = 48.dp
private val EinkFramePadH = 12.dp
private val EinkFramePadV = 8.dp
private val EinkPillMinHeight = 30.dp
private val EinkPillPadH = 10.dp
private val EinkPillPadV = 5.dp
private val EinkPillIconSize = 14.dp
private val EinkStatusSquareSize = 6.dp
private val EinkHomeBarHeight = 56.dp
private val EinkHomeIconSize = 22.dp
private val EinkCenterBtnSize = 42.dp
private const val EinkDrawerWidthFraction = 0.8f
private const val EinkExpandedChevronDeg = 90f

@Immutable
internal object DevEinkChatStageRenderer : MioChatStageRenderer {
    override val topBarHeight: Dp = EinkTopBarHeight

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
        Column(modifier = modifier.fillMaxWidth().padding(top = topInsetHeight)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(EinkTopBarHeight)
                    .surface(barStyle, RectangleShape, hazeState = null)
                    .padding(horizontal = EinkFramePadH),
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
        val slot = if (isUser) SurfaceSlot.UserBubble else SurfaceSlot.AssistantBubble
        val style = LocalSurfaceEngine.current.surface(slot, null)
        val frameModifier = if (isSliced) modifier.fillMaxWidth() else modifier
        Box(
            modifier = frameModifier
                .surface(
                    style = style,
                    shape = RectangleShape,
                    hazeState = null,
                    openTop = openTop,
                    openBottom = openBottom,
                )
                .padding(
                    start = EinkFramePadH,
                    end = EinkFramePadH,
                    top = if (openTop) 0.dp else EinkFramePadV,
                    bottom = if (openBottom) 0.dp else EinkFramePadV,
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
                .surface(style, RectangleShape, hazeState = null)
                .padding(horizontal = EinkFramePadH, vertical = EinkFramePadV),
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
                .fillMaxWidth(EinkDrawerWidthFraction)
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
        val inverted = failed || expanded
        val style = if (inverted) {
            baseStyle.copy(fill = SurfaceFill.Solid(MaterialTheme.styleColors.colorScheme.onSurface))
        } else {
            baseStyle
        }
        val fg = if (inverted) MaterialTheme.styleColors.colorScheme.surface else MaterialTheme.styleColors.colorScheme.onSurface
        Row(
            modifier = modifier
                .heightIn(min = EinkPillMinHeight)
                .mioPressFeedback(interaction)
                .surface(style, RectangleShape, hazeState = null)
                .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
                .padding(horizontal = EinkPillPadH, vertical = EinkPillPadV),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (running) {
                Box(modifier = Modifier.size(EinkStatusSquareSize).background(fg, RectangleShape))
            }
            val resolvedIcon = leadingIcon ?: if (failed) LocalMioIconPack.current.resolve(MioIconKey.Warning) else null
            if (resolvedIcon != null) {
                Icon(resolvedIcon, contentDescription = null, tint = fg, modifier = Modifier.size(EinkPillIconSize))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                imageVector = LocalMioIconPack.current.resolve(MioIconKey.ChevronRight),
                contentDescription = null,
                tint = fg,
                modifier = Modifier
                    .size(EinkPillIconSize)
                    .graphicsLayer { rotationZ = if (expanded) EinkExpandedChevronDeg else 0f },
            )
        }
    }
}

@Immutable
internal object DevEinkPageChromeRenderer : MioPageChromeRenderer {
    @Composable
    override fun SettingsPage(
        title: String, onBack: () -> Unit, bottomBar: (@Composable () -> Unit)?,
        topBarActions: @Composable RowScope.() -> Unit, contentScrollable: Boolean, collapsible: Boolean,
        content: @Composable ColumnScope.() -> Unit,
    ) = DevEinkSettingsPageImpl(title, onBack, bottomBar, topBarActions, contentScrollable, collapsible, content)

    @Composable
    override fun SettingsTabsPage(
        title: String, onBack: () -> Unit, tabs: List<String>?, selectedTab: Int, onTabSelect: (Int) -> Unit,
        topBarActions: @Composable RowScope.() -> Unit, bottomBarLeading: (@Composable () -> Unit)?,
        bottomBarTrailing: (@Composable () -> Unit)?, maxVisibleTabs: Int, contentSwipeEnabled: Boolean,
        content: @Composable ColumnScope.(Int) -> Unit,
    ) = DevEinkSettingsTabsPageImpl(
        title, onBack, tabs, selectedTab, onTabSelect, topBarActions,
        bottomBarLeading, bottomBarTrailing, maxVisibleTabs, contentSwipeEnabled, content,
    )

    @Composable
    override fun TopLevelPage(
        title: String, bottomOverlayInset: Dp, modifier: Modifier, topBarActions: @Composable RowScope.() -> Unit,
        contentScrollable: Boolean, collapsible: Boolean, applyHorizontalPadding: Boolean,
        content: @Composable ColumnScope.(topInset: Dp, bottomInset: Dp) -> Unit,
    ) = DevEinkTopLevelPageImpl(
        title, bottomOverlayInset, modifier, topBarActions, contentScrollable, collapsible, applyHorizontalPadding, content,
    )

    @Composable
    override fun floatingNavChromeModifier(shape: Shape, glassBackdrop: Backdrop?): Modifier =
        devEinkFloatingNavChromeModifier(shape)

    @Composable
    override fun Scaffold(
        modifier: Modifier, topBar: @Composable () -> Unit, bottomBar: @Composable () -> Unit,
        snackbarHost: @Composable () -> Unit, floatingActionButton: @Composable () -> Unit,
        floatingActionButtonPosition: FabPosition, containerColor: Color, contentColor: Color,
        contentWindowInsets: WindowInsets?, content: @Composable (PaddingValues) -> Unit,
    ) = DevEinkScaffoldImpl(
        modifier, topBar, bottomBar, snackbarHost, floatingActionButton,
        floatingActionButtonPosition, containerColor, contentColor, contentWindowInsets, content,
    )

    @Composable
    override fun ModalNavigationDrawer(
        drawerContent: @Composable () -> Unit, modifier: Modifier, drawerState: DrawerState?,
        gesturesEnabled: Boolean, scrimColor: Color, content: @Composable () -> Unit,
    ) = DevEinkModalNavigationDrawerImpl(drawerContent, modifier, drawerState, gesturesEnabled, scrimColor, content)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun TopAppBar(
        title: @Composable () -> Unit, modifier: Modifier, navigationIcon: @Composable () -> Unit,
        actions: @Composable RowScope.() -> Unit, expandedHeight: Dp, windowInsets: WindowInsets?,
        colors: TopAppBarColors?, scrollBehavior: TopAppBarScrollBehavior?,
    ) = DevEinkTopAppBarImpl(title, modifier, navigationIcon, actions, expandedHeight, windowInsets, colors, scrollBehavior)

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
        val style = LocalSurfaceEngine.current.surface(SurfaceSlot.BottomBar, null)
        val ink = MaterialTheme.styleColors.colorScheme.onSurface
        val paper = MaterialTheme.styleColors.colorScheme.surface
        Box(modifier = modifier.fillMaxWidth().navigationBarsPadding()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(EinkHomeBarHeight)
                    .surface(style, RectangleShape, hazeState = null),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tabs.take(2).forEachIndexed { idx, tab ->
                    EinkNavTab(tab, idx == selectedTabIndex, ink, paper)
                }
                val centerInteraction = remember { MutableInteractionSource() }
                Box(modifier = Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    Box(
                        modifier = Modifier
                            .size(EinkCenterBtnSize)
                            .testTag(centerAction.testTag)
                            .mioPressFeedback(centerInteraction)
                            .background(ink, RectangleShape)
                            .border(EinkLineThickness, ink, RectangleShape)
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
                            tint = paper,
                            modifier = Modifier.size(EinkHomeIconSize),
                        )
                    }
                }
                tabs.drop(2).take(2).forEachIndexed { idx, tab ->
                    EinkNavTab(tab, idx + 2 == selectedTabIndex, ink, paper)
                }
            }
        }
    }
}

@Composable
private fun RowScope.EinkNavTab(
    tab: MioHomeNavTabItem,
    selected: Boolean,
    ink: Color,
    paper: Color,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .testTag(tab.testTag)
            .mioPressFeedback(interaction)
            .background(if (selected) ink else paper, RectangleShape)
            .clickable(interactionSource = interaction, indication = null, role = Role.Tab, onClick = tab.onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = LocalMioIconPack.current.resolve(tab.iconKey),
            contentDescription = tab.contentDescription,
            tint = if (selected) paper else ink,
            modifier = Modifier.size(EinkHomeIconSize),
        )
    }
}
