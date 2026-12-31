package com.mine.mio.core.designsystem.theme.style.packs.neumorphism

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.motion.mioPressFeedback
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
import com.mine.mio.core.designsystem.theme.textColors
import dev.chrisbanes.haze.HazeState

private val NeuChatZeroDp = 0.dp
private val NeuChatTopBarControlHeight = 40.dp
private val NeuChatTopBarSideInset = 12.dp
private val NeuChatTopBarTopInset = 6.dp
private val NeuChatTopBarHeight = NeuChatTopBarControlHeight + NeuChatTopBarTopInset
private val NeuChatTopBarPillCorner = 20.dp

private val NeuComposerBarMargin = 12.dp
private val NeuComposerCornerRadius = 22.dp
private val NeuComposerFocusStrokeWidth = 1.dp
private const val NeuComposerFocusStrokeAlpha = 0.55f

private val NeuDrawerCorner = 22.dp
private const val NeuDrawerWidthFraction = 0.8f

private val NeuProcessPillMaxWidth = 152.dp
private val NeuProcessPillMinHeight = 32.dp
private val NeuProcessPillPadH = 10.dp
private val NeuProcessPillPadV = 5.dp
private val NeuProcessPillItemGap = 5.dp
private val NeuProcessPillIconSize = 14.dp
private val NeuProcessPillDotSize = 6.dp
private const val NeuProcessPillPulseMinAlpha = 0.38f
private const val NeuProcessPillPulseMs = 900
private const val NeuProcessPillChevronAlpha = 0.8f

private val NeuZeroProbeSize = Size(100f, 100f)
private val NeuZeroProbeDensity = Density(1f)
private const val NeuZeroProbeEps = 0.01f

private fun CornerBasedShape.isNeuZeroCorner(): Boolean =
    topStart.toPx(NeuZeroProbeSize, NeuZeroProbeDensity) <= NeuZeroProbeEps &&
        topEnd.toPx(NeuZeroProbeSize, NeuZeroProbeDensity) <= NeuZeroProbeEps &&
        bottomEnd.toPx(NeuZeroProbeSize, NeuZeroProbeDensity) <= NeuZeroProbeEps &&
        bottomStart.toPx(NeuZeroProbeSize, NeuZeroProbeDensity) <= NeuZeroProbeEps

/**
 * 纯新拟态独立原生聊天主舞台渲染器（5 / 5 + `topBarHeight`，零默认回落）：
 * 哑光单块浮雕顶栏胶囊、双影柔雕消息气泡、物理凹陷输入井、一体浮雕抽屉与 LED 状态指示胶囊。
 */
@Immutable
object NeumorphismChatStageRenderer : MioChatStageRenderer {
    override val topBarHeight: Dp = NeuChatTopBarHeight

    @Composable
    override fun TopBar(
        topInsetHeight: Dp,
        hazeState: HazeState?,
        modifier: Modifier,
        leadingSlot: @Composable RowScope.() -> Unit,
        titleSlot: @Composable RowScope.() -> Unit,
        trailingSlot: @Composable RowScope.() -> Unit,
    ) {
        val pillShape = LocalMioStyleKit.current.shapes.shapeFor(NeuChatTopBarPillCorner)
        val raisedStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.ControlRaised, null)
        Row(
            modifier = modifier
                .fillMaxWidth()
                .padding(
                    start = NeuChatTopBarSideInset,
                    end = NeuChatTopBarSideInset,
                    top = topInsetHeight + NeuChatTopBarTopInset,
                ),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .height(NeuChatTopBarControlHeight)
                    .surface(raisedStyle, pillShape, hazeState = null),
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
                    .height(NeuChatTopBarControlHeight)
                    .surface(raisedStyle, pillShape, hazeState = null),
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
        val baseStyle = engine.surface(slot, null)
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
            hazeState = null,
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
        val bottomMargin = NeuComposerBarMargin * (1f - clampedProgress)
        val containerToken = kit.tokens.shapes.container
        val bubbleShape: Shape = if (containerToken !is CornerBasedShape || containerToken.isNeuZeroCorner()) {
            RectangleShape
        } else {
            val bottomCorner = NeuComposerCornerRadius * (1f - clampedProgress)
            containerToken.copy(
                topStart = CornerSize(NeuComposerCornerRadius),
                topEnd = CornerSize(NeuComposerCornerRadius),
                bottomEnd = CornerSize(bottomCorner),
                bottomStart = CornerSize(bottomCorner),
            )
        }
        val baseStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, null)
        val focusColor = MaterialTheme.styleColors.colorScheme.primary.copy(alpha = NeuComposerFocusStrokeAlpha)
        val surfaceStyle = if (hasFocusedInput) {
            baseStyle.copy(stroke = SurfaceStroke(NeuComposerFocusStrokeWidth, focusColor))
        } else {
            baseStyle
        }
        val surfaceOverlay = LocalComposerSurfaceOverlay.current
        Box(
            modifier = modifier
                .padding(
                    start = NeuComposerBarMargin,
                    end = NeuComposerBarMargin,
                    bottom = bottomMargin,
                )
                .fillMaxWidth()
                .surfaceOuterShadows(surfaceStyle, bubbleShape),
        ) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .testTag("mio_chat_composer_surface")
                    .clip(bubbleShape)
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .surface(surfaceStyle.withoutOuterShadows(), bubbleShape, hazeState = null)
                    .then(surfaceOverlay),
            )
            Column(
                modifier = Modifier.fillMaxWidth().clip(bubbleShape),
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
        val drawerShape: Shape = if (!roundedEnd || overlayToken !is CornerBasedShape || overlayToken.isNeuZeroCorner()) {
            RectangleShape
        } else {
            overlayToken.copy(
                topStart = CornerSize(NeuChatZeroDp),
                topEnd = CornerSize(NeuDrawerCorner),
                bottomEnd = CornerSize(NeuDrawerCorner),
                bottomStart = CornerSize(NeuChatZeroDp),
            )
        }
        Surface(
            modifier = modifier
                .fillMaxWidth(NeuDrawerWidthFraction)
                .fillMaxHeight()
                .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.DialogSurface, null), drawerShape),
            shape = drawerShape,
            color = Color.Transparent,
            contentColor = MaterialTheme.styleColors.colorScheme.onSurface,
        ) {
            Column(modifier = Modifier.fillMaxSize(), content = content)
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
        val animatePulse = running && !reducedMotion && LocalNavForeground.current
        val pulseAlphaState = if (animatePulse) {
            val transition = rememberInfiniteTransition(label = "neuTurnProcessPulse")
            transition.animateFloat(
                initialValue = NeuProcessPillPulseMinAlpha,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = NeuProcessPillPulseMs, easing = LinearEasing),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "neuTurnProcessPulseAlpha",
            )
        } else {
            null
        }
        val iconTint = when {
            running -> scheme.primary
            failed -> MaterialTheme.textColors.danger
            else -> scheme.onSurfaceVariant
        }
        val labelColor = when {
            running -> scheme.primary
            failed -> MaterialTheme.textColors.danger
            else -> MaterialTheme.textColors.secondary
        }
        val slot = if (expanded) SurfaceSlot.ControlInset else SurfaceSlot.Pill
        val pillStyle = LocalSurfaceEngine.current.surface(slot, null)
        val pillShape = kit.tokens.shapes.pill
        Box(
            modifier = modifier
                .heightIn(min = NeuProcessPillMinHeight)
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
                style = pillStyle,
                shape = pillShape,
                hazeState = null,
                contentColor = labelColor,
                isolateBackdropLayer = false,
            ) {
                Row(
                    modifier = Modifier
                        .widthIn(max = NeuProcessPillMaxWidth)
                        .padding(horizontal = NeuProcessPillPadH, vertical = NeuProcessPillPadV),
                    horizontalArrangement = Arrangement.spacedBy(NeuProcessPillItemGap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (running && reducedMotion) {
                        Box(
                            modifier = Modifier
                                .size(NeuProcessPillDotSize)
                                .clip(CircleShape)
                                .background(scheme.primary),
                        )
                    } else {
                        NeumorphismControlRenderer.AccentIndicator(
                            color = if (failed) MaterialTheme.textColors.danger else scheme.primary,
                        )
                    }
                    if (leadingIcon != null) {
                        Icon(
                            imageVector = leadingIcon,
                            contentDescription = null,
                            tint = iconTint,
                            modifier = Modifier
                                .size(NeuProcessPillIconSize)
                                .then(
                                    if (pulseAlphaState != null) {
                                        Modifier.graphicsLayer { alpha = pulseAlphaState.value }
                                    } else {
                                        Modifier
                                    },
                                ),
                        )
                    }
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = labelColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Icon(
                        imageVector = LocalMioIconPack.current.resolve(MioIconKey.ChevronRight),
                        contentDescription = null,
                        tint = labelColor.copy(alpha = NeuProcessPillChevronAlpha),
                        modifier = Modifier.size(NeuProcessPillIconSize),
                    )
                }
            }
        }
    }
}
