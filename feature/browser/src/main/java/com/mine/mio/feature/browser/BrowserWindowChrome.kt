package com.mine.mio.feature.browser

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.unit.dp
import com.mine.mio.core.browser.BrowserPanelState
import com.mine.mio.core.browser.BrowserStatus
import com.mine.mio.core.designsystem.component.ScrollableSingleLineText

private val fullScreenCorner = 0.dp

@Composable
internal fun BrowserWindowContent(
    state: BrowserPanelState, window: BrowserWindowState, actions: BrowserWindowActions,
    onShrink: () -> Unit, visible: Boolean, controlsPadding: PaddingValues,
    // Control row shares this logical viewport so the page's single scale carries it (never screen-fixed);
    // it sits beside the Surface, not inside it, so the rounded corners cannot clip it.
    controls: @Composable () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        Surface(
            shape = RoundedCornerShape(if (window.geometry.mode == BrowserWindowMode.Maximized) fullScreenCorner else BrowserWindowDimens.corner),
            color = MaterialTheme.colorScheme.surfaceContainer,
            shadowElevation = BrowserWindowDimens.shadow,
        ) {
            Box(Modifier.fillMaxSize()) {
                // Chrome never participates in WebView measurement; every mode keeps this full viewport.
                BrowserViewport(state.view, visible && window.page == BrowserWindowPage.Web)
                if (window.page != BrowserWindowPage.Web) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                        Column(Modifier.fillMaxSize().padding(controlsPadding)) {
                            BrowserWindowSite(state, window)
                            when (window.page) {
                                BrowserWindowPage.Web -> Unit
                                BrowserWindowPage.Tools -> BrowserWindowTools(state, window, actions, onShrink)
                                BrowserWindowPage.Targets -> BrowserTargets(state.snapshot, {
                                    actions.onSelect(it)
                                    window.page = BrowserWindowPage.Web
                                }, Modifier.fillMaxSize())
                            }
                        }
                    }
                }
            }
        }
        controls()
    }
}

@Composable
private fun BrowserWindowSite(state: BrowserPanelState, window: BrowserWindowState) {
    Row(Modifier.fillMaxWidth().padding(horizontal = BrowserWindowDimens.edge),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(BrowserWindowDimens.edge)) {
        Column(Modifier.weight(1f)) {
            ScrollableSingleLineText(
                text = Uri.parse(state.url).host.orEmpty(),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(stringResource(browserStatusLabel(state.status)),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        TextButton({ window.page = BrowserWindowPage.Web }) { Text(stringResource(R.string.browser_page)) }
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
