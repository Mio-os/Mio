package com.mine.minechat.feature.browser

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.safeContent
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
    // Page margins read the status bar alone. `safeContent` would also fold in the system gesture insets
    // (30dp per side, +12dp on top on this device), which is exactly the extra avoidance being removed here.
    val statusBar = WindowInsets.statusBars.getTop(density).toFloat()
    val safeInsets = WindowInsets.safeContent
    val keyboard = WindowInsets.ime.getBottom(density)
    BoxWithConstraints(modifier.fillMaxSize().clipToBounds()) {
        val full = BrowserWindowSize(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        if (full.width < 1f || full.height < 1f) return@BoxWithConstraints
        val window = rememberSaveable(state.sessionId, state.view, saver = BrowserWindowState.Saver) {
            BrowserWindowState(BrowserWindowGeometry.initial(full))
        }
        val area = full.copy(height = (full.height - keyboard).coerceAtLeast(1f))
        // Page margins at the 100% basis; the page's single scale multiplies them once at draw time.
        val page = BrowserPageInsets(
            top = statusBar,
            touch = with(density) { BrowserTouchTarget.toPx() },
            mask = with(density) { BrowserWindowDimens.maskSize.toPx() },
            edge = with(density) { BrowserWindowDimens.edge.toPx() },
        )
        // The collapsed capsule is a screen affordance, not page content: it keeps host-space safe bounds.
        val safe = browserSafeBounds(
            full, safeInsets.getLeft(density, direction).toFloat(), safeInsets.getTop(density).toFloat(),
            safeInsets.getRight(density, direction).toFloat(), safeInsets.getBottom(density).toFloat(),
        )
        BrowserWindowLayer(state, actions, window, area, safe, page, keyboard > 0)
    }
}

@Composable
private fun BrowserWindowLayer(
    state: BrowserPanelState, actions: BrowserWindowActions, window: BrowserWindowState,
    area: BrowserWindowSize, safe: BrowserWindowBounds, page: BrowserPageInsets, keyboardVisible: Boolean,
) {
    val density = LocalDensity.current
    val title = stringResource(R.string.browser_title)
    val capsule = with(density) { BrowserWindowSize(BrowserWindowDimens.capsuleWidth.toPx(), BrowserTouchTarget.toPx()) }
    val minimized = window.geometry.mode == BrowserWindowMode.Minimized
    LaunchedEffect(minimized) { actions.onVisibleChange(!minimized) }
    val pose = animatedBrowserPose(window, area, keyboardVisible)
    val viewport = window.geometry.viewport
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
    // Tool pages clear the control row, which lives inside the page too (same logical pixels, no unscaling).
    val toolsPadding = with(density) {
        PaddingValues(top = (page.top + page.mask + page.gap).toDp(),
            bottom = (page.mask + page.gap).toDp())
    }
    BrowserScaledLayout(viewport, pose.scale, !minimized,
        Modifier.offset { IntOffset(pose.x.roundToInt(), pose.y.roundToInt()) }.semantics { paneTitle = title },
    ) {
        BrowserWindowContent(state, window, actions, { resize(-viewport.width * .1f, -viewport.height * .1f) },
            !minimized, toolsPadding,
            // The page's own scale draws the controls: one transform, page-relative, no screen-space re-avoidance.
            controls = {
                if (!minimized) BrowserWindowControls(window, area, viewport, page, pose.scale, minimize, resize)
            })
    }
    if (minimized) BrowserWindowCapsule(state, window, safe, capsule)
}

@Preview
@Composable
private fun BrowserFloatingWindowPreview() {
    MineChatTheme { BrowserFloatingWindow(BrowserPanelState("preview", null, "https://example.com"), BrowserWindowActions()) }
}
