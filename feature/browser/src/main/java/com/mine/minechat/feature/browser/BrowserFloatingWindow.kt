package com.mine.minechat.feature.browser

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.safeContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import com.mine.minechat.core.browser.BrowserPanelState
import com.mine.minechat.core.designsystem.component.LocalNavForeground
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import kotlin.math.roundToInt

@Composable
internal fun BrowserFloatingWindow(state: BrowserPanelState, actions: BrowserWindowActions, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val insets = WindowInsets.safeContent
    val keyboard = WindowInsets.ime.getBottom(density)
    BoxWithConstraints(modifier.fillMaxSize().clipToBounds()) {
        val full = BrowserWindowSize(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        if (full.width < 1f || full.height < 1f) return@BoxWithConstraints
        val window = rememberSaveable(state.sessionId, state.view, saver = BrowserWindowState.Saver) {
            BrowserWindowState(BrowserWindowGeometry.initial(full))
        }
        val area = full.copy(height = (full.height - keyboard).coerceAtLeast(1f))
        val safe = browserSafeBounds(full, insets.getLeft(density, direction).toFloat(), insets.getTop(density).toFloat(),
            insets.getRight(density, direction).toFloat(), insets.getBottom(density).toFloat())
        BrowserWindowLayer(state, actions, window, area, safe, keyboard > 0)
    }
}

@Composable
private fun BrowserWindowLayer(
    state: BrowserPanelState, actions: BrowserWindowActions, window: BrowserWindowState,
    area: BrowserWindowSize, safe: BrowserWindowBounds, keyboardVisible: Boolean,
) {
    val density = LocalDensity.current
    val title = stringResource(R.string.browser_title)
    val capsule = with(density) { BrowserWindowSize(BrowserWindowDimens.capsuleWidth.toPx(), BrowserTouchTarget.toPx()) }
    val minimized = window.geometry.mode == BrowserWindowMode.Minimized
    val pose = animatedBrowserPose(window, area, keyboardVisible)
    val viewport = window.geometry.viewport
    val page = BrowserWindowBounds(pose.x, pose.y, viewport.width * pose.scale, viewport.height * pose.scale)
    val touch = with(density) { BrowserTouchTarget.toPx() }
    val controls = browserControlBounds(page, safe, touch, with(density) { BrowserWindowDimens.edge.toPx() })
    val update: (BrowserWindowGeometry) -> Unit = { next ->
        window.geometry = next
        if (next.mode == BrowserWindowMode.Minimized) {
            window.manipulating = false
            window.page = BrowserWindowPage.Web
            actions.onStopPicking()
        }
    }
    val minimize = { update(window.geometry.minimize(area)) }
    val resize: (Float, Float) -> Unit = { dx, dy -> update(window.geometry.resize(dx, dy, area)) }
    BackHandler(!minimized && LocalNavForeground.current && !keyboardVisible) {
        if (window.page != BrowserWindowPage.Web) window.page = BrowserWindowPage.Web
        else if (window.geometry.mode == BrowserWindowMode.Maximized) window.geometry = window.geometry.toggleMaximized()
        else minimize()
    }
    val toolsPadding = with(density) {
        PaddingValues(top = ((controls.y + touch - page.y).coerceAtLeast(0f) / pose.scale).toDp(),
            bottom = ((page.bottom - controls.bottom + touch).coerceAtLeast(0f) / pose.scale).toDp())
    }
    BrowserScaledLayout(viewport, pose.scale, !minimized,
        Modifier.offset { IntOffset(pose.x.roundToInt(), pose.y.roundToInt()) }.semantics { paneTitle = title },
    ) { BrowserWindowContent(state, window, actions, { resize(-viewport.width * .1f, -viewport.height * .1f) },
        !minimized, toolsPadding) }
    if (minimized) BrowserWindowCapsule(state, window, safe, capsule)
    else BrowserWindowControls(window, area, controls, minimize, resize)
}

@Preview
@Composable
private fun BrowserFloatingWindowPreview() {
    MineChatTheme { BrowserFloatingWindow(BrowserPanelState("preview", null, "https://example.com"), BrowserWindowActions()) }
}
