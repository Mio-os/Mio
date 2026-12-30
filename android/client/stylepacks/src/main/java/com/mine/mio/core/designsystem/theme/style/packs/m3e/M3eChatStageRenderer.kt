package com.mine.mio.core.designsystem.theme.style.packs.m3e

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
import androidx.compose.material3.LoadingIndicator as M3LoadingIndicator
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
import com.mine.mio.core.designsystem.theme.style.DelegatingChatStageRenderer
import com.mine.mio.core.designsystem.theme.style.GlassSurface
import com.mine.mio.core.designsystem.theme.style.LocalComposerSurfaceOverlay
import com.mine.mio.core.designsystem.theme.style.LocalEffectiveEffectPreferences
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.StandardChatStageRenderer
import com.mine.mio.core.designsystem.theme.style.SurfaceFill
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceStroke
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.style.surfaceOuterShadows
import com.mine.mio.core.designsystem.theme.style.untinted
import com.mine.mio.core.designsystem.theme.style.withoutOuterShadows
import com.mine.mio.core.designsystem.theme.styleColors
import dev.chrisbanes.haze.HazeState

private val M3eZeroDp = 0.dp
private val M3eChatTopBarControlHeight = 44.dp
private val M3eChatTopBarSideInset = 12.dp
private val M3eChatTopBarTopInset = 6.dp
private val M3eChatTopBarHeight = M3eChatTopBarControlHeight + M3eChatTopBarTopInset
private val M3eChatTopBarPillCorner = 24.dp

private val M3eComposerBarMargin = 12.dp
private val M3eComposerCornerRadius = 24.dp
private val M3eComposerFocusStrokeWidth = 1.5.dp
private const val M3eComposerFocusStrokeAlpha = 0.55f

private val M3eDrawerCorner = 28.dp
private const val M3eDrawerWidthFraction = 0.8f

private val M3eProcessPillMaxWidth = 156.dp
private val M3eProcessPillMinHeight = 32.dp
private val M3eProcessPillPaddingH = 12.dp
private val M3eProcessPillPaddingV = 5.dp
private val M3eProcessPillItemGap = 6.dp
private val M3eProcessPillLoadingSize = 16.dp
private val M3eProcessPillDotSize = 6.dp
private val M3eProcessPillIconSize = 14.dp
private const val M3eProcessPillChevronAlpha = 0.8f

private val M3eZeroCornerProbeSize = Size(100f, 100f)
private val M3eZeroCornerProbeDensity = Density(1f)
private const val M3eZeroCornerEpsilonPx = 0.01f

private fun CornerBasedShape.isM3eZeroCorner(): Boolean =
    topStart.toPx(M3eZeroCornerProbeSize, M3eZeroCornerProbeDensity) <= M3eZeroCornerEpsilonPx &&
        topEnd.toPx(M3eZeroCornerProbeSize, M3eZeroCornerProbeDensity) <= M3eZeroCornerEpsilonPx &&
        bottomEnd.toPx(M3eZeroCornerProbeSize, M3eZeroCornerProbeDensity) <= M3eZeroCornerEpsilonPx &&
        bottomStart.toPx(M3eZeroCornerProbeSize, M3eZeroCornerProbeDensity) <= M3eZeroCornerEpsilonPx

/**
 * Material 3 Expressive 专属聊天主舞台渲染器：
 * 色调胶囊顶栏、色调消息气泡、带焦点描边的离屏输入舱、28dp 大圆角抽屉以及集成原生多边形变形 LoadingIndicator 的回合流程胶囊。
 */
@Immutable
object M3eChatStageRenderer : DelegatingChatStageRenderer(StandardChatStageRenderer) {
    override val topBarHeight: Dp = M3eChatTopBarHeight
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
        val pillShape = RoundedCornerShape(M3eChatTopBarPillCorner)
        val surfaceStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, null)
        Row(
            modifier = modifier
                .fillMaxWidth()
                .padding(
                    start = M3eChatTopBarSideInset,
                    end = M3eChatTopBarSideInset,
                    top = topInsetHeight + M3eChatTopBarTopInset,
                ),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .height(M3eChatTopBarControlHeight)
                    .surface(surfaceStyle, pillShape, hazeState = null),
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
                    .height(M3eChatTopBarControlHeight)
                    .surface(surfaceStyle, pillShape, hazeState = null),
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
        val bottomMargin = M3eComposerBarMargin * (1f - clampedProgress)
        val containerToken = kit.tokens.shapes.container
        val bubbleShape: Shape = if (containerToken !is CornerBasedShape || containerToken.isM3eZeroCorner()) {
            RectangleShape
        } else {
            val bottomCorner = M3eComposerCornerRadius * (1f - clampedProgress)
            containerToken.copy(
                topStart = CornerSize(M3eComposerCornerRadius),
                topEnd = CornerSize(M3eComposerCornerRadius),
                bottomEnd = CornerSize(bottomCorner),
                bottomStart = CornerSize(bottomCorner),
            )
        }
        val baseStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Composer, hazeState)
        val focusColor = MaterialTheme.styleColors.colorScheme.primary.copy(alpha = M3eComposerFocusStrokeAlpha)
        val surfaceStyle = if (hasFocusedInput) {
            baseStyle.copy(stroke = SurfaceStroke(M3eComposerFocusStrokeWidth, focusColor))
        } else {
            baseStyle
        }
        val surfaceOverlay = LocalComposerSurfaceOverlay.current
        Box(
            modifier = modifier
                .padding(
                    start = M3eComposerBarMargin,
                    end = M3eComposerBarMargin,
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
        val drawerShape: Shape = if (!roundedEnd || (overlayToken is CornerBasedShape && overlayToken.isM3eZeroCorner())) {
            RectangleShape
        } else {
            RoundedCornerShape(
                topStart = M3eZeroDp,
                topEnd = M3eDrawerCorner,
                bottomEnd = M3eDrawerCorner,
                bottomStart = M3eZeroDp,
            )
        }
        Surface(
            modifier = modifier
                .fillMaxWidth(M3eDrawerWidthFraction)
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
        val pillStyle = when {
            failed -> SurfaceStyle(fill = SurfaceFill.Solid(scheme.errorContainer))
            running -> SurfaceStyle(fill = SurfaceFill.Solid(scheme.secondaryContainer))
            else -> LocalSurfaceEngine.current.surface(SurfaceSlot.Pill, null)
        }
        val fg = when {
            failed -> scheme.onErrorContainer
            running -> scheme.onSecondaryContainer
            else -> scheme.onSurfaceVariant
        }
        val pillShape = kit.tokens.shapes.pill
        Box(
            modifier = modifier
                .heightIn(min = M3eProcessPillMinHeight)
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
                contentColor = fg,
                isolateBackdropLayer = false,
            ) {
                Row(
                    modifier = Modifier
                        .widthIn(max = M3eProcessPillMaxWidth)
                        .padding(horizontal = M3eProcessPillPaddingH, vertical = M3eProcessPillPaddingV),
                    horizontalArrangement = Arrangement.spacedBy(M3eProcessPillItemGap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (running) {
                        if (reducedMotion) {
                            Box(
                                modifier = Modifier
                                    .size(M3eProcessPillDotSize)
                                    .clip(CircleShape)
                                    .background(fg),
                            )
                        } else {
                            M3LoadingIndicator(
                                modifier = Modifier.size(M3eProcessPillLoadingSize),
                                color = fg,
                            )
                        }
                    } else if (leadingIcon != null) {
                        Icon(
                            imageVector = leadingIcon,
                            contentDescription = null,
                            tint = fg,
                            modifier = Modifier.size(M3eProcessPillIconSize),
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
                        tint = fg.copy(alpha = M3eProcessPillChevronAlpha),
                        modifier = Modifier.size(M3eProcessPillIconSize),
                    )
                }
            }
        }
    }
}
