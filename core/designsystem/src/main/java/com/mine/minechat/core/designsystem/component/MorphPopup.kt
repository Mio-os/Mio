package com.mine.minechat.core.designsystem.component

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.style.SurfaceStyle
import com.mine.minechat.core.designsystem.theme.style.surface
import dev.chrisbanes.haze.HazeState
import kotlin.math.roundToInt

private val MorphPopupViewportMargin = 12.dp
private val MorphPopupAnchorGap = 6.dp
private val MorphPopupDefaultCorner = 20.dp
private val MorphPopupMinWidth = 144.dp
private val MorphPopupMaxWidth = 320.dp
private val MorphPopupBorderWidth = 0.75.dp
private const val OpenBoundsStiffness = 360f
private const val OpenBoundsDamping = 0.78f
private const val CloseBoundsStiffness = 500f
private const val CloseBoundsDamping = 0.90f
private const val FallbackBorderAlpha = 0.45f

// 通用「触发态 ↔ 展示态」同窗流式变形弹窗：
// 优先投递到全局 MorphOverlayHost（同窗零建窗延迟、支持同窗毛玻璃/颗粒/描边采样）；无宿主时自动回退 Popup。
// 完整遵守 ui-rules §3.12（无焦点 + 全屏防穿透拦截层 + BackHandler + toggle）。
@Composable
fun MorphPopup(
    state: AppPopoverState,
    modifier: Modifier = Modifier,
    alignment: MorphPopupAlignment = MorphPopupAlignment.Auto,
    preferAbove: Boolean = false,
    hideAnchorWhileOpen: Boolean = true,
    cornerRadius: Dp = MorphPopupDefaultCorner,
    surfaceStyle: SurfaceStyle? = null,
    hazeState: HazeState? = null,
    anchorRectOverride: Rect? = null,
    anchor: @Composable () -> Unit,
    menuContent: @Composable ColumnScope.() -> Unit,
) = MorphPopup(
    state.expanded, state::dismiss, modifier, alignment, preferAbove, hideAnchorWhileOpen,
    cornerRadius, surfaceStyle, hazeState, anchorRectOverride, anchor, menuContent,
)

@Composable
fun MorphPopup(
    expanded: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    alignment: MorphPopupAlignment = MorphPopupAlignment.Auto,
    preferAbove: Boolean = false,
    hideAnchorWhileOpen: Boolean = true,
    cornerRadius: Dp = MorphPopupDefaultCorner,
    surfaceStyle: SurfaceStyle? = null,
    hazeState: HazeState? = null,
    anchorRectOverride: Rect? = null,
    anchor: @Composable () -> Unit,
    menuContent: @Composable ColumnScope.() -> Unit,
) {
    val overlayHost = LocalMorphOverlay.current
    val overlayKey = remember { Any() }
    var anchorInRoot by remember { mutableStateOf(Rect.Zero) }
    var contentSize by remember { mutableStateOf(IntSize.Zero) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var mounted by remember { mutableStateOf(expanded) }
    val progress = remember { Animatable(if (expanded) 1f else 0f) }

    val resolvedAnchor = anchorRectOverride?.takeIf { it.width > 0f && it.height > 0f }
        ?: if (anchorInRoot.width > 0f && anchorInRoot.height > 0f) anchorInRoot
        else Rect(anchorInRoot.left, anchorInRoot.top, anchorInRoot.left + 1f, anchorInRoot.top + 1f)
    val ready = mounted && contentSize.width > 0 && viewport.width > 0

    // 就绪后再从 0f 点火动画：彻底杜绝「窗口未就绪动画已偷跑一半」导致的突兀闪现
    LaunchedEffect(expanded) {
        if (expanded) {
            mounted = true
        } else if (mounted) {
            progress.animateTo(0f, spring(CloseBoundsDamping, CloseBoundsStiffness))
            mounted = false
            contentSize = IntSize.Zero
        }
    }
    LaunchedEffect(expanded, ready) {
        if (expanded && ready) {
            progress.animateTo(1f, spring(OpenBoundsDamping, OpenBoundsStiffness))
        }
    }

    if (mounted && expanded && LocalOnBackPressedDispatcherOwner.current != null) {
        BackHandler(onBack = onDismiss)
    }

    val overlayComposable: @Composable () -> Unit = {
        val origin = overlayHost?.hostOriginInRoot ?: androidx.compose.ui.geometry.Offset.Zero
        val anchorInHost = remember(resolvedAnchor, origin) { resolvedAnchor.translate(-origin.x, -origin.y) }
        MorphOverlayStage(
            ready = ready,
            anchor = anchorInHost,
            contentSize = contentSize,
            viewport = viewport,
            progress = progress,
            alignment = alignment,
            preferAbove = preferAbove,
            targetCorner = cornerRadius,
            surfaceStyle = surfaceStyle,
            hazeState = hazeState,
            hideAnchorWhileOpen = hideAnchorWhileOpen,
            onViewportMeasured = { viewport = it },
            onContentMeasured = { contentSize = it },
            onDismiss = onDismiss,
            trigger = anchor,
            menuContent = menuContent,
        )
    }

    if (overlayHost != null) {
        SideEffect {
            if (mounted) overlayHost.show(overlayKey, overlayComposable) else overlayHost.dismiss(overlayKey)
        }
        DisposableEffect(overlayHost, overlayKey) {
            onDispose { overlayHost.dismiss(overlayKey) }
        }
    }

    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .onGloballyPositioned { anchorInRoot = it.boundsInRoot() }
                .graphicsLayer {
                    // 等变形层真正就绪并画出首帧后再隐藏原锚点，保证触发态交接零闪烁
                    alpha = if (hideAnchorWhileOpen && ready && progress.value > 0.005f) 0f else 1f
                },
        ) {
            anchor()
        }
        if (overlayHost == null && mounted) {
            Popup(FullScreenPopupProvider, onDismissRequest = onDismiss, properties = FallbackPopupProperties) {
                overlayComposable()
            }
        }
    }
}

@Composable
private fun MorphOverlayStage(
    ready: Boolean,
    anchor: Rect,
    contentSize: IntSize,
    viewport: IntSize,
    progress: Animatable<Float, *>,
    alignment: MorphPopupAlignment,
    preferAbove: Boolean,
    targetCorner: Dp,
    surfaceStyle: SurfaceStyle?,
    hazeState: HazeState?,
    hideAnchorWhileOpen: Boolean,
    onViewportMeasured: (IntSize) -> Unit,
    onContentMeasured: (IntSize) -> Unit,
    onDismiss: () -> Unit,
    trigger: @Composable () -> Unit,
    menuContent: @Composable ColumnScope.() -> Unit,
) {
    val density = LocalDensity.current
    val imeBottomPx = WindowInsets.ime.getBottom(density).toFloat()
    val marginPx = with(density) { MorphPopupViewportMargin.toPx() }
    val gapPx = with(density) { MorphPopupAnchorGap.toPx() }
    val targetCornerPx = with(density) { targetCorner.toPx() }
    val fallbackBg = MaterialTheme.colorScheme.surfaceBright
    val fallbackBorder = MaterialTheme.colorScheme.outlineVariant.copy(alpha = FallbackBorderAlpha)
    val shadowMorphPath = remember { Path() }
    val shadowCutoutPath = remember { Path() }
    val shadowDrawPath = remember { Path() }
    val contentMorphPath = remember { Path() }

    val target = remember(ready, anchor, contentSize, viewport, alignment, marginPx, gapPx, imeBottomPx, preferAbove) {
        if (!ready) Rect.Zero
        else computeMorphPopupTargetRect(anchor, contentSize, viewport, marginPx, gapPx, alignment, imeBottomPx, preferAbove)
    }
    val p = progress.value
    val frame = if (ready && p > 0.005f) {
        computeMorphPopupFrame(anchor, target, contentSize, p, minOf(anchor.width, anchor.height) / 2f, targetCornerPx)
    } else null

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged(onViewportMeasured)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
            .drawBehind {
                if (frame != null) drawMorphPopupOuterShadow(frame, shadowMorphPath, shadowCutoutPath, shadowDrawPath)
            },
    ) {
        if (frame != null) {
            val shape = RoundedCornerShape(with(density) { frame.cornerRadius.toDp() })
            val shellMod = Modifier
                .offset { IntOffset(frame.left.roundToInt(), frame.top.roundToInt()) }
                .size(with(density) { frame.width.toDp() }, with(density) { frame.height.toDp() })
                .graphicsLayer { alpha = frame.surfaceAlpha }
                .let { base ->
                    if (surfaceStyle != null) base.surface(surfaceStyle, shape, hazeState)
                    else base.clip(shape).background(fallbackBg).border(MorphPopupBorderWidth, fallbackBorder, shape)
                }
            Box(modifier = shellMod)

            if (hideAnchorWhileOpen && frame.triggerAlpha > 0.01f) {
                Box(
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                (frame.centerX - anchor.width / 2f).roundToInt(),
                                (frame.centerY - anchor.height / 2f).roundToInt(),
                            )
                        }
                        .graphicsLayer { alpha = frame.triggerAlpha },
                ) { trigger() }
            }
        }

        Column(
            modifier = Modifier
                .offset { IntOffset(target.left.roundToInt(), target.top.roundToInt()) }
                .width(IntrinsicSize.Max)
                .widthIn(min = MorphPopupMinWidth, max = MorphPopupMaxWidth)
                .onSizeChanged(onContentMeasured)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .drawWithContent {
                    if (frame != null) drawMorphScaledContent(frame, target, contentMorphPath)
                }
                .graphicsLayer { alpha = frame?.contentAlpha ?: 0f },
            content = menuContent,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun MorphPopupPreview() {
    MineChatTheme {
        MorphOverlayHost {
            val state = rememberAppPopoverState()
            MorphPopup(
                state = state,
                anchor = { Text("更多", modifier = Modifier.clickable(onClick = state::toggle)) },
            ) {
                Text("操作一", modifier = Modifier.padding(MorphPopupViewportMargin))
                Text("操作二", modifier = Modifier.padding(MorphPopupViewportMargin))
            }
        }
    }
}
