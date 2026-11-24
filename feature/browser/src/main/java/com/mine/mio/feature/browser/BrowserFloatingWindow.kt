package com.mine.mio.feature.browser

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.safeContent
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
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
import com.mine.mio.core.browser.BrowserPanelState
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.theme.MioTheme
import kotlin.math.roundToInt

private val TopDockOffset = 56.dp
private val EndDockOffset = 12.dp
private val FullScreenCorner = 0.dp
private const val PendingCollapseAlpha = .72f

// 外层自由小窗宿主（第二层封装）：零顶部实体杠（顶部漂浮三点胶囊仅控全屏/最小化/关闭 + 拖窗），
// 透明底边/下角缩放带全走根坐标 1:1 跟手，网址输入独立 1:1 浮层不随小窗缩放。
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
                window.topMenuExpanded = false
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
    val capsule = with(density) { BrowserWindowSize(BrowserWindowDimens.capsuleWidth.toPx(), BrowserTouchTarget.toPx()) }
    val overhangPx = with(density) { BrowserWindowDimens.resizeOuterOverhang.toPx() }
    val maximized = window.geometry.mode == BrowserWindowMode.Maximized
    val minimized = window.geometry.mode == BrowserWindowMode.Minimized
    LaunchedEffect(minimized) { actions.onVisibleChange(!minimized) }

    val placement = animatedBrowserPlacement(window, full, keyboardPx, safe.y)
    val update: (BrowserWindowGeometry) -> Unit = { next ->
        window.geometry = next
        if (next.mode == BrowserWindowMode.Minimized) {
            window.manipulating = false
            window.editingUrl = false
            window.topMenuExpanded = false
            window.page = BrowserWindowPage.Web
            actions.onStopPicking()
        }
    }
    val minimize = { update(window.geometry.minimize(full)) }
    val settleResize = { update(window.geometry.settleResize(full)) }

    BackHandler(!minimized && LocalNavForeground.current && (window.editingUrl || keyboardPx <= 0f)) {
        when {
            window.editingUrl -> window.editingUrl = false
            window.topMenuExpanded -> window.topMenuExpanded = false
            window.page != BrowserWindowPage.Web -> window.page = BrowserWindowPage.Web
            state.canGoBack -> actions.onBack()
            maximized -> window.geometry = window.geometry.toggleMaximized()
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
        onToggleMaximize = { window.geometry = window.geometry.toggleMaximized() },
        onMinimize = minimize,
        onClose = actions.onClose,
        onMoveFrom = { anchor, dx, dy -> update(anchor.moveFrom(dx, dy, full)) },
        onResizeBottom = { anchor, totalDy -> update(anchor.resizeBottomFrom(totalDy, full)) },
        onResizeCorner = { anchor, dx, dy, left -> update(anchor.resizeCornerFrom(dx, dy, left, full)) },
        onResizeEnd = settleResize,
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
                host = full,
                visible = !minimized,
            )
        }
    }
    if (!minimized && window.editingUrl) {
        BrowserAddressOverlay(
            initialUrl = state.url,
            onSubmit = { url ->
                window.editingUrl = false
                window.page = BrowserWindowPage.Web
                actions.onNavigate(url)
            },
            onDismiss = { window.editingUrl = false },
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
    scaledContent: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(if (maximized) FullScreenCorner else BrowserWindowDimens.corner)
    val border = if (maximized) null else BorderStroke(BrowserWindowDimens.border, MaterialTheme.colorScheme.outlineVariant)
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
            Surface(
                shape = shape,
                color = MaterialTheme.colorScheme.surface,
                border = border,
                shadowElevation = if (maximized) 0.dp else BrowserWindowDimens.shadow,
            ) {
                Box(Modifier.fillMaxSize()) {
                    scaledContent()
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
