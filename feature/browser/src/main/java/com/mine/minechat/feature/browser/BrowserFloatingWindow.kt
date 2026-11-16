package com.mine.minechat.feature.browser

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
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
    val system = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val keyboard = (WindowInsets.ime.getBottom(density) - system.getBottom(density)).coerceAtLeast(0)
    val title = stringResource(R.string.browser_title)
    BoxWithConstraints(modifier.fillMaxSize().windowInsetsPadding(system)
        .padding(BrowserWindowDimens.edge).clipToBounds()) {
        val full = BrowserWindowSize(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        if (full.width < 1f || full.height < 1f) return@BoxWithConstraints
        val window = rememberSaveable(state.sessionId, state.view, saver = BrowserWindowState.Saver) {
            BrowserWindowState(BrowserWindowGeometry.initial(full, with(density) { BrowserWindowDimens.minimumWidth.toPx() }))
        }
        val area = full.copy(height = (full.height - keyboard).coerceAtLeast(1f))
        val capsule = with(density) { BrowserWindowSize(BrowserWindowDimens.capsuleWidth.toPx(), BrowserTouchTarget.toPx()) }
        val minimized = window.geometry.mode == BrowserWindowMode.Minimized
        val pose = animatedBrowserPose(window, area, keyboard > 0)
        val minimize = {
            actions.onStopPicking()
            window.geometry = window.geometry.minimize(area, capsule)
        }
        BackHandler(!minimized && LocalNavForeground.current && keyboard == 0) {
            if (window.page != BrowserWindowPage.Web) window.page = BrowserWindowPage.Web
            else if (window.geometry.mode == BrowserWindowMode.Maximized) window.geometry = window.geometry.toggleMaximized()
            else minimize()
        }
        BrowserScaledLayout(window.geometry.viewport, pose.scale, !minimized,
            Modifier.offset { IntOffset(pose.x.roundToInt(), pose.y.roundToInt()) }.semantics { paneTitle = title },
        ) { BrowserWindowContent(state, window, actions, minimize, {
            val viewport = window.geometry.viewport
            window.geometry = window.geometry.resize(-viewport.width * .1f, -viewport.height * .1f, area,
                with(density) { BrowserWindowDimens.minimumWidth.toPx() })
        }, !minimized) }
        if (minimized) BrowserWindowCapsule(state, window, area, capsule)
        else BrowserWindowHandles(window, area, BrowserWindowBounds(pose.x, pose.y,
            window.geometry.viewport.width * pose.scale, window.geometry.viewport.height * pose.scale), pose.scale)
    }
}

@Preview
@Composable
private fun BrowserFloatingWindowPreview() {
    MineChatTheme { BrowserFloatingWindow(BrowserPanelState("preview", null, "https://example.com"), BrowserWindowActions()) }
}
