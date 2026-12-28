package com.mine.mio.core.designsystem.theme.style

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import com.mine.mio.core.designsystem.component.MioAccentIndicator
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.motion.mioPressFeedback
import com.mine.mio.core.designsystem.theme.textColors
import dev.chrisbanes.haze.HazeState

private val ZeroCornerDp = 0.dp
private val DefaultChatTopBarControlHeight = 40.dp
private val DefaultChatTopBarSideInset = 12.dp
private val DefaultChatTopBarTopInset = 6.dp
private val DefaultChatTopBarPillCorner = 20.dp
private val DefaultChatTopBarHeight = DefaultChatTopBarControlHeight + DefaultChatTopBarTopInset

private val DefaultComposerBarMargin = 12.dp
private val DefaultComposerCornerRadius = 24.dp

private val DefaultDrawerOverlayCorner = 24.dp
private const val DefaultDrawerWidthFraction = 0.8f

private val DefaultProcessPillMaxWidth = 152.dp
private val DefaultProcessPillMinHeight = 32.dp
private val DefaultProcessPillPaddingH = 10.dp
private val DefaultProcessPillPaddingV = 5.dp
private val DefaultProcessPillItemGap = 4.dp
private val DefaultProcessPillIconSize = 14.dp
private val DefaultProcessPillDotSize = 6.dp
private const val DefaultProcessPillPulseMinAlpha = 0.38f
private const val DefaultProcessPillPulseDurationMs = 900
private const val DefaultProcessPillActiveBorderAlpha = 0.52f
private const val DefaultProcessPillChevronAlpha = 0.8f

private val ZeroCornerProbeSize = Size(100f, 100f)
private val ZeroCornerProbeDensity = Density(1f)
private const val ZeroCornerEpsilonPx = 0.01f

private fun CornerBasedShape.isZeroCorner(): Boolean =
    topStart.toPx(ZeroCornerProbeSize, ZeroCornerProbeDensity) <= ZeroCornerEpsilonPx &&
        topEnd.toPx(ZeroCornerProbeSize, ZeroCornerProbeDensity) <= ZeroCornerEpsilonPx &&
        bottomEnd.toPx(ZeroCornerProbeSize, ZeroCornerProbeDensity) <= ZeroCornerEpsilonPx &&
        bottomStart.toPx(ZeroCornerProbeSize, ZeroCornerProbeDensity) <= ZeroCornerEpsilonPx

/**
 * 标准聊天主舞台默认渲染器：
 * 承接原风 / 新拟态 / 液态玻璃 / M3E 四套内置风格包的悬浮顶栏胶囊、毛玻璃消息气泡与长文无缝切片、
 * 离屏挖孔输入舱、圆角覆盖/直角挤压侧栏抽屉及回合流程胶囊。
 */
@Immutable
open class DefaultChatStageRenderer : MioChatStageRenderer {
    override val topBarHeight: Dp = DefaultChatTopBarHeight
    override val preserveInnerContentSurfacesWhenBubbleSuspended: Boolean = false

    @Composable
    override fun TopBar(
        topInsetHeight: Dp,
        hazeState: HazeState?,
        modifier: Modifier,
        leadingSlot: @Composable RowScope.() -> Unit,
        titleSlot: @Composable RowScope.() -> Unit,
        trailingSlot: @Composable RowScope.() -> Unit,
    ) {
        val kit = LocalMioStyleKit.current
        val pillToken = kit.tokens.shapes.pill
        val pillShape: Shape = if (pillToken === CircleShape) {
            RoundedCornerShape(DefaultChatTopBarPillCorner)
        } else {
            pillToken
        }
        val surfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, hazeState)
        Row(
            modifier = modifier
                .fillMaxWidth()
                .padding(
                    start = DefaultChatTopBarSideInset,
                    end = DefaultChatTopBarSideInset,
                    top = topInsetHeight + DefaultChatTopBarTopInset,
                ),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .height(DefaultChatTopBarControlHeight)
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
                    .height(DefaultChatTopBarControlHeight)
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
        val kit = LocalMioStyleKit.current
        val effectivePrefs = LocalEffectiveEffectPreferences.current
        val showSurface = surfaceVisible &&
            effectivePrefs.messageBubble &&
            !kit.suspensions.suspendMessageBubble
        val engine = LocalSurfaceEngine.current
        val slot = if (isUser) SurfaceSlot.UserBubble else SurfaceSlot.AssistantBubble
        val baseStyle = engine.surface(slot, hazeState)
        val resolvedStyle = if (showSurface) baseStyle else baseStyle.untinted()
        val contentColor = if (isUser) {
            engine.userBubbleContentColor(surfaceVisible = showSurface)
        } else {
            MaterialTheme.colorScheme.onSurface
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
        val bottomMargin = DefaultComposerBarMargin * (1f - clampedProgress)
        val containerToken = kit.tokens.shapes.container
        val bubbleShape: Shape = if (containerToken !is CornerBasedShape || containerToken.isZeroCorner()) {
            RectangleShape
        } else {
            val bottomCorner = DefaultComposerCornerRadius * (1f - clampedProgress)
            containerToken.copy(
                topStart = CornerSize(DefaultComposerCornerRadius),
                topEnd = CornerSize(DefaultComposerCornerRadius),
                bottomEnd = CornerSize(bottomCorner),
                bottomStart = CornerSize(bottomCorner),
            )
        }
        val surfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, hazeState)
        val surfaceOverlay = LocalComposerSurfaceOverlay.current
        // 背景离屏毛玻璃/挖孔层与前景输入/动画层彻底分离：
        // 居中装饰胶囊旋转描边与输入光标仅重绘自身隔离层，绝不每帧击穿整宽 Offscreen FBO 与 hazeBlur。
        CompositionLocalProvider(LocalComposerSupportsPillCutout provides true) {
            Box(
                modifier = modifier
                    .padding(
                        start = DefaultComposerBarMargin,
                        end = DefaultComposerBarMargin,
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
    }

    @Composable
    override fun DrawerChrome(
        modifier: Modifier,
        roundedEnd: Boolean,
        content: @Composable ColumnScope.() -> Unit,
    ) {
        val kit = LocalMioStyleKit.current
        val overlayToken = kit.tokens.shapes.overlay
        val drawerShape: Shape = if (!roundedEnd || overlayToken !is CornerBasedShape || overlayToken.isZeroCorner()) {
            RectangleShape
        } else {
            overlayToken.copy(
                topStart = CornerSize(ZeroCornerDp),
                topEnd = CornerSize(DefaultDrawerOverlayCorner),
                bottomEnd = CornerSize(DefaultDrawerOverlayCorner),
                bottomStart = CornerSize(ZeroCornerDp),
            )
        }
        Surface(
            modifier = modifier
                .fillMaxWidth(DefaultDrawerWidthFraction)
                .fillMaxHeight()
                .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.DialogSurface), drawerShape),
            shape = drawerShape,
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
        val kit = LocalMioStyleKit.current
        val reducedMotion = LocalReducedMotion.current || kit.tokens.motion.paradigm == MotionParadigm.Instant
        val interactionSource = remember { MutableInteractionSource() }
        val animatePulse = running && !reducedMotion && LocalNavForeground.current
        val pulseAlphaState = if (animatePulse) {
            val transition = rememberInfiniteTransition(label = "turnProcessPillPulse")
            transition.animateFloat(
                initialValue = DefaultProcessPillPulseMinAlpha,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = DefaultProcessPillPulseDurationMs, easing = LinearEasing),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "turnProcessPillPulseAlpha",
            )
        } else {
            null
        }

        val iconTint = when {
            running -> MaterialTheme.colorScheme.primary
            failed -> MaterialTheme.textColors.danger
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        }
        val labelColor = when {
            running -> MaterialTheme.colorScheme.primary
            failed -> MaterialTheme.textColors.danger
            else -> MaterialTheme.textColors.secondary
        }
        val resolvedHaze = hazeState ?: backdropHazeFor(LocalBackdrop.current)
        val basePillStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Pill, resolvedHaze)
        val accentStrokeColor = when {
            running -> MaterialTheme.colorScheme.primary.copy(alpha = DefaultProcessPillActiveBorderAlpha)
            failed -> MaterialTheme.textColors.danger.copy(alpha = DefaultProcessPillActiveBorderAlpha)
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
                .heightIn(min = DefaultProcessPillMinHeight)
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
                        .widthIn(max = DefaultProcessPillMaxWidth)
                        .padding(horizontal = DefaultProcessPillPaddingH, vertical = DefaultProcessPillPaddingV),
                    horizontalArrangement = Arrangement.spacedBy(DefaultProcessPillItemGap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (running && reducedMotion) {
                        Box(
                            modifier = Modifier
                                .size(DefaultProcessPillDotSize)
                                .clip(pillShape)
                                .background(MaterialTheme.colorScheme.primary),
                        )
                    } else {
                        MioAccentIndicator(
                            color = if (failed) MaterialTheme.textColors.danger else MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (leadingIcon != null) {
                        Icon(
                            imageVector = leadingIcon,
                            contentDescription = null,
                            tint = iconTint,
                            modifier = Modifier
                                .size(DefaultProcessPillIconSize)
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
                        tint = labelColor.copy(alpha = DefaultProcessPillChevronAlpha),
                        modifier = Modifier.size(DefaultProcessPillIconSize),
                    )
                }
            }
        }
    }
}

@Immutable
object StandardChatStageRenderer : DefaultChatStageRenderer()
