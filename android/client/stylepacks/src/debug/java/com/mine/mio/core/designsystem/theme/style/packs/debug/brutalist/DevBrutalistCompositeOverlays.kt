package com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.collection.intListOf
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorPosition
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.mine.mio.core.designsystem.component.ContainerMorphPreset
import com.mine.mio.core.designsystem.component.FallbackPopupProperties
import com.mine.mio.core.designsystem.component.FullScreenPopupProvider
import com.mine.mio.core.designsystem.component.LocalMorphOverlay
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.component.MorphPopupAlignment
import com.mine.mio.core.designsystem.component.computeMorphPopupFrame
import com.mine.mio.core.designsystem.component.computeMorphPopupTargetRect
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.style.mioMotion
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.style.tweenSpec
import kotlin.math.roundToInt

private val BrutalistAnchoredMenuWidth = 320.dp
private val BrutalistAnchoredMenuMaxHeight = 420.dp
private val BrutalistMorphPopupMinWidth = 144.dp
private val BrutalistMorphPopupMaxWidth = 320.dp
private const val BrutalistMorphStepMs = 120

@OptIn(ExperimentalMaterial3Api::class)
internal val DevBrutalistCenteredMenuPosition = MenuAnchorPosition.Custom(
    xCandidates = { intListOf((windowSize.width - menuSize.width) / 2) },
    yCandidates = { intListOf(anchorBounds.bottom, anchorBounds.top - menuSize.height) },
)

@Composable
internal fun rememberDevBrutalistAnchoredMenuWidth(): Dp {
    val winWidthPx = LocalWindowInfo.current.containerSize.width
    val pageSideInset = MaterialTheme.mioSpacing.pageSideInset
    val touchMin = MaterialTheme.mioBaselines.touchTargetMin
    return if (winWidthPx > 0) {
        with(LocalDensity.current) {
            (winWidthPx.toDp() - pageSideInset * 2).coerceAtLeast(touchMin).let { BrutalistAnchoredMenuWidth.coerceAtMost(it) }
        }
    } else {
        BrutalistAnchoredMenuWidth
    }
}

@Composable
internal fun DevBrutalistAnchoredMenuBody(
    modifier: Modifier,
    surfaceStyle: SurfaceStyle,
    fixedHeight: Boolean,
    menuWidth: Dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shadowPad = devBrutalistOuterShadowPadding(surfaceStyle.outerShadows)
    Box(modifier = modifier.padding(shadowPad)) {
        if (fixedHeight) {
            Column(
                modifier = Modifier
                    .size(width = menuWidth, height = BrutalistAnchoredMenuMaxHeight)
                    .surface(surfaceStyle, RectangleShape, hazeState = null),
                content = content,
            )
        } else {
            Column(
                modifier = Modifier
                    .width(menuWidth)
                    .heightIn(max = BrutalistAnchoredMenuMaxHeight)
                    .surface(surfaceStyle, RectangleShape, hazeState = null)
                    .verticalScroll(rememberScrollState()),
                content = content,
            )
        }
    }
}

@Composable
internal fun DevBrutalistAppPopoverImpl(
    expanded: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier,
    alignment: Alignment?,
    offset: IntOffset,
    interceptOutsideTouch: Boolean,
    content: @Composable BoxScope.() -> Unit,
) {
    val isForeground = LocalNavForeground.current
    val currentDismiss by rememberUpdatedState(onDismiss)
    if (alignment != null) {
        if (!expanded) return
        LaunchedEffect(isForeground) { if (!isForeground) currentDismiss() }
        if (!isForeground) return
        Box(modifier = modifier) {
            if (LocalOnBackPressedDispatcherOwner.current != null) BackHandler(onBack = currentDismiss)
            if (interceptOutsideTouch) DevBrutalistPopoverScrim(onDismiss = currentDismiss)
            Popup(
                alignment = alignment,
                offset = offset,
                properties = PopupProperties(focusable = false),
                onDismissRequest = currentDismiss,
            ) { Box(content = content) }
        }
        return
    }
    LaunchedEffect(expanded, isForeground) { if (expanded && !isForeground) currentDismiss() }
    Box(modifier = modifier) {
        if (expanded && isForeground) {
            if (LocalOnBackPressedDispatcherOwner.current != null) BackHandler(onBack = currentDismiss)
            if (interceptOutsideTouch) DevBrutalistPopoverScrim(onDismiss = currentDismiss)
        }
        content()
    }
}

@Composable
private fun DevBrutalistPopoverScrim(onDismiss: () -> Unit) {
    Popup(
        properties = PopupProperties(focusable = false, dismissOnClickOutside = false, dismissOnBackPress = false),
        onDismissRequest = onDismiss,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        )
    }
}

@Composable
internal fun DevBrutalistMorphPopupImpl(
    expanded: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier,
    alignment: MorphPopupAlignment,
    preferAbove: Boolean,
    hideAnchorWhileOpen: Boolean,
    @Suppress("UNUSED_PARAMETER") cornerRadius: Dp,
    maxWidth: Dp,
    intrinsicWidth: Boolean,
    animateSizeChanges: Boolean,
    surfaceStyle: SurfaceStyle?,
    anchorRectOverride: Rect?,
    anchor: @Composable () -> Unit,
    menuContent: @Composable ColumnScope.() -> Unit,
) {
    val resolvedMaxWidth = if (maxWidth == Dp.Unspecified) BrutalistMorphPopupMaxWidth else maxWidth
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
    val instant = reducedMotion || motion.paradigm == MotionParadigm.Instant
    val stepSpec = motion.tweenSpec<Float>(BrutalistMorphStepMs, reducedMotion = reducedMotion)
    val overlayVisible = mounted && isForeground && (expanded || !instant)
    val ready = overlayVisible && contentSize.width > 0 && viewport.width > 0

    LaunchedEffect(expanded, isForeground, instant) {
        when {
            !isForeground -> {
                progress.snapTo(0f); mounted = false; contentSize = IntSize.Zero
                if (expanded) onDismiss()
            }
            expanded -> mounted = true
            mounted -> {
                if (instant) progress.snapTo(0f) else progress.animateTo(0f, stepSpec)
                mounted = false; contentSize = IntSize.Zero
            }
        }
    }
    LaunchedEffect(expanded, ready, isForeground, instant) {
        if (expanded && ready && isForeground) {
            if (instant) progress.snapTo(1f) else progress.animateTo(1f, stepSpec)
        }
    }
    if (overlayVisible && expanded && LocalOnBackPressedDispatcherOwner.current != null) BackHandler(onBack = onDismiss)

    val overlayComposable: @Composable () -> Unit = {
        val anchorStage = when {
            anchorRectOverride != null && anchorRectOverride.width > 0f && anchorRectOverride.height > 0f ->
                overlayHost?.rootRectInHost(anchorRectOverride) ?: anchorRectOverride
            anchorInHost.width > 0f && anchorInHost.height > 0f -> anchorInHost
            else -> Rect(anchorInHost.left, anchorInHost.top, anchorInHost.left + 1f, anchorInHost.top + 1f)
        }
        DevBrutalistMorphOverlayStage(
            ready, instant, anchorStage, contentSize, viewport, progress, alignment, preferAbove,
            resolvedMaxWidth, intrinsicWidth, animateSizeChanges, surfaceStyle, hideAnchorWhileOpen,
            { viewport = it }, { contentSize = it }, onDismiss, anchor, menuContent,
        )
    }
    if (overlayHost != null) {
        SideEffect { if (overlayVisible) overlayHost.show(overlayKey, overlayComposable) else overlayHost.dismiss(overlayKey) }
        DisposableEffect(overlayHost, overlayKey) { onDispose { overlayHost.dismiss(overlayKey) } }
    }
    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .onGloballyPositioned { coords -> anchorInHost = overlayHost?.anchorRectInHost(coords) ?: coords.boundsInRoot() }
                .graphicsLayer { alpha = if (hideAnchorWhileOpen && overlayVisible && ready && progress.value > 0.005f) 0f else 1f },
        ) { anchor() }
        if (overlayHost == null && overlayVisible) {
            Popup(FullScreenPopupProvider, onDismissRequest = onDismiss, properties = FallbackPopupProperties) {
                overlayComposable()
            }
        }
    }
}

@Composable
private fun DevBrutalistMorphOverlayStage(
    ready: Boolean,
    instant: Boolean,
    anchor: Rect,
    contentSize: IntSize,
    viewport: IntSize,
    progress: Animatable<Float, *>,
    alignment: MorphPopupAlignment,
    preferAbove: Boolean,
    maxWidth: Dp,
    intrinsicWidth: Boolean,
    animateSizeChanges: Boolean,
    surfaceStyle: SurfaceStyle?,
    hideAnchorWhileOpen: Boolean,
    onViewportMeasured: (IntSize) -> Unit,
    onContentMeasured: (IntSize) -> Unit,
    onDismiss: () -> Unit,
    trigger: @Composable () -> Unit,
    menuContent: @Composable ColumnScope.() -> Unit,
) {
    val density = LocalDensity.current
    val baselines = MaterialTheme.mioBaselines
    val imeBottomPx = WindowInsets.ime.getBottom(density).toFloat()
    val marginPx = with(density) { baselines.viewportEdgeGap.toPx() }
    val gapPx = with(density) { baselines.anchorGap.toPx() }
    val effectiveMaxWidth = if (viewport.width > 0) {
        minOf(maxWidth, with(density) { (viewport.width - marginPx * 2f).coerceAtLeast(BrutalistMorphPopupMinWidth.toPx()).toDp() })
    } else {
        maxWidth
    }
    val resolvedSurface = surfaceStyle ?: LocalSurfaceEngine.current.surface(SurfaceSlot.DialogSurface, null)
    val contentMorphPath = remember { Path() }

    val target = remember(ready, anchor, contentSize, viewport, alignment, marginPx, gapPx, imeBottomPx, preferAbove) {
        if (!ready) Rect.Zero
        else computeMorphPopupTargetRect(anchor, contentSize, viewport, marginPx, gapPx, alignment, imeBottomPx, preferAbove)
    }
    val p = progress.value
    val frame = if (ready && p > 0.005f) computeMorphPopupFrame(anchor, target, contentSize, p, 0f, 0f) else null
    val motion = MaterialTheme.mioMotion
    val sizeSpec = if (animateSizeChanges) {
        if (instant) snap<IntSize>() else motion.tweenSpec(BrutalistMorphStepMs, reducedMotion = false)
    } else {
        null
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged(onViewportMeasured)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
    ) {
        if (frame != null) {
            Box(
                modifier = Modifier
                    .offset { IntOffset(frame.left.roundToInt(), frame.top.roundToInt()) }
                    .size(with(density) { frame.width.toDp() }, with(density) { frame.height.toDp() })
                    .graphicsLayer { alpha = frame.surfaceAlpha }
                    .surface(resolvedSurface, RectangleShape, hazeState = null),
            )
            if (hideAnchorWhileOpen && frame.triggerAlpha > 0.01f) {
                Box(
                    modifier = Modifier
                        .offset { IntOffset((frame.centerX - anchor.width / 2f).roundToInt(), (frame.centerY - anchor.height / 2f).roundToInt()) }
                        .graphicsLayer { alpha = frame.triggerAlpha },
                ) { trigger() }
            }
        }
        Column(
            modifier = Modifier
                .offset { IntOffset(target.left.roundToInt(), target.top.roundToInt()) }
                .let { if (intrinsicWidth) it.width(IntrinsicSize.Max) else it }
                .widthIn(min = BrutalistMorphPopupMinWidth, max = effectiveMaxWidth)
                .onSizeChanged(onContentMeasured)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .drawWithContent {
                    if (frame != null) {
                        val l = frame.left - target.left
                        val t = frame.top - target.top
                        val r = frame.right - target.left
                        val b = frame.bottom - target.top
                        contentMorphPath.rewind()
                        contentMorphPath.addRect(Rect(l, t, r, b))
                        clipPath(contentMorphPath) {
                            withTransform({
                                translate(left = frame.translateX - target.left, top = frame.translateY - target.top)
                                scale(scaleX = frame.scale, scaleY = frame.scale, pivot = Offset.Zero)
                            }) { this@drawWithContent.drawContent() }
                        }
                    }
                }
                .graphicsLayer { alpha = frame?.contentAlpha ?: 0f }
                .let { if (sizeSpec != null) it.animateContentSize(animationSpec = sizeSpec) else it },
            content = menuContent,
        )
    }
}
