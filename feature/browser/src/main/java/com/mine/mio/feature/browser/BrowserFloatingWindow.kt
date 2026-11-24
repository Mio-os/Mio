package com.mine.mio.feature.browser

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.safeContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.mine.mio.core.browser.BrowserPanelState
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.theme.MioTheme
import kotlin.math.roundToInt

// 真浏览器浮窗/全屏宿主：全屏铺满、小窗按独立比例真实重排、最小化保活收胶囊；系统返回键优先网页后退。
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
        val window = rememberSaveable(saver = BrowserWindowState.Saver) {
            BrowserWindowState(BrowserWindowGeometry.initial(full))
        }
        // 从右上角后台中心点「浏览器」唤出：若当前处于最小化则立即展开并直达当前活跃页；空白新标签自动聚焦地址栏。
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
        val safe = browserSafeBounds(
            full,
            safeInsets.getLeft(density, direction).toFloat(),
            safeInsets.getTop(density).toFloat(),
            safeInsets.getRight(density, direction).toFloat(),
            safeInsets.getBottom(density).toFloat(),
        )
        BrowserWindowLayer(state, actions, window, area, safe, keyboard > 0)
    }
}

@Composable
private fun BrowserWindowLayer(
    state: BrowserPanelState,
    actions: BrowserWindowActions,
    window: BrowserWindowState,
    area: BrowserWindowSize,
    safe: BrowserWindowBounds,
    keyboardVisible: Boolean,
) {
    val density = LocalDensity.current
    val title = stringResource(R.string.browser_title)
    val capsule = with(density) { BrowserWindowSize(BrowserWindowDimens.capsuleWidth.toPx(), BrowserTouchTarget.toPx()) }
    val minimized = window.geometry.mode == BrowserWindowMode.Minimized
    LaunchedEffect(minimized) { actions.onVisibleChange(!minimized) }

    val bounds = animatedBrowserBounds(window, area, keyboardVisible)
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
    val resize: (Float, Float) -> Unit = { dx, dy -> update(window.geometry.resize(dx, dy, area)) }

    BackHandler(!minimized && LocalNavForeground.current && !keyboardVisible) {
        when {
            window.editingUrl -> window.editingUrl = false
            window.page != BrowserWindowPage.Web -> window.page = BrowserWindowPage.Web
            state.canGoBack -> actions.onBack()
            window.geometry.mode == BrowserWindowMode.Maximized -> window.geometry = window.geometry.toggleMaximized()
            else -> minimize()
        }
    }

    KeepAliveWindowHost(
        bounds = bounds,
        visible = !minimized,
        title = title,
    ) {
        BrowserWindowContent(
            state = state,
            window = window,
            actions = actions,
            area = area,
            visible = !minimized,
            onMinimize = minimize,
            onResize = resize,
        )
    }
    if (minimized) BrowserWindowCapsule(state, window, safe, capsule)
}

// 最小化时保持 WebView 挂载与原尺寸测量（不重载），但向父布局上报 0×0 占位，绝不挡住底层聊天触摸。
@Composable
private fun KeepAliveWindowHost(
    bounds: BrowserWindowBounds,
    visible: Boolean,
    title: String,
    content: @Composable () -> Unit,
) {
    val mod = if (visible) {
        Modifier
            .offset { IntOffset(bounds.x.roundToInt(), bounds.y.roundToInt()) }
            .semantics { paneTitle = title }
    } else {
        Modifier
            .graphicsLayer { alpha = 0f; clip = true }
            .clearAndSetSemantics { }
    }
    Layout(content = content, modifier = mod) { measurables, _ ->
        val w = bounds.width.roundToInt().coerceAtLeast(1)
        val h = bounds.height.roundToInt().coerceAtLeast(1)
        val placeable = measurables.single().measure(Constraints.fixed(w, h))
        layout(if (visible) w else 0, if (visible) h else 0) {
            placeable.place(0, 0)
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
