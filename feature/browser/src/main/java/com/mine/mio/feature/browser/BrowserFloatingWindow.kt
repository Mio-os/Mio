package com.mine.mio.feature.browser

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.safeContent
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.mine.mio.core.browser.BrowserPanelState
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.theme.MioTheme
import kotlin.math.roundToInt

private val TopDockOffset = 56.dp
private val EndDockOffset = 12.dp
private val FullScreenCorner = 0.dp

// 外层自由小窗宿主（第二层封装）：按固定逻辑视口等比缩放内层浏览器整窗，外挂非缩放顶边拖柄与底边/下角缩放带。
@Composable
internal fun BrowserFloatingWindow(
    state: BrowserPanelState,
    actions: BrowserWindowActions,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val safeInsets = WindowInsets.safeContent
    val keyboard = WindowInsets.ime.getBottom(density)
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
                if (state.url.isBlank()) window.editingUrl = true
            }
        }
        val area = full.copy(height = (full.height - keyboard).coerceAtLeast(1f))
        BrowserWindowLayer(state, actions, window, area, full, safe, keyboard > 0)
    }
}

@Composable
private fun BrowserWindowLayer(
    state: BrowserPanelState,
    actions: BrowserWindowActions,
    window: BrowserWindowState,
    area: BrowserWindowSize,
    host: BrowserWindowSize,
    safe: BrowserWindowBounds,
    keyboardVisible: Boolean,
) {
    val density = LocalDensity.current
    val title = stringResource(R.string.browser_title)
    val capsule = with(density) { BrowserWindowSize(BrowserWindowDimens.capsuleWidth.toPx(), BrowserTouchTarget.toPx()) }
    val maximized = window.geometry.mode == BrowserWindowMode.Maximized
    val minimized = window.geometry.mode == BrowserWindowMode.Minimized
    val chromeHeight = if (maximized) 0f else with(density) {
        (BrowserWindowDimens.outerDragBarHeight + BrowserWindowDimens.outerResizeBarHeight).toPx()
    }
    LaunchedEffect(minimized) { actions.onVisibleChange(!minimized) }

    val placement = animatedBrowserPlacement(window, area, chromeHeight, keyboardVisible)
    val update: (BrowserWindowGeometry) -> Unit = { next ->
        window.geometry = next
        if (next.mode == BrowserWindowMode.Minimized) {
            window.manipulating = false
            window.editingUrl = false
            window.page = BrowserWindowPage.Web
            actions.onStopPicking()
        }
    }
    val minimize = { update(window.geometry.minimize(area, chromeHeight)) }
    val moveBy: (Float, Float) -> Unit = { dx, dy -> update(window.geometry.move(dx, dy, area, chromeHeight)) }
    val resizeBottom: (Float) -> Unit = { dy -> update(window.geometry.resizeBottom(dy, area, chromeHeight)) }
    val resizeCorner: (Float, Float, Boolean) -> Unit = { dx, dy, left ->
        update(window.geometry.resizeCorner(dx, dy, left, area, chromeHeight))
    }

    BackHandler(!minimized && LocalNavForeground.current && !keyboardVisible) {
        when {
            window.editingUrl -> window.editingUrl = false
            window.page != BrowserWindowPage.Web -> window.page = BrowserWindowPage.Web
            state.canGoBack -> actions.onBack()
            maximized -> window.geometry = window.geometry.toggleMaximized()
            else -> minimize()
        }
    }

    OuterFloatingFrame(
        placement = placement,
        chromeHeight = chromeHeight,
        maximized = maximized,
        visible = !minimized,
        title = title,
        window = window,
        onMove = moveBy,
        onResizeBottom = resizeBottom,
        onResizeCorner = resizeCorner,
    ) {
        BrowserScaledLayout(
            viewport = placement.viewport,
            scale = placement.scale,
            visible = !minimized,
        ) {
            BrowserWindowContent(
                state = state,
                window = window,
                actions = actions,
                area = area,
                host = host,
                chromeHeight = chromeHeight,
                scale = placement.scale,
                visible = !minimized,
                onMinimize = minimize,
                onMove = moveBy,
            )
        }
    }
    if (minimized) BrowserWindowCapsule(state, window, safe, capsule)
}

@Composable
private fun OuterFloatingFrame(
    placement: BrowserWindowPlacementState,
    chromeHeight: Float,
    maximized: Boolean,
    visible: Boolean,
    title: String,
    window: BrowserWindowState,
    onMove: (Float, Float) -> Unit,
    onResizeBottom: (Float) -> Unit,
    onResizeCorner: (Float, Float, Boolean) -> Unit,
    scaledContent: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(if (maximized) FullScreenCorner else BrowserWindowDimens.corner)
    val border = if (maximized) null else BorderStroke(BrowserWindowDimens.border, MaterialTheme.colorScheme.outlineVariant)
    val outerW = placement.width.roundToInt().coerceAtLeast(1)
    val outerH = (placement.height + if (maximized) 0f else chromeHeight).roundToInt().coerceAtLeast(1)
    val hostMod = if (visible) {
        Modifier
            .offset { IntOffset(placement.x.roundToInt(), placement.y.roundToInt()) }
            .semantics { paneTitle = title }
    } else {
        Modifier
            .graphicsLayer { alpha = 0f; clip = true }
            .clearAndSetSemantics { }
    }
    Layout(
        modifier = hostMod,
        content = {
            Surface(
                shape = shape,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = border,
                shadowElevation = if (maximized) 0.dp else BrowserWindowDimens.shadow,
                modifier = Modifier.fillMaxSize(),
            ) {
                Column(Modifier.fillMaxSize()) {
                    if (!maximized) OuterDragBar(window, onMove)
                    Box(Modifier.weight(1f).fillMaxWidth()) { scaledContent() }
                    if (!maximized) OuterResizeBar(window, onResizeBottom, onResizeCorner)
                }
            }
        },
    ) { measurables, _ ->
        val placeable = measurables.single().measure(Constraints.fixed(outerW, outerH))
        layout(if (visible) outerW else 0, if (visible) outerH else 0) {
            placeable.place(0, 0)
        }
    }
}

// 顶边独立拖柄（非缩放屏像素）：按住自由移动整个浮窗，永不与地址栏冲突。
@Composable
private fun OuterDragBar(window: BrowserWindowState, onMove: (Float, Float) -> Unit) {
    val desc = stringResource(R.string.browser_window_drag)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(BrowserWindowDimens.outerDragBarHeight)
            .browserWindowDrag(window) { delta -> onMove(delta.x, delta.y) }
            .semantics { contentDescription = desc },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(BrowserWindowDimens.handlePillWidth, BrowserWindowDimens.handlePillHeight)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .36f)),
        )
    }
}

// 底边独立缩放带（非缩放屏像素，含左右下角 + 整条底边）：无论缩多小都完整可摸，永不被底栏按钮挤出。
@Composable
private fun OuterResizeBar(
    window: BrowserWindowState,
    onResizeBottom: (Float) -> Unit,
    onResizeCorner: (Float, Float, Boolean) -> Unit,
) {
    val desc = stringResource(R.string.browser_window_resize)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(BrowserWindowDimens.outerResizeBarHeight)
            .semantics { contentDescription = desc },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(BrowserWindowDimens.cornerResizeWidth)
                .fillMaxHeight()
                .browserWindowDrag(window) { delta -> onResizeCorner(delta.x, delta.y, true) },
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .browserWindowDrag(window) { delta -> onResizeBottom(delta.y) },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(BrowserWindowDimens.handlePillWidth, 3.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .28f)),
            )
        }
        Box(
            Modifier
                .width(BrowserWindowDimens.cornerResizeWidth)
                .fillMaxHeight()
                .browserWindowDrag(window) { delta -> onResizeCorner(delta.x, delta.y, false) },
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
