package com.mine.mio.core.designsystem.theme.style.packs.debug.eink

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.collection.intListOf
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.clipPath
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
import com.mine.mio.core.designsystem.component.FallbackPopupProperties
import com.mine.mio.core.designsystem.component.FullScreenPopupProvider
import com.mine.mio.core.designsystem.component.LocalMorphOverlay
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.component.MorphPopupAlignment
import com.mine.mio.core.designsystem.component.computeMorphPopupTargetRect
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.SurfaceStyle
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.style.withoutOuterShadows
import kotlin.math.roundToInt

private val EinkAnchoredMenuWidth = 320.dp
private val EinkAnchoredMenuMaxHeight = 420.dp
private val EinkMorphPopupMinWidth = 144.dp
private val EinkMorphPopupMaxWidth = 320.dp

@OptIn(ExperimentalMaterial3Api::class)
internal val DevEinkCenteredMenuPosition = MenuAnchorPosition.Custom(
    xCandidates = { intListOf((windowSize.width - menuSize.width) / 2) },
    yCandidates = { intListOf(anchorBounds.bottom, anchorBounds.top - menuSize.height) },
)

@Composable
internal fun rememberDevEinkAnchoredMenuWidth(): Dp {
    val winWidthPx = LocalWindowInfo.current.containerSize.width
    val pageSideInset = MaterialTheme.mioSpacing.pageSideInset
    val touchMin = MaterialTheme.mioBaselines.touchTargetMin
    return if (winWidthPx > 0) {
        with(LocalDensity.current) {
            (winWidthPx.toDp() - pageSideInset * 2).coerceAtLeast(touchMin).let { EinkAnchoredMenuWidth.coerceAtMost(it) }
        }
    } else {
        EinkAnchoredMenuWidth
    }
}

@Composable
internal fun DevEinkAnchoredMenuBody(
    modifier: Modifier,
    surfaceStyle: SurfaceStyle,
    fixedHeight: Boolean,
    menuWidth: Dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val flatStyle = surfaceStyle.withoutOuterShadows().copy(elevation = 0.dp)
    if (fixedHeight) {
        Column(
            modifier = modifier
                .size(width = menuWidth, height = EinkAnchoredMenuMaxHeight)
                .surface(flatStyle, RectangleShape, hazeState = null),
            content = content,
        )
    } else {
        Column(
            modifier = modifier
                .width(menuWidth)
                .heightIn(max = EinkAnchoredMenuMaxHeight)
                .surface(flatStyle, RectangleShape, hazeState = null)
                .verticalScroll(rememberScrollState()),
            content = content,
        )
    }
}

@Composable
internal fun DevEinkAppPopoverImpl(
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
            if (interceptOutsideTouch) DevEinkPopoverScrim(onDismiss = currentDismiss)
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
            if (interceptOutsideTouch) DevEinkPopoverScrim(onDismiss = currentDismiss)
        }
        content()
    }
}

@Composable
private fun DevEinkPopoverScrim(onDismiss: () -> Unit) {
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

/**
 * 电子墨水 0ms 瞬切弹层：严格 0dp 直角 `RectangleShape`、零外阴影、零模糊、零补间动画。
 */
@Composable
internal fun DevEinkMorphPopupImpl(
    expanded: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier,
    alignment: MorphPopupAlignment,
    preferAbove: Boolean,
    hideAnchorWhileOpen: Boolean,
    @Suppress("UNUSED_PARAMETER") cornerRadius: Dp,
    maxWidth: Dp,
    intrinsicWidth: Boolean,
    surfaceStyle: SurfaceStyle?,
    anchorRectOverride: Rect?,
    anchor: @Composable () -> Unit,
    menuContent: @Composable ColumnScope.() -> Unit,
) {
    val resolvedMaxWidth = if (maxWidth == Dp.Unspecified) EinkMorphPopupMaxWidth else maxWidth
    val overlayHost = LocalMorphOverlay.current
    val isForeground = LocalNavForeground.current
    val overlayKey = remember { Any() }
    var anchorInHost by remember { mutableStateOf(Rect.Zero) }
    var contentSize by remember { mutableStateOf(IntSize.Zero) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    val overlayVisible = expanded && isForeground
    val ready = overlayVisible && contentSize.width > 0 && viewport.width > 0

    LaunchedEffect(expanded, isForeground) {
        if (!isForeground) {
            contentSize = IntSize.Zero
            if (expanded) onDismiss()
        } else if (!expanded) {
            contentSize = IntSize.Zero
        }
    }
    if (overlayVisible && LocalOnBackPressedDispatcherOwner.current != null) BackHandler(onBack = onDismiss)

    val overlayComposable: @Composable () -> Unit = {
        val anchorStage = when {
            anchorRectOverride != null && anchorRectOverride.width > 0f && anchorRectOverride.height > 0f ->
                overlayHost?.rootRectInHost(anchorRectOverride) ?: anchorRectOverride
            anchorInHost.width > 0f && anchorInHost.height > 0f -> anchorInHost
            else -> Rect(anchorInHost.left, anchorInHost.top, anchorInHost.left + 1f, anchorInHost.top + 1f)
        }
        DevEinkMorphOverlayStage(
            ready, anchorStage, contentSize, viewport, alignment, preferAbove,
            resolvedMaxWidth, intrinsicWidth, surfaceStyle,
            { viewport = it }, { contentSize = it }, onDismiss, menuContent,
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
                .graphicsLayer { alpha = if (hideAnchorWhileOpen && ready) 0f else 1f },
        ) { anchor() }
        if (overlayHost == null && overlayVisible) {
            Popup(FullScreenPopupProvider, onDismissRequest = onDismiss, properties = FallbackPopupProperties) {
                overlayComposable()
            }
        }
    }
}

@Composable
private fun DevEinkMorphOverlayStage(
    ready: Boolean,
    anchor: Rect,
    contentSize: IntSize,
    viewport: IntSize,
    alignment: MorphPopupAlignment,
    preferAbove: Boolean,
    maxWidth: Dp,
    intrinsicWidth: Boolean,
    surfaceStyle: SurfaceStyle?,
    onViewportMeasured: (IntSize) -> Unit,
    onContentMeasured: (IntSize) -> Unit,
    onDismiss: () -> Unit,
    menuContent: @Composable ColumnScope.() -> Unit,
) {
    val density = LocalDensity.current
    val baselines = MaterialTheme.mioBaselines
    val imeBottomPx = WindowInsets.ime.getBottom(density).toFloat()
    val marginPx = with(density) { baselines.viewportEdgeGap.toPx() }
    val gapPx = with(density) { baselines.anchorGap.toPx() }
    val effectiveMaxWidth = if (viewport.width > 0) {
        minOf(maxWidth, with(density) { (viewport.width - marginPx * 2f).coerceAtLeast(EinkMorphPopupMinWidth.toPx()).toDp() })
    } else {
        maxWidth
    }
    val resolvedSurface = (surfaceStyle ?: LocalSurfaceEngine.current.surface(SurfaceSlot.DialogSurface, null))
        .withoutOuterShadows()
        .copy(elevation = 0.dp)
    val clipRectPath = remember { Path() }

    val target = remember(ready, anchor, contentSize, viewport, alignment, marginPx, gapPx, imeBottomPx, preferAbove) {
        if (!ready) Rect.Zero
        else computeMorphPopupTargetRect(anchor, contentSize, viewport, marginPx, gapPx, alignment, imeBottomPx, preferAbove)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged(onViewportMeasured)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
    ) {
        if (ready) {
            Box(
                modifier = Modifier
                    .offset { IntOffset(target.left.roundToInt(), target.top.roundToInt()) }
                    .size(with(density) { target.width.toDp() }, with(density) { target.height.toDp() })
                    .surface(resolvedSurface, RectangleShape, hazeState = null),
            )
        }
        Column(
            modifier = Modifier
                .offset { IntOffset(target.left.roundToInt(), target.top.roundToInt()) }
                .let { if (intrinsicWidth) it.width(IntrinsicSize.Max) else it }
                .widthIn(min = EinkMorphPopupMinWidth, max = effectiveMaxWidth)
                .onSizeChanged(onContentMeasured)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .drawWithContent {
                    if (ready) {
                        clipRectPath.rewind()
                        clipRectPath.addRect(Rect(0f, 0f, size.width, size.height))
                        clipPath(clipRectPath) { this@drawWithContent.drawContent() }
                    }
                }
                .graphicsLayer { alpha = if (ready) 1f else 0f },
            content = menuContent,
        )
    }
}
