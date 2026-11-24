package com.mine.mio.feature.browser

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeContent
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
private const val PendingCollapseAlpha = .72f

// 外层自由小窗宿主（第二层封装）：零额外上下实体框，直接对内层浏览器整窗等比缩放；
// 底部与左右下角叠透明边缘缩放带，全走根坐标快照拖动（1:1 绝对跟手），松手才结算收胶囊。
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
    val overhangPx = with(density) { BrowserWindowDimens.resizeOuterOverhang.toPx() }
    val maximized = window.geometry.mode == BrowserWindowMode.Maximized
    val minimized = window.geometry.mode == BrowserWindowMode.Minimized
    LaunchedEffect(minimized) { actions.onVisibleChange(!minimized) }

    val placement = animatedBrowserPlacement(window, area, keyboardVisible)
    val update: (BrowserWindowGeometry) -> Unit = { next ->
        window.geometry = next
        if (next.mode == BrowserWindowMode.Minimized) {
            window.manipulating = false
            window.editingUrl = false
            window.page = BrowserWindowPage.Web
            actions.onStopPicking()
        }
    }
    val minimize = { update(window.geometry.minimize(area)) }
    val settleResize = { update(window.geometry.settleResize(area)) }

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
        overhangPx = if (maximized) 0f else overhangPx,
        maximized = maximized,
        visible = !minimized,
        pendingCollapse = window.geometry.pendingCollapse,
        title = title,
        window = window,
        onResizeBottom = { anchor, totalDy -> update(anchor.resizeBottomFrom(totalDy, area)) },
        onResizeCorner = { anchor, dx, dy, left -> update(anchor.resizeCornerFrom(dx, dy, left, area)) },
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
                area = area,
                host = host,
                visible = !minimized,
                onMinimize = minimize,
                onMoveFrom = { anchor, dx, dy -> update(anchor.moveFrom(dx, dy, area)) },
            )
        }
    }
    if (minimized) BrowserWindowCapsule(state, window, safe, capsule)
}

// 零额外视觉高度的浮窗外框：卡片本身严守 placement.width × placement.height；
// 小窗底边向下透明外扩 10dp 承载边缘缩放触区，不新增任何实体底栏、不遮挡内层底栏 5 键。
@Composable
private fun OuterFloatingFrame(
    placement: BrowserWindowPlacementState,
    overhangPx: Float,
    maximized: Boolean,
    visible: Boolean,
    pendingCollapse: Boolean,
    title: String,
    window: BrowserWindowState,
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
                    if (!maximized) {
                        Box(
                            Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 3.dp)
                                .size(BrowserWindowDimens.topGripWidth, BrowserWindowDimens.topGripHeight)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .32f)),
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

// 透明边缘缩放覆盖层（非缩放屏像素，跨卡片底缘 8dp + 卡片外沿下方 10dp）：
// 全部采用 browserRootDrag（根坐标总位移），拖动途中绝不中断手势、缩到最小不松手往下滑立刻丝滑放大。
@Composable
private fun BottomResizeOverlay(
    window: BrowserWindowState,
    onResizeBottom: (BrowserWindowGeometry, Float) -> Unit,
    onResizeCorner: (BrowserWindowGeometry, Float, Float, Boolean) -> Unit,
    onResizeEnd: () -> Unit,
) {
    val desc = stringResource(R.string.browser_window_resize)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(BrowserWindowDimens.resizeStripHeight)
            .semantics { contentDescription = desc },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(BrowserWindowDimens.cornerResizeWidth)
                .fillMaxHeight()
                .browserRootDrag(
                    window = window,
                    key = "bl",
                    onDrag = { anchor, total -> onResizeCorner(anchor, total.x, total.y, true) },
                    onEnd = onResizeEnd,
                ),
        )
        Box(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .browserRootDrag(
                    window = window,
                    key = "b",
                    onDrag = { anchor, total -> onResizeBottom(anchor, total.y) },
                    onEnd = onResizeEnd,
                ),
        )
        Box(
            Modifier
                .width(BrowserWindowDimens.cornerResizeWidth)
                .fillMaxHeight()
                .browserRootDrag(
                    window = window,
                    key = "br",
                    onDrag = { anchor, total -> onResizeCorner(anchor, total.x, total.y, false) },
                    onEnd = onResizeEnd,
                ),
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
