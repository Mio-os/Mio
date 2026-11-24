package com.mine.mio.feature.browser

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.browser.BrowserSession

/** App-injected overlay slot; the chat feature has no dependency on the browser feature. */
@Composable
fun BrowserPane(
    session: BrowserSession,
    sessionId: String,
    modifier: Modifier = Modifier,
    onTarget: (String) -> Unit,
) {
    val current by session.state.collectAsStateWithLifecycle()
    val state = current?.takeIf { it.sessionId == sessionId } ?: return
    var handled by rememberSaveable(sessionId) { mutableLongStateOf(0L) }
    val selection = state.selection
    LaunchedEffect(selection?.sequence) {
        if (selection != null && selection.sequence > handled) {
            handled = selection.sequence
            onTarget(selection.reference)
        }
    }
    DisposableEffect(session, sessionId) {
        onDispose {
            session.setPicking(sessionId, false)
            session.setPanelVisible(sessionId, false)
        }
    }
    BrowserFloatingWindow(
        state = state,
        actions = BrowserWindowActions(
            onClose = { session.close(sessionId) },
            onNumbers = { session.setNumbers(sessionId, !state.numbers) },
            onPick = { session.setPicking(sessionId, !state.picking) },
            onManual = { session.setManual(sessionId, !state.manual) },
            onSelect = { session.select(sessionId, it) },
            onStopPicking = { session.setPicking(sessionId, false) },
            onVisibleChange = { session.setPanelVisible(sessionId, it) },
            onNavigate = { session.navigateUser(sessionId, it) },
            onBack = { session.goBackUser(sessionId) },
            onForward = { session.goForwardUser(sessionId) },
            onReloadOrStop = { session.reloadOrStopUser(sessionId) },
            onNewTab = { session.newTabUser(sessionId) },
            onSwitchTab = { session.switchTabUser(sessionId, it) },
            onCloseTab = { session.closeTabUser(sessionId, it) },
            onToggleDesktop = { session.toggleDesktopMode(sessionId) },
        ),
        modifier = modifier,
    )
}

internal data class BrowserWindowActions(
    val onClose: () -> Unit = {},
    val onNumbers: () -> Unit = {},
    val onPick: () -> Unit = {},
    val onManual: () -> Unit = {},
    val onSelect: (Int) -> Unit = {},
    val onStopPicking: () -> Unit = {},
    val onVisibleChange: (Boolean) -> Unit = {},
    val onNavigate: (String) -> Unit = {},
    val onBack: () -> Unit = {},
    val onForward: () -> Unit = {},
    val onReloadOrStop: () -> Unit = {},
    val onNewTab: () -> Unit = {},
    val onSwitchTab: (String) -> Unit = {},
    val onCloseTab: (String) -> Unit = {},
    val onToggleDesktop: () -> Unit = {},
)
