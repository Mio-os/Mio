package com.mine.mio.core.designsystem.theme.style.packs.liquidglass

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.motion.mioPressFeedback
import com.mine.mio.core.designsystem.theme.style.ContinuousRoundedCornerShape
import com.mine.mio.core.designsystem.theme.style.GlassSurface
import com.mine.mio.core.designsystem.theme.style.LocalComposerSurfaceOverlay
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioChatStageRenderer
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.StyleSettingKeys
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceStroke
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.style.surfaceOuterShadows
import com.mine.mio.core.designsystem.theme.style.untinted
import com.mine.mio.core.designsystem.theme.style.withoutOuterShadows
import com.mine.mio.core.designsystem.theme.styleColors
import dev.chrisbanes.haze.HazeState

private val LgZeroDp = 0.dp
private val LgChatTopBarControlHeight = 44.dp
private val LgChatTopBarSideInset = 12.dp
private val LgChatTopBarTopInset = 6.dp
private val LgChatTopBarHeight = LgChatTopBarControlHeight + LgChatTopBarTopInset

private val LgComposerBarMargin = 12.dp
private val LgComposerCornerRadius = 22.dp
private val LgComposerFocusStrokeWidth = 1.dp
private const val LgComposerFocusStrokeAlpha = 0.50f

private val LgDrawerCorner = 22.dp
private const val LgDrawerWidthFraction = 0.8f

private val LgProcessPillMaxWidth = 156.dp
private val LgProcessPillMinHeight = 30.dp
private val LgProcessPillPaddingH = 12.dp
private val LgProcessPillPaddingV = 5.dp
private val LgProcessPillItemGap = 6.dp
private val LgProcessPillSpinnerSize = 13.dp
private val LgProcessPillSpinnerStroke = 1.6.dp
private val LgProcessPillDotSize = 6.dp
private val LgProcessPillIconSize = 14.dp
private const val LgProcessPillChevronAlpha = 0.78f

private val LgZeroCornerProbeSize = Size(100f, 100f)
private val LgZeroCornerProbeDensity = Density(1f)
private const val LgZeroCornerEpsilonPx = 0.01f

private fun CornerBasedShape.isLgZeroCorner(): Boolean =
    topStart.toPx(LgZeroCornerProbeSize, LgZeroCornerProbeDensity) <= LgZeroCornerEpsilonPx &&
        topEnd.toPx(LgZeroCornerProbeSize, LgZeroCornerProbeDensity) <= LgZeroCornerEpsilonPx &&
        bottomEnd.toPx(LgZeroCornerProbeSize, LgZeroCornerProbeDensity) <= LgZeroCornerEpsilonPx &&
        bottomStart.toPx(LgZeroCornerProbeSize, LgZeroCornerProbeDensity) <= LgZeroCornerEpsilonPx

/**
 * 液态玻璃专属聊天主舞台渲染器（5 / 5 + `topBarHeight`，零默认回落）：
 * 光学晶岛顶栏、超椭圆消息气泡、离屏挖孔水晶输入舱、磨砂超椭圆抽屉与水晶回合胶囊。
 */
@Immutable
object LiquidGlassChatStageRenderer : MioChatStageRenderer {
    override val topBarHeight: Dp = LgChatTopBarHeight

    @Composable
    override fun TopBar(
        topInsetHeight: Dp,
        hazeState: HazeState?,
        modifier: Modifier,
        leadingSlot: @Composable RowScope.() -> Unit,
        titleSlot: @Composable RowScope.() -> Unit,
        trailingSlot: @Composable RowScope.() -> Unit,
    ) {
        val pillShape = LocalMioStyleKit.current.tokens.shapes.pill
        val surfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, hazeState)
        Row(
            modifier = modifier
                .fillMaxWidth()
                .padding(
                    start = LgChatTopBarSideInset,
                    end = LgChatTopBarSideInset,
                    top = topInsetHeight + LgChatTopBarTopInset,
                ),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .height(LgChatTopBarControlHeight)
                    .surface(surfaceStyle, pillShape, hazeState = hazeState),
                verticalAlignment = Alignment.CenterVertically,
                content = leadingSlot,
            )
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
                content = titleSlot,
            )
            Row(
                modifier = Modifier
                    .height(LgChatTopBarControlHeight)
                    .surface(surfaceStyle, pillShape, hazeState = hazeState),
                verticalAlignment = Alignment.CenterVertically,
                content = trailingSlot,
            )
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
        val showSurface = surfaceVisible && engine.boolSetting(StyleSettingKeys.SHOW_MESSAGE_BUBBLE)
        val slot = if (isUser) SurfaceSlot.UserBubble else SurfaceSlot.AssistantBubble
        val baseStyle = engine.surface(slot, hazeState)
        val resolvedStyle = if (showSurface) baseStyle else baseStyle.untinted()
        val contentColor = if (isUser) {
            engine.userBubbleContentColor(surfaceVisible = showSurface)
        } else {
            MaterialTheme.styleColors.colorScheme.onSurface
        }
        val frameModifier = if (isSliced) modifier.fillMaxWidth() else modifier
        GlassSurface(
            style = resolvedStyle,
            shape = shape,
            hazeState = hazeState,
            contentColor = contentColor,
            openTop = openTop,
            openBottom = openBottom,
            isolateBackdropLayer = true,
            modifier = frameModifier,
            content = content,
        )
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
        val kit = LocalMioStyleKit.current
        val clampedProgress = imeProgress.coerceIn(0f, 1f)
        val bottomMargin = LgComposerBarMargin * (1f - clampedProgress)
        val containerToken = kit.tokens.shapes.container
        val bubbleShape: Shape = if (containerToken !is CornerBasedShape || containerToken.isLgZeroCorner()) {
            RectangleShape
        } else {
            val bottomCorner = LgComposerCornerRadius * (1f - clampedProgress)
            containerToken.copy(
                topStart = CornerSize(LgComposerCornerRadius),
                topEnd = CornerSize(LgComposerCornerRadius),
                bottomEnd = CornerSize(bottomCorner),
                bottomStart = CornerSize(bottomCorner),
            )
        }
        val baseStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, hazeState)
        val focusColor = MaterialTheme.styleColors.colorScheme.primary.copy(alpha = LgComposerFocusStrokeAlpha)
        val surfaceStyle = if (hasFocusedInput) {
            baseStyle.copy(stroke = SurfaceStroke(LgComposerFocusStrokeWidth, focusColor))
        } else {
            baseStyle
        }
        val surfaceOverlay = LocalComposerSurfaceOverlay.current
        Box(
            modifier = modifier
                .padding(
                    start = LgComposerBarMargin,
                    end = LgComposerBarMargin,
                    bottom = bottomMargin,
                )
                .fillMaxWidth()
                .surfaceOuterShadows(surfaceStyle, bubbleShape),
        ) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .testTag("mio_chat_composer_surface")
                    .graphicsLayer {
                        compositingStrategy = CompositingStrategy.Offscreen
                        clip = true
                        shape = bubbleShape
                    }
                    .surface(surfaceStyle.withoutOuterShadows(), bubbleShape, hazeState)
                    .then(surfaceOverlay),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(bubbleShape),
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
        val overlayToken = LocalMioStyleKit.current.tokens.shapes.overlay
        val drawerShape: Shape = if (!roundedEnd || (overlayToken is CornerBasedShape && overlayToken.isLgZeroCorner())) {
            RectangleShape
        } else {
            ContinuousRoundedCornerShape(
                topStart = LgZeroDp,
                topEnd = LgDrawerCorner,
                bottomEnd = LgDrawerCorner,
                bottomStart = LgZeroDp,
            )
        }
        Surface(
            modifier = modifier
                .fillMaxWidth(LgDrawerWidthFraction)
                .fillMaxHeight()
                .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.DialogSurface), drawerShape),
            shape = drawerShape,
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
        val kit = LocalMioStyleKit.current
        val scheme = MaterialTheme.styleColors.colorScheme
        val reducedMotion = LocalReducedMotion.current || kit.tokens.motion.paradigm == MotionParadigm.Instant
        val interactionSource = remember { MutableInteractionSource() }
        val basePillStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Pill, hazeState)
        val fg = when {
            failed -> scheme.error
            running -> scheme.primary
            else -> scheme.onSurfaceVariant
        }
        val pillShape = kit.tokens.shapes.pill
        Box(
            modifier = modifier
                .heightIn(min = LgProcessPillMinHeight)
                .mioPressFeedback(interactionSource)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onClick = onClick,
                ),
            contentAlignment = Alignment.CenterEnd,
        ) {
            GlassSurface(
                style = basePillStyle,
                shape = pillShape,
                hazeState = hazeState,
                contentColor = fg,
                isolateBackdropLayer = false,
            ) {
                Row(
                    modifier = Modifier
                        .widthIn(max = LgProcessPillMaxWidth)
                        .padding(horizontal = LgProcessPillPaddingH, vertical = LgProcessPillPaddingV),
                    horizontalArrangement = Arrangement.spacedBy(LgProcessPillItemGap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (running) {
                        if (reducedMotion) {
                            Box(
                                modifier = Modifier
                                    .size(LgProcessPillDotSize)
                                    .clip(CircleShape)
                                    .background(fg),
                            )
                        } else {
                            LiquidGlassControlRenderer.CircularProgressIndicator(
                                modifier = Modifier.size(LgProcessPillSpinnerSize),
                                strokeWidth = LgProcessPillSpinnerStroke,
                                color = fg,
                            )
                        }
                    } else if (leadingIcon != null) {
                        Icon(
                            imageVector = leadingIcon,
                            contentDescription = null,
                            tint = fg,
                            modifier = Modifier.size(LgProcessPillIconSize),
                        )
                    }
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = fg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Icon(
                        imageVector = LocalMioIconPack.current.resolve(MioIconKey.ChevronRight),
                        contentDescription = null,
                        tint = fg.copy(alpha = LgProcessPillChevronAlpha),
                        modifier = Modifier.size(LgProcessPillIconSize),
                    )
                }
            }
        }
    }
}
