package com.mine.mio.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.mine.mio.core.browser.BrowserSession
import com.mine.mio.core.browser.BrowserStatus
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.feature.browser.BrowserPane
import com.mine.mio.feature.chat.background.GlobalBrowserEntry
import com.mine.mio.feature.chat.background.GlobalBrowserStatus
import com.mine.mio.feature.chat.background.LocalGlobalBrowserEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.koin.compose.koinInject

// 全局共享浏览器壳桥接：向聊天页提供稳定引用的浏览器浮窗槽与后台中心状态流，不在根部 collectAsState 以免 WebView 刷新导致整页 ChatScreen 重组。
// 仅在连接本机节点时暴露本机 WebView 共享浏览器入口；连远端 Server 时隐藏，避免本机 WebView 与远端节点混淆。
@Composable
internal fun ProvideGlobalBrowser(
    content: @Composable (browserPane: @Composable (String, Modifier, (String) -> Unit, (Boolean) -> Unit) -> Unit) -> Unit,
) {
    val session: BrowserSession = koinInject()
    val serverNodes: ServerNodesController = koinInject()
    var isRemote by remember { mutableStateOf(serverNodes.activeState.value.isRemote) }
    LaunchedEffect(serverNodes) {
        serverNodes.activeState
            .map { it.isRemote }
            .distinctUntilChanged()
            .collect { isRemote = it }
    }
    // 切换至远端节点时主动关闭本机 WebView 浏览器会话，避免本机浮窗跨节点滞留。
    LaunchedEffect(session, isRemote) {
        if (isRemote) session.close()
    }
    val status = remember(session) { MutableStateFlow(GlobalBrowserStatus()) }
    LaunchedEffect(session) {
        session.state.collect { state ->
            status.value = GlobalBrowserStatus(
                pageCount = state?.tabs?.size ?: 0,
                working = state?.status == BrowserStatus.Working,
            )
        }
    }
    val entry = remember(session, status, isRemote) {
        if (isRemote) null else GlobalBrowserEntry(status = status, onOpen = session::openManual)
    }
    val pane = remember<@Composable (String, Modifier, (String) -> Unit, (Boolean) -> Unit) -> Unit>(session, isRemote) {
        if (isRemote) {
            { _, _, _, onActive ->
                LaunchedEffect(Unit) { onActive(false) }
            }
        } else {
            { sessionId, modifier, onTarget, onActive ->
                BrowserPane(session, sessionId, modifier, onTarget, onActive)
            }
        }
    }
    CompositionLocalProvider(LocalGlobalBrowserEntry provides entry) {
        content(pane)
    }
}
