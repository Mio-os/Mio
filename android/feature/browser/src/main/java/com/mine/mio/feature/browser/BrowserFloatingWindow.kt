package com.mine.mio.feature.browser

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.safeContent
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import com.mine.mio.core.browser.BrowserPanelState
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.pageCanvasSurface
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import kotlin.math.ceil
import kotlin.math.roundToInt

private val CornerArcStrokeWidth = 2.dp
private val CornerArcInset = 5.dp

private val TopDockOffset = 56.dp
private val EndDockOffset = 12.dp
private val FullScreenCorner = 0.dp
private const val PendingCollapseAlpha = .72f

/**
 * 外层自由小窗宿主：
 * - 小窗顶部居中裸三点控制区（拖窗 + 长按全屏/最小化/关闭 + AI 操控中依次循环呼吸）；
 * - 内层 Chrome 工具栏/菜单/标签页全走 1:1 原生屏幕 dp，仅网页视口在小窗态按比例缩放；
 * - 透明底边/下角 1:1 根坐标缩放触带 + 底角极细弧线缩放暗示。
 */
@Composable
internal fun BrowserFloatingWindow(
    state: BrowserPanelState,
    actions: BrowserWindowActions,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val safeInsets = WindowInsets.safeContent
    val keyboardPx = WindowInsets.ime.getBottom(density).toFloat()
    BoxWithConstraints(modifier.fillMaxSize().clipToBounds()) {
        val full = BrowserWindowSize(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        if (full.width < 1f || full.height < 1f) return@BoxWithConstraints
        val safe = browserSafeBounds(
            full,
            safeInsets.getLeft(density, direction).toFloat(),
            safeInsets.getTop(density).toFloat(),
            safeInsets.getRight(density, direction).toFloat(),
            safeInsets.getBottom(density).toFloat(),
        )
        val initialTop = safe.y + with(density) { TopDockOffset.toPx() }
        val initialEnd = with(density) { EndDockOffset.toPx() }
        val window = rememberSaveable(saver = BrowserWindowState.Saver) {
            BrowserWindowState(BrowserWindowGeometry.initial(full, topMargin = initialTop, endMargin = initialEnd))
        }
        LaunchedEffect(state.revealSequence) {
            if (state.revealSequence > 0L) {
                if (window.geometry.mode == BrowserWindowMode.Minimized) {
                    window.geometry = window.geometry.restore()
                }
                window.page = BrowserWindowPage.Web
                window.dismissOverlays()
            }
        }
        BrowserWindowLayer(state, actions, window, full, safe, keyboardPx)
    }
}

@Composable
private fun BrowserWindowLayer(
    state: BrowserPanelState,
    actions: BrowserWindowActions,
    window: BrowserWindowState,
    full: BrowserWindowSize,
    safe: BrowserWindowBounds,
    keyboardPx: Float,
) {
    val density = LocalDensity.current
    val title = stringResource(R.string.browser_title)
    val labelMedLine = MaterialTheme.typography.labelMedium.lineHeight
    val labelSmallLine = MaterialTheme.typography.labelSmall.lineHeight
    val capsuleHeightDp = with(density) {
        val textPx = (if (labelMedLine.isSpecified) ceil(labelMedLine.toPx()) else 0f) +
            (if (labelSmallLine.isSpecified) ceil(labelSmallLine.toPx()) else 0f)
        maxOf(BrowserTouchTarget, textPx.toDp() + Dimens.spacingM)
    }
    val capsule = with(density) { BrowserWindowSize(BrowserWindowDimens.capsuleWidth.toPx(), capsuleHeightDp.toPx()) }
    val overhangPx = with(density) { BrowserWindowDimens.resizeOuterOverhang.toPx() }
    val maximized = window.geometry.mode == BrowserWindowMode.Maximized
    val minimized = window.geometry.mode == BrowserWindowMode.Minimized
    LaunchedEffect(minimized) { actions.onVisibleChange(!minimized) }

    val placement = animatedBrowserPlacement(window, full, keyboardPx, safe.y)
    val update: (BrowserWindowGeometry) -> Unit = { next ->
        window.geometry = next
        if (next.mode == BrowserWindowMode.Minimized) {
            window.manipulating = false
            window.dismissOverlays()
            window.page = BrowserWindowPage.Web
            actions.onStopPicking()
        }
    }
    val toggleMaximize = {
        window.dismissOverlays()
        window.geometry = window.geometry.toggleMaximized()
    }
    val minimize = { update(window.geometry.minimize(full)) }
    val settleResize = { update(window.geometry.settleResize(full)) }

    BackHandler(!minimized && LocalNavForeground.current && (window.editingUrl || keyboardPx <= 0f)) {
        when {
            window.editingUrl -> window.editingUrl = false
            window.overflowMenuOpen -> window.overflowMenuOpen = false
            window.topMenuExpanded -> window.topMenuExpanded = false
            window.targetsSheetOpen -> window.targetsSheetOpen = false
            window.page != BrowserWindowPage.Web -> window.page = BrowserWindowPage.Web
            state.canGoBack -> actions.onBack()
            maximized -> toggleMaximize()
            else -> minimize()
        }
    }

    OuterFloatingFrame(
        state = state,
        placement = placement,
        overhangPx = if (maximized) 0f else overhangPx,
        maximized = maximized,
        visible = !minimized,
        pendingCollapse = window.geometry.pendingCollapse,
        title = title,
        window = window,
        area = full,
        onToggleMaximize = toggleMaximize,
        onMinimize = minimize,
        onClose = actions.onClose,
        onMoveFrom = { anchor, dx, dy -> update(anchor.moveFrom(dx, dy, full)) },
        onResizeBottom = { anchor, totalDy -> update(anchor.resizeBottomFrom(totalDy, full)) },
        onResizeCorner = { anchor, dx, dy, left -> update(anchor.resizeCornerFrom(dx, dy, left, full)) },
        onResizeEnd = settleResize,
    ) {
        BrowserWindowContent(
            state = state,
            window = window,
            actions = actions,
            host = full,
            logicalViewport = placement.viewport,
            visible = !minimized,
            onToggleMaximize = toggleMaximize,
            onMinimize = minimize,
        )
    }
    if (minimized) BrowserWindowCapsule(state, window, safe, capsule)
}

@Composable
private fun OuterFloatingFrame(
    state: BrowserPanelState,
    placement: BrowserWindowPlacementState,
    overhangPx: Float,
    maximized: Boolean,
    visible: Boolean,
    pendingCollapse: Boolean,
    title: String,
    window: BrowserWindowState,
    area: BrowserWindowSize,
    onToggleMaximize: () -> Unit,
    onMinimize: () -> Unit,
    onClose: () -> Unit,
    onMoveFrom: (BrowserWindowGeometry, Float, Float) -> Unit,
    onResizeBottom: (BrowserWindowGeometry, Float) -> Unit,
    onResizeCorner: (BrowserWindowGeometry, Float, Float, Boolean) -> Unit,
    onResizeEnd: () -> Unit,
    content: @Composable () -> Unit,
) {
    val shape = MaterialTheme.mioShapes.shapeFor(if (maximized) FullScreenCorner else BrowserWindowDimens.corner)
    val engine = LocalSurfaceEngine.current
    val windowSurface = if (maximized) {
        pageCanvasSurface(engine.pageCanvasColor())
    } else {
        engine.surface(SurfaceSlot.DialogSurface, null)
    }
    val cardW = placement.width.roundToInt().coerceAtLeast(1)
    val cardH = placement.height.roundToInt().coerceAtLeast(1)
    val totalH = (cardH + overhangPx.roundToInt()).coerceAtLeast(cardH)
    val hostMod = if (visible) {
        Modifier
            .offset { IntOffset(placement.x.roundToInt(), placement.y.roundToInt()) }
            .graphicsLayer { alpha = if (pendingCollapse) PendingCollapseAlpha else 1f }
            .semantics { paneTitle = title }
    } else {
        Modifier
            .graphicsLayer { alpha = 0f; clip = true }
            .clearAndSetSemantics { }
    }
    Layout(
        modifier = hostMod,
        content = {
            Box(
                modifier = Modifier.surface(windowSurface, shape, hazeState = null),
                propagateMinConstraints = true,
            ) {
                CompositionLocalProvider(LocalContentColor provides MaterialTheme.styleColors.colorScheme.onSurface) {
                    Box(Modifier.fillMaxSize().clip(shape)) {
                        content()
                        if (!maximized) {
                            FloatingCornerArcHint(left = true, modifier = Modifier.align(Alignment.BottomStart))
                            FloatingCornerArcHint(left = false, modifier = Modifier.align(Alignment.BottomEnd))
                        }
                        if (!maximized && window.topMenuExpanded) {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .clickable(remember { MutableInteractionSource() }, indication = null) {
                                        window.topMenuExpanded = false
                                    },
                            )
                        }
                        BrowserTopControlPill(
                            state = state,
                            window = window,
                            area = area,
                            scale = placement.scale,
                            maximized = maximized,
                            onToggleMaximize = onToggleMaximize,
                            onMinimize = onMinimize,
                            onClose = onClose,
                            onMoveFrom = onMoveFrom,
                            modifier = Modifier.align(Alignment.TopCenter),
                        )
                    }
                }
            }
            if (!maximized) {
                BottomResizeOverlay(window, onResizeBottom, onResizeCorner, onResizeEnd)
            }
        },
    ) { measurables, _ ->
        val card = measurables[0].measure(Constraints.fixed(cardW, cardH))
        val strip = measurables.getOrNull(1)?.measure(Constraints.fixed(cardW, BrowserWindowDimens.resizeStripHeight.roundToPx()))
        layout(if (visible) cardW else 0, if (visible) totalH else 0) {
            card.place(0, 0)
            strip?.place(0, totalH - strip.height)
        }
    }
}

@Composable
private fun FloatingCornerArcHint(left: Boolean, modifier: Modifier = Modifier) {
    val arcColor = MaterialTheme.styleColors.colorScheme.onSurfaceVariant.copy(alpha = 0.28f)
    Canvas(modifier.size(BrowserWindowDimens.cornerArcSize)) {
        val strokePx = CornerArcStrokeWidth.toPx()
        val inset = CornerArcInset.toPx()
        val diameter = (size.minDimension - inset) * 1.45f
        val topLeft = if (left) {
            Offset(inset, size.height - inset - diameter)
        } else {
            Offset(size.width - inset - diameter, size.height - inset - diameter)
        }
        drawArc(
            color = arcColor,
            startAngle = if (left) 104f else 14f,
            sweepAngle = 62f,
            useCenter = false,
            topLeft = topLeft,
            size = Size(diameter, diameter),
            style = Stroke(width = strokePx, cap = StrokeCap.Round),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun BrowserFloatingWindowPreview() {
    MioTheme {
        BrowserFloatingWindow(
            state = BrowserPanelState("preview", null, "https://github.com/octocat/Hello-World"),
            actions = BrowserWindowActions(),
        )
    }
}
