package com.mine.mio.core.designsystem.theme.style.packs.original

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
import com.mine.mio.core.designsystem.theme.style.LocalBackdrop
import com.mine.mio.core.designsystem.theme.style.LocalComposerSurfaceOverlay
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioChatStageRenderer
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.StyleSettingKeys
import com.mine.mio.core.designsystem.theme.style.SurfaceRimStroke
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceStroke
import com.mine.mio.core.designsystem.theme.style.backdropHazeFor
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.style.surfaceOuterShadows
import com.mine.mio.core.designsystem.theme.style.untinted
import com.mine.mio.core.designsystem.theme.style.withoutOuterShadows
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import dev.chrisbanes.haze.HazeState

private val OriginalZeroDp = 0.dp
private val OriginalChatTopBarControlHeight = 40.dp
private val OriginalChatTopBarSideInset = 12.dp
private val OriginalChatTopBarTopInset = 6.dp
private val OriginalChatTopBarPillCorner = 20.dp
private val OriginalChatTopBarHeight = OriginalChatTopBarControlHeight + OriginalChatTopBarTopInset

private val OriginalComposerBarMargin = 12.dp
private val OriginalComposerCornerRadius = 24.dp

private val OriginalDrawerOverlayCorner = 24.dp
private const val OriginalDrawerWidthFraction = 0.8f

private val OriginalProcessPillMaxWidth = 152.dp
private val OriginalProcessPillMinHeight = 32.dp
private val OriginalProcessPillPaddingH = 10.dp
private val OriginalProcessPillPaddingV = 5.dp
private val OriginalProcessPillItemGap = 4.dp
private val OriginalProcessPillIconSize = 14.dp
private val OriginalProcessPillDotSize = 6.dp
private const val OriginalProcessPillPulseMinAlpha = 0.38f
private const val OriginalProcessPillPulseDurationMs = 900
private const val OriginalProcessPillActiveBorderAlpha = 0.52f
private const val OriginalProcessPillChevronAlpha = 0.8f

private val OriginalZeroCornerProbeSize = Size(100f, 100f)
private val OriginalZeroCornerProbeDensity = Density(1f)
private const val OriginalZeroCornerEpsilonPx = 0.01f

private fun CornerBasedShape.isOriginalZeroCorner(): Boolean =
    topStart.toPx(OriginalZeroCornerProbeSize, OriginalZeroCornerProbeDensity) <= OriginalZeroCornerEpsilonPx &&
        topEnd.toPx(OriginalZeroCornerProbeSize, OriginalZeroCornerProbeDensity) <= OriginalZeroCornerEpsilonPx &&
        bottomEnd.toPx(OriginalZeroCornerProbeSize, OriginalZeroCornerProbeDensity) <= OriginalZeroCornerEpsilonPx &&
        bottomStart.toPx(OriginalZeroCornerProbeSize, OriginalZeroCornerProbeDensity) <= OriginalZeroCornerEpsilonPx

/**
 * Mio 原风独立原生聊天主舞台渲染器（5 / 5 + `topBarHeight` 直实 [MioChatStageRenderer]，零默认/委派回落）：
 * 毛玻璃悬浮胶囊顶栏、纯背景采样毛玻璃气泡、离屏挖孔输入舱、24dp 圆角抽屉与毛玻璃回合流程胶囊。
 */
@Immutable
object OriginalChatStageRenderer : MioChatStageRenderer {
    override val topBarHeight: Dp = OriginalChatTopBarHeight

    @Composable
    override fun TopBar(
        topInsetHeight: Dp,
        hazeState: HazeState?,
        modifier: Modifier,
        leadingSlot: @Composable RowScope.() -> Unit,
        titleSlot: @Composable RowScope.() -> Unit,
        trailingSlot: @Composable RowScope.() -> Unit,
    ) {
        val pillShape: Shape = LocalMioStyleKit.current.tokens.shapes.shapeFor(OriginalChatTopBarPillCorner)
        val surfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, hazeState)
        Row(
            modifier = modifier
                .fillMaxWidth()
                .padding(
                    start = OriginalChatTopBarSideInset,
                    end = OriginalChatTopBarSideInset,
                    top = topInsetHeight + OriginalChatTopBarTopInset,
                ),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .height(OriginalChatTopBarControlHeight)
                    .surface(surfaceStyle, pillShape, hazeState),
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
                    .height(OriginalChatTopBarControlHeight)
                    .surface(surfaceStyle, pillShape, hazeState),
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
        val bottomMargin = OriginalComposerBarMargin * (1f - clampedProgress)
        val containerToken = kit.tokens.shapes.container
        val bubbleShape: Shape = if (containerToken !is CornerBasedShape || containerToken.isOriginalZeroCorner()) {
            RectangleShape
        } else {
            val bottomCorner = OriginalComposerCornerRadius * (1f - clampedProgress)
            containerToken.copy(
                topStart = CornerSize(OriginalComposerCornerRadius),
                topEnd = CornerSize(OriginalComposerCornerRadius),
                bottomEnd = CornerSize(bottomCorner),
                bottomStart = CornerSize(bottomCorner),
            )
        }
        val surfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, hazeState)
        val surfaceOverlay = LocalComposerSurfaceOverlay.current
        Box(
            modifier = modifier
                .padding(
                    start = OriginalComposerBarMargin,
                    end = OriginalComposerBarMargin,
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
        val drawerShape: Shape = if (!roundedEnd || overlayToken !is CornerBasedShape || overlayToken.isOriginalZeroCorner()) {
            RectangleShape
        } else {
            overlayToken.copy(
                topStart = CornerSize(OriginalZeroDp),
                topEnd = CornerSize(OriginalDrawerOverlayCorner),
                bottomEnd = CornerSize(OriginalDrawerOverlayCorner),
                bottomStart = CornerSize(OriginalZeroDp),
            )
        }
        Surface(
            modifier = modifier
                .fillMaxWidth(OriginalDrawerWidthFraction)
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
        val animatePulse = running && !reducedMotion && LocalNavForeground.current
        val pulseAlphaState = if (animatePulse) {
            val transition = rememberInfiniteTransition(label = "originalTurnProcessPillPulse")
            transition.animateFloat(
                initialValue = OriginalProcessPillPulseMinAlpha,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = OriginalProcessPillPulseDurationMs, easing = LinearEasing),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "originalTurnProcessPillPulseAlpha",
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
        val resolvedHaze = hazeState ?: backdropHazeFor(LocalBackdrop.current)
        val basePillStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Pill, resolvedHaze)
        val accentStrokeColor = when {
            running -> scheme.primary.copy(alpha = OriginalProcessPillActiveBorderAlpha)
            failed -> MaterialTheme.textColors.danger.copy(alpha = OriginalProcessPillActiveBorderAlpha)
            else -> null
        }
        val pillStyle = if (accentStrokeColor != null && basePillStyle.rimStroke !is SurfaceRimStroke.DirectionalBevel) {
            val strokeWidth = (basePillStyle.rimStroke as? SurfaceRimStroke.Uniform)?.width
                ?: basePillStyle.stroke?.width
                ?: kit.borders.hairline
            basePillStyle.copy(
                stroke = SurfaceStroke(strokeWidth, accentStrokeColor),
                rimStroke = SurfaceRimStroke.Uniform(strokeWidth, accentStrokeColor),
            )
        } else {
            basePillStyle
        }
        val pillShape = kit.tokens.shapes.pill
        Box(
            modifier = modifier
                .heightIn(min = OriginalProcessPillMinHeight)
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
                hazeState = resolvedHaze,
                isolateBackdropLayer = false,
            ) {
                Row(
                    modifier = Modifier
                        .widthIn(max = OriginalProcessPillMaxWidth)
                        .padding(horizontal = OriginalProcessPillPaddingH, vertical = OriginalProcessPillPaddingV),
                    horizontalArrangement = Arrangement.spacedBy(OriginalProcessPillItemGap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (running && reducedMotion) {
                        Box(
                            modifier = Modifier
                                .size(OriginalProcessPillDotSize)
                                .clip(pillShape)
                                .background(scheme.primary),
                        )
                    } else if (running || failed) {
                        OriginalControlRenderer.AccentIndicator(
                            color = if (failed) MaterialTheme.textColors.danger else scheme.primary,
                        )
                    }
                    if (leadingIcon != null) {
                        Icon(
                            imageVector = leadingIcon,
                            contentDescription = null,
                            tint = iconTint,
                            modifier = Modifier
                                .size(OriginalProcessPillIconSize)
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
                        tint = labelColor.copy(alpha = OriginalProcessPillChevronAlpha),
                        modifier = Modifier.size(OriginalProcessPillIconSize),
                    )
                }
            }
        }
    }
}
