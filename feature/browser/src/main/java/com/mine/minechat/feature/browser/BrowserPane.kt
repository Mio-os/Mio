package com.mine.minechat.feature.browser

import android.net.Uri
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.browser.BrowserPanelState
import com.mine.minechat.core.browser.BrowserSession
import com.mine.minechat.core.browser.BrowserStatus
import com.mine.minechat.core.designsystem.component.LocalNavForeground
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme

internal val BrowserTouchTarget = 48.dp
private val iconSize = 20.dp
private val margin = 12.dp
private val collapsedHeight = 0.dp
private val minimumPageHeight = 130.dp
private val maximumPageHeight = 300.dp

@Composable
fun BrowserPane(
    session: BrowserSession,
    sessionId: String,
    modifier: Modifier = Modifier,
    onTarget: (String) -> Unit,
) {
    val current by session.state.collectAsStateWithLifecycle()
    val state = current?.takeIf { it.sessionId == sessionId } ?: return
    var expanded by rememberSaveable(sessionId) { mutableStateOf(false) }
    var filters by rememberSaveable(sessionId) { mutableStateOf(false) }
    var handled by rememberSaveable(sessionId) { mutableStateOf(0L) }
    val selection = state.selection
    LaunchedEffect(selection?.sequence) {
        if (selection != null && selection.sequence > handled) {
            handled = selection.sequence
            onTarget(selection.reference)
        }
    }
    val closePanel = {
        session.setPicking(sessionId, false)
        expanded = false
    }
    DisposableEffect(session, sessionId) {
        onDispose { session.setPicking(sessionId, false) }
    }
    BackHandler(enabled = expanded && LocalNavForeground.current, onBack = closePanel)
    BrowserPaneContent(
        state = state, expanded = expanded, filters = filters, modifier = modifier,
        onExpand = { if (expanded) closePanel() else expanded = true },
        onClose = { session.close(sessionId) },
        onFilters = { filters = !filters },
        onNumbers = { session.setNumbers(sessionId, !state.numbers) },
        onPick = {
            filters = false
            session.setPicking(sessionId, !state.picking)
        },
        onManual = {
            filters = false
            session.setManual(sessionId, !state.manual)
        },
        onSelect = { id ->
            session.select(sessionId, id)
            filters = false
        },
    )
}

@Composable
private fun BrowserPaneContent(
    state: BrowserPanelState,
    expanded: Boolean,
    filters: Boolean,
    modifier: Modifier = Modifier,
    onExpand: () -> Unit = {},
    onClose: () -> Unit = {},
    onFilters: () -> Unit = {},
    onNumbers: () -> Unit = {},
    onPick: () -> Unit = {},
    onManual: () -> Unit = {},
    onSelect: (Int) -> Unit = {},
) {
    val height = (LocalConfiguration.current.screenHeightDp * 0.33f).dp.coerceIn(minimumPageHeight, maximumPageHeight)
    val controlsHeight = if (state.snapshot == null) collapsedHeight else BrowserTouchTarget
    val contentHeight by animateDpAsState(if (expanded) height + controlsHeight else collapsedHeight, tween(230), label = "Browser pane")
    val title = stringResource(R.string.browser_title)
    Surface(modifier.fillMaxWidth().semantics { paneTitle = title }, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column {
            BrowserStatusRow(state, expanded, onExpand, onClose)
            Box(Modifier.fillMaxWidth().height(contentHeight).clipToBounds()) {
                Column(Modifier.wrapContentHeight(Alignment.Top, unbounded = true).requiredHeight(height + controlsHeight)) {
                    if (state.snapshot != null) BrowserControls(state, filters, onFilters, onNumbers, onPick, onManual)
                    Box(Modifier.fillMaxWidth().height(height)) {
                        BrowserViewport(state, height, expanded && !filters, filters)
                        if (expanded && filters) BrowserTargets(state.snapshot, onSelect, Modifier.matchParentSize())
                    }
                }
            }
        }
    }
}

@Composable
private fun BrowserViewport(state: BrowserPanelState, height: Dp, interactive: Boolean, filtered: Boolean) {
    val view = state.view ?: return
    androidx.compose.runtime.key(view) {
        AndroidView(
            factory = { view },
            modifier = Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true).requiredHeight(height),
            update = {
                it.importantForAccessibility = if (interactive) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                it.alpha = if (filtered) 0f else 1f
                if (!interactive && it.hasFocus()) it.clearFocus()
                it.isFocusableInTouchMode = interactive
                it.isFocusable = interactive
                it.setOnTouchListener(if (interactive) null else ignoreWebTouch)
            },
        )
    }
}

private val ignoreWebTouch = View.OnTouchListener { _, _ -> true }

@Composable
private fun BrowserStatusRow(state: BrowserPanelState, expanded: Boolean, onExpand: () -> Unit, onClose: () -> Unit) {
    val status = when (state.status) {
        BrowserStatus.Loading -> R.string.browser_loading
        BrowserStatus.Ready -> R.string.browser_ready
        BrowserStatus.Working -> R.string.browser_working
        BrowserStatus.NeedsVisiblePage -> R.string.browser_needs_visible
        BrowserStatus.Manual -> R.string.browser_manual
        BrowserStatus.Unavailable -> R.string.browser_unavailable
        BrowserStatus.Failed -> R.string.browser_failed
        BrowserStatus.RendererGone -> R.string.browser_renderer_gone
    }
    val host = Uri.parse(state.url).host.orEmpty()
    Row(Modifier.fillMaxWidth().padding(start = margin), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.Center) {
            Text(host.ifBlank { stringResource(R.string.browser_title) }, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val selected = state.selection?.reference?.substringAfterLast(':')
            Text(
                if (selected != null && state.status == BrowserStatus.Ready) stringResource(R.string.browser_selected, selected) else stringResource(status),
                style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        TextButton(onClick = onExpand, modifier = Modifier.height(BrowserTouchTarget)) {
            Text(stringResource(if (expanded) R.string.browser_collapse else R.string.browser_expand))
        }
        IconButton(onClick = onClose, modifier = Modifier.size(BrowserTouchTarget)) {
            Icon(AppIcons.Close, stringResource(R.string.browser_close), Modifier.size(iconSize))
        }
    }
}

@Preview
@Composable
private fun BrowserPanePreview() {
    MineChatTheme {
        BrowserPaneContent(BrowserPanelState("example", null, "https://example.com", status = BrowserStatus.Working), false, false)
    }
}
