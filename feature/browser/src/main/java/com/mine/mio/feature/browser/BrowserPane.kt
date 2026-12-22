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
    // 面板激活态上报（全屏/浮窗 = true，最小化胶囊 = false；关闭 = false）：
    // 聊天页据此在浏览器在场期间关闭抽屉边缘手势，把横向拖拽（含网页滑块验证）交还 WebView。
    onActiveChange: (Boolean) -> Unit = {},
) {
    val state by session.state.collectAsStateWithLifecycle()
    val current = state ?: return
    var handled by rememberSaveable(sessionId) { mutableLongStateOf(0L) }
    val selection = current.selection
    LaunchedEffect(selection?.sequence) {
        if (selection != null && selection.sequence > handled) {
            handled = selection.sequence
            onTarget(selection.reference)
        }
    }
    DisposableEffect(session) {
        onDispose {
            session.setPicking(false)
            session.setPanelVisible(false)
            onActiveChange(false)
        }
    }
    BrowserFloatingWindow(
        state = current,
        actions = BrowserWindowActions(
            onClose = { session.close() },
            onNumbers = { session.setNumbers(!current.numbers) },
            onPick = { session.setPicking(!current.picking) },
            onManual = { session.setManual(!current.manual) },
            onTakeOver = { session.setManual(true) },
            onSelect = { session.select(it) },
            onStopPicking = { session.setPicking(false) },
            onVisibleChange = { session.setPanelVisible(it); onActiveChange(it) },
            onNavigate = { session.navigateUser(it) },
            onBack = { session.goBackUser() },
            onForward = { session.goForwardUser() },
            onReloadOrStop = { session.reloadOrStopUser() },
            onNewTab = { session.newTabUser() },
            onSwitchTab = { session.switchTabUser(it) },
            onCloseTab = { session.closeTabUser(it) },
            onToggleDesktop = { session.toggleDesktopMode() },
            onCaptureThumbnail = { session.captureTabThumbnail() },
        ),
        modifier = modifier,
    )
}

internal data class BrowserWindowActions(
    val onClose: () -> Unit = {},
    val onNumbers: () -> Unit = {},
    val onPick: () -> Unit = {},
    val onManual: () -> Unit = {},
    val onTakeOver: () -> Unit = {},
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
    val onCaptureThumbnail: () -> Unit = {},
)
