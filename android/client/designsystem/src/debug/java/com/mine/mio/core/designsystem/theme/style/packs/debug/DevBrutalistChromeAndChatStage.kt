package com.mine.mio.core.designsystem.theme.style.packs.debug

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.ClassicPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.DelegatingChatStageRenderer
import com.mine.mio.core.designsystem.theme.style.DelegatingPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.LocalComposerSupportsPillCutout
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioHomeNavCenterAction
import com.mine.mio.core.designsystem.theme.style.MioHomeNavTabItem
import com.mine.mio.core.designsystem.theme.style.StandardChatStageRenderer
import com.mine.mio.core.designsystem.theme.style.SurfaceFill
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceStroke
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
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
internal object DevBrutalistChatStageRenderer : DelegatingChatStageRenderer(StandardChatStageRenderer) {
    override val topBarHeight: Dp = BrutalistTopBarTotalHeight
    override val preserveInnerContentSurfacesWhenBubbleSuspended: Boolean = true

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
                .padding(horizontal = Dimens.spacingS),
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
        val borderColor = engine.dividerColor(MaterialTheme.colorScheme.outline)
        val stripeColor = if (isUser) BrutalistYellow else borderColor
        val frameStyle = SurfaceStyle(
            fill = SurfaceFill.Solid(MaterialTheme.colorScheme.surface),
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
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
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
        CompositionLocalProvider(LocalComposerSupportsPillCutout provides false) {
            Column(
                modifier = modifier
                    .fillMaxWidth()
                    .padding(horizontal = BrutalistBarSidePad, vertical = BrutalistBarTopPad)
                    .surface(style, RectangleShape, hazeState = null)
                    .padding(BrutalistComposerPad),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
            ) {
                attachmentsSlot()
                inputSlot()
                bottomRowSlot()
            }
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
            contentColor = MaterialTheme.colorScheme.onSurface,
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
            expanded -> baseStyle.copy(fill = SurfaceFill.Solid(MaterialTheme.colorScheme.inverseSurface))
            else -> baseStyle
        }
        val fg = when {
            failed -> Color.White
            expanded -> MaterialTheme.colorScheme.inverseOnSurface
            else -> LocalMioStyleKit.current.controlRenderer.selectedCardContentColor()
        }
        Row(
            modifier = modifier
                .heightIn(min = BrutalistPillMinHeight)
                .mioPressFeedback(interaction)
                .surface(style, RectangleShape, hazeState = null)
                .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
                .padding(horizontal = BrutalistPillPadH, vertical = BrutalistPillPadV),
            horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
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
internal object DevBrutalistPageChromeRenderer : DelegatingPageChromeRenderer(ClassicPageChromeRenderer) {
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
        val borderColor = engine.dividerColor(MaterialTheme.colorScheme.outline)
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
                            .background(MaterialTheme.colorScheme.primaryContainer, RectangleShape)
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
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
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
    val bg = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
    val fg = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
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
