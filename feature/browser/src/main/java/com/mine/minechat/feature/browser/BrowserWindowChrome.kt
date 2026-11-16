package com.mine.minechat.feature.browser

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.mine.minechat.core.browser.BrowserPanelState
import com.mine.minechat.core.browser.BrowserStatus
import com.mine.minechat.core.designsystem.icon.AppIcons

@Composable
internal fun BrowserWindowContent(
    state: BrowserPanelState, window: BrowserWindowState, actions: BrowserWindowActions,
    onMinimize: () -> Unit, onShrink: () -> Unit, visible: Boolean,
) {
    Surface(
        shape = RoundedCornerShape(BrowserWindowDimens.corner),
        color = MaterialTheme.colorScheme.surfaceContainer,
        shadowElevation = BrowserWindowDimens.shadow,
    ) {
        Column(Modifier.fillMaxSize()) {
            BrowserWindowHeader(window, onMinimize)
            BrowserWindowSite(state, window)
            HorizontalDivider()
            Box(Modifier.fillMaxWidth().weight(1f)) {
                // Always the same AndroidView at the same logical size, including tools/minimized modes.
                BrowserViewport(state.view, visible && window.page == BrowserWindowPage.Web)
                when (window.page) {
                    BrowserWindowPage.Web -> Unit
                    BrowserWindowPage.Tools -> BrowserWindowTools(state, window, actions, onShrink)
                    BrowserWindowPage.Targets -> BrowserTargets(state.snapshot, {
                        actions.onSelect(it)
                        window.page = BrowserWindowPage.Web
                    }, Modifier.fillMaxSize())
                }
            }
            Box(Modifier.fillMaxWidth().height(BrowserWindowDimens.footer)) {
                Icon(AppIcons.Browser_Resize, null,
                    Modifier.align(Alignment.CenterEnd).padding(end = BrowserWindowDimens.edge).size(BrowserWindowDimens.icon),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun BrowserWindowHeader(window: BrowserWindowState, onMinimize: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(BrowserWindowDimens.header)) {
        IconButton(onMinimize, Modifier.align(Alignment.CenterStart).size(BrowserTouchTarget)) {
            Icon(AppIcons.Browser_Minimize, stringResource(R.string.browser_window_minimize), Modifier.size(BrowserWindowDimens.icon))
        }
        // The hit surface is in the unscaled host, so moving the window cannot distort gesture deltas.
        Icon(AppIcons.Chat_More, null, Modifier.align(Alignment.Center).size(BrowserWindowDimens.icon))
        val maximized = window.geometry.mode == BrowserWindowMode.Maximized
        IconButton({ window.geometry = window.geometry.toggleMaximized() }, Modifier.align(Alignment.CenterEnd).size(BrowserTouchTarget)) {
            Icon(if (maximized) AppIcons.Browser_Restore else AppIcons.Chat_Expand,
                stringResource(if (maximized) R.string.browser_window_restore else R.string.browser_window_maximize),
                Modifier.size(BrowserWindowDimens.icon))
        }
    }
}

@Composable
private fun BrowserWindowSite(state: BrowserPanelState, window: BrowserWindowState) {
    Row(Modifier.fillMaxWidth().height(BrowserWindowDimens.site).padding(horizontal = BrowserWindowDimens.edge),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(BrowserWindowDimens.edge)) {
        Text(Uri.parse(state.url).host.orEmpty(), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (window.page != BrowserWindowPage.Web) {
            TextButton({ window.page = BrowserWindowPage.Web }) { Text(stringResource(R.string.browser_page)) }
        } else {
            Text(stringResource(browserStatusLabel(state.status)),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun BrowserWindowTools(state: BrowserPanelState, window: BrowserWindowState, actions: BrowserWindowActions, onShrink: () -> Unit) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(BrowserWindowDimens.edge)) {
            BrowserToolButton(R.string.browser_targets, state.snapshot != null) { window.page = BrowserWindowPage.Targets }
            BrowserToolButton(if (state.picking) R.string.browser_pick_active else R.string.browser_pick, !state.manual && state.snapshot != null) {
                actions.onPick()
                window.page = BrowserWindowPage.Web
            }
            BrowserToolButton(if (state.manual) R.string.browser_release_control else R.string.browser_take_over) {
                actions.onManual()
                window.page = BrowserWindowPage.Web
            }
            BrowserToolButton(if (state.numbers) R.string.browser_hide_numbers else R.string.browser_numbers, !state.manual) {
                actions.onNumbers()
                window.page = BrowserWindowPage.Web
            }
            BrowserToolButton(R.string.browser_window_smaller, onClick = onShrink)
            BrowserToolButton(R.string.browser_close, onClick = actions.onClose)
        }
    }
}

@Composable
private fun BrowserToolButton(label: Int, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick, Modifier.fillMaxWidth().height(BrowserTouchTarget), enabled = enabled) { Text(stringResource(label)) }
}

internal fun browserStatusLabel(status: BrowserStatus): Int = when (status) {
    BrowserStatus.Loading -> R.string.browser_loading
    BrowserStatus.Ready -> R.string.browser_ready
    BrowserStatus.Working -> R.string.browser_working
    BrowserStatus.NeedsVisiblePage -> R.string.browser_needs_visible
    BrowserStatus.Manual -> R.string.browser_manual
    BrowserStatus.Unavailable -> R.string.browser_unavailable
    BrowserStatus.Failed -> R.string.browser_failed
    BrowserStatus.RendererGone -> R.string.browser_renderer_gone
}
