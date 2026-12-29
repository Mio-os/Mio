package com.mine.mio.core.designsystem.component

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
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
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.style.mioMotion
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.mioSpring
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.style.withoutOuterShadows
import com.mine.mio.core.designsystem.theme.styleColors
import dev.chrisbanes.haze.HazeState
import kotlin.math.roundToInt

private val MorphPopupViewportMargin = 12.dp
private val MorphPopupAnchorGap = 6.dp
private val MorphPopupDefaultCorner = 20.dp
private val MorphPopupMinWidth = 144.dp
private val MorphPopupMaxWidth = 320.dp

// 通用「触发态 ↔ 展示态」同窗流式变形弹窗：
// 优先投递到页面级 MorphOverlayHost（同窗零建窗延迟、支持同窗毛玻璃/颗粒/描边采样）；无宿主时自动回退 Popup。
// 完整遵守 ui-rules §3.12（无焦点 + 全屏防穿透拦截层 + BackHandler + toggle）。
@Composable
fun MorphPopup(
    state: AppPopoverState,
    modifier: Modifier = Modifier,
    alignment: MorphPopupAlignment = MorphPopupAlignment.Auto,
    preferAbove: Boolean = false,
    hideAnchorWhileOpen: Boolean = true,
    cornerRadius: Dp = MorphPopupDefaultCorner,
    maxWidth: Dp = MorphPopupMaxWidth,
    intrinsicWidth: Boolean = true,
    animateSizeChanges: Boolean = false,
    surfaceStyle: SurfaceStyle? = null,
    hazeState: HazeState? = null,
    anchorRectOverride: Rect? = null,
    anchor: @Composable () -> Unit,
    menuContent: @Composable ColumnScope.() -> Unit,
) = MorphPopup(
    state.expanded, state::dismiss, modifier, alignment, preferAbove, hideAnchorWhileOpen,
    cornerRadius, maxWidth, intrinsicWidth, animateSizeChanges, surfaceStyle, hazeState, anchorRectOverride, anchor, menuContent,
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
    maxWidth: Dp = MorphPopupMaxWidth,
    intrinsicWidth: Boolean = true,
    animateSizeChanges: Boolean = false,
    surfaceStyle: SurfaceStyle? = null,
    hazeState: HazeState? = null,
    anchorRectOverride: Rect? = null,
    anchor: @Composable () -> Unit,
    menuContent: @Composable ColumnScope.() -> Unit,
) {
    val overlayHost = LocalMorphOverlay.current
    val isForeground = LocalNavForeground.current
    val preset = ContainerMorphPreset.Popup
    val overlayKey = remember { Any() }
    var anchorInHost by remember { mutableStateOf(Rect.Zero) }
    var contentSize by remember { mutableStateOf(IntSize.Zero) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var mounted by remember { mutableStateOf(expanded && isForeground) }
    val progress = remember { Animatable(if (expanded && isForeground) 1f else 0f, preset.visibilityThreshold) }

    val motion = MaterialTheme.mioMotion
    val reducedMotion = LocalReducedMotion.current
    val instantMotion = reducedMotion || motion.paradigm == MotionParadigm.Instant
    val overlayVisible = mounted && isForeground && (expanded || !instantMotion)
    val ready = overlayVisible && contentSize.width > 0 && viewport.width > 0

    // 就绪后再从 0f 点火统一容器变形弹簧（无超调、亚像素收尾）；Instant/减动效同步直切，离开前台立刻卸载
    LaunchedEffect(expanded, isForeground, instantMotion) {
        when {
            !isForeground -> {
                progress.snapTo(0f)
                mounted = false
                contentSize = IntSize.Zero
                if (expanded) onDismiss()
            }
            expanded -> mounted = true
            mounted -> {
                if (instantMotion) {
                    progress.snapTo(0f)
                } else {
                    progress.animateTo(0f, preset.closeSpec(motion, reducedMotion))
                }
                mounted = false
                contentSize = IntSize.Zero
            }
        }
    }
    LaunchedEffect(expanded, ready, isForeground, instantMotion) {
        if (expanded && ready && isForeground) {
            if (instantMotion) {
                progress.snapTo(1f)
            } else {
                progress.animateTo(1f, preset.openSpec(motion, reducedMotion))
            }
        }
    }

    if (overlayVisible && expanded && LocalOnBackPressedDispatcherOwner.current != null) {
        BackHandler(onBack = onDismiss)
    }

    val overlayComposable: @Composable () -> Unit = {
        val anchorForStage = when {
            anchorRectOverride != null && anchorRectOverride.width > 0f && anchorRectOverride.height > 0f ->
                overlayHost?.rootRectInHost(anchorRectOverride) ?: anchorRectOverride
            anchorInHost.width > 0f && anchorInHost.height > 0f -> anchorInHost
            else -> Rect(anchorInHost.left, anchorInHost.top, anchorInHost.left + 1f, anchorInHost.top + 1f)
        }
        MorphOverlayStage(
            ready, anchorForStage, contentSize, viewport, progress, alignment, preferAbove,
            cornerRadius, maxWidth, intrinsicWidth, animateSizeChanges, surfaceStyle, hazeState, hideAnchorWhileOpen,
            onViewportMeasured = { viewport = it }, onContentMeasured = { contentSize = it },
            onDismiss = onDismiss, trigger = anchor, menuContent = menuContent,
        )
    }

    if (overlayHost != null) {
        SideEffect {
            if (overlayVisible) overlayHost.show(overlayKey, overlayComposable) else overlayHost.dismiss(overlayKey)
        }
        DisposableEffect(overlayHost, overlayKey) {
            onDispose { overlayHost.dismiss(overlayKey) }
        }
    }

    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .onGloballyPositioned { coords ->
                    anchorInHost = overlayHost?.anchorRectInHost(coords) ?: coords.boundsInRoot()
                }
                .graphicsLayer {
                    // 等变形层真正就绪并画出首帧后再隐藏原锚点，保证触发态交接零闪烁
                    alpha = if (hideAnchorWhileOpen && overlayVisible && ready && progress.value > 0.005f) 0f else 1f
                },
        ) {
            anchor()
        }
        if (overlayHost == null && overlayVisible) {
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
    maxWidth: Dp,
    intrinsicWidth: Boolean,
    animateSizeChanges: Boolean,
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
    val shapes = MaterialTheme.mioShapes
    val sharpGeometry = shapes.isSharpGeometry
    val imeBottomPx = WindowInsets.ime.getBottom(density).toFloat()
    val marginPx = with(density) { MorphPopupViewportMargin.toPx() }
    val gapPx = with(density) { MorphPopupAnchorGap.toPx() }
    val targetCornerPx = if (sharpGeometry) 0f else with(density) { targetCorner.toPx() }
    val effectiveMaxWidth = if (viewport.width > 0) {
        val viewportCap = with(density) {
            (viewport.width - marginPx * 2f).coerceAtLeast(MorphPopupMinWidth.toPx()).toDp()
        }
        minOf(maxWidth, viewportCap)
    } else maxWidth
    val fallbackSurface = LocalSurfaceEngine.current.surface(SurfaceSlot.DialogSurface, hazeState)
    val resolvedSurface = surfaceStyle ?: fallbackSurface
    val drawSoftShadow = resolvedSurface.elevation > 0.dp && resolvedSurface.outerShadows.isEmpty()
    val shellSurface = if (drawSoftShadow) resolvedSurface.withoutOuterShadows() else resolvedSurface
    val shadowColor = MaterialTheme.styleColors.colorScheme.scrim
    val shadowMorphPath = remember { Path() }
    val shadowCutoutPath = remember { Path() }
    val shadowDrawPath = remember { Path() }
    val contentMorphPath = remember { Path() }

    val target = remember(ready, anchor, contentSize, viewport, alignment, marginPx, gapPx, imeBottomPx, preferAbove) {
        if (!ready) Rect.Zero
        else computeMorphPopupTargetRect(anchor, contentSize, viewport, marginPx, gapPx, alignment, imeBottomPx, preferAbove)
    }
    val p = progress.value
    val anchorCornerPx = if (sharpGeometry) 0f else minOf(anchor.width, anchor.height) / 2f
    val frame = if (ready && p > 0.005f) {
        computeMorphPopupFrame(anchor, target, contentSize, p, anchorCornerPx, targetCornerPx)
    } else null
    val frameShape = frame?.let { f ->
        if (sharpGeometry) RectangleShape else shapes.shapeFor(with(density) { f.cornerRadius.toDp() })
    }

    val sizeChangeSpec = if (animateSizeChanges) {
        mioSpring<IntSize>(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = ContainerMorphPreset.Popup.openStiffness,
        )
    } else {
        null
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged(onViewportMeasured)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
            .drawBehind {
                if (frame != null && drawSoftShadow) {
                    drawMorphPopupOuterShadow(
                        frame = frame,
                        morphPath = shadowMorphPath,
                        cutoutPath = shadowCutoutPath,
                        shadowPath = shadowDrawPath,
                        shadowColor = shadowColor,
                        shape = frameShape,
                        sharpGeometry = sharpGeometry,
                    )
                }
            },
    ) {
        if (frame != null) {
            val shape = frameShape ?: RectangleShape
            val shellMod = Modifier
                .offset { IntOffset(frame.left.roundToInt(), frame.top.roundToInt()) }
                .size(with(density) { frame.width.toDp() }, with(density) { frame.height.toDp() })
                .graphicsLayer { alpha = frame.surfaceAlpha }
                .surface(shellSurface, shape, hazeState)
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
                .let { base -> if (intrinsicWidth) base.width(IntrinsicSize.Max) else base }
                .widthIn(min = MorphPopupMinWidth, max = effectiveMaxWidth)
                .onSizeChanged(onContentMeasured)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .drawWithContent {
                    if (frame != null) {
                        drawMorphScaledContent(
                            frame = frame,
                            target = target,
                            morphPath = contentMorphPath,
                            shape = frameShape,
                            sharpGeometry = sharpGeometry,
                        )
                    }
                }
                .graphicsLayer { alpha = frame?.contentAlpha ?: 0f }
                .let { base ->
                    if (sizeChangeSpec != null) {
                        base.animateContentSize(animationSpec = sizeChangeSpec)
                    } else base
                },
            content = menuContent,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun MorphPopupPreview() {
    MioTheme {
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
