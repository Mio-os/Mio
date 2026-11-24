package com.mine.mio.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.mine.mio.core.browser.BrowserSession
import com.mine.mio.core.browser.BrowserStatus
import com.mine.mio.feature.browser.BrowserPane
import com.mine.mio.feature.chat.background.GlobalBrowserEntry
import com.mine.mio.feature.chat.background.GlobalBrowserStatus
import com.mine.mio.feature.chat.background.LocalGlobalBrowserEntry
import kotlinx.coroutines.flow.MutableStateFlow
import org.koin.compose.koinInject

// 全局共享浏览器壳桥接：向聊天页提供稳定引用的浏览器浮窗槽与后台中心状态流，不在根部 collectAsState 以免 WebView 刷新导致整页 ChatScreen 重组。
@Composable
internal fun ProvideGlobalBrowser(
    content: @Composable (browserPane: @Composable (String, Modifier, (String) -> Unit) -> Unit) -> Unit,
) {
    val session: BrowserSession = koinInject()
    val status = remember(session) { MutableStateFlow(GlobalBrowserStatus()) }
    LaunchedEffect(session) {
        session.state.collect { state ->
            status.value = GlobalBrowserStatus(
                pageCount = state?.tabs?.size ?: 0,
                working = state?.status == BrowserStatus.Working,
            )
        }
    }
    val entry = remember(session, status) {
        GlobalBrowserEntry(status = status, onOpen = session::openManual)
    }
    val pane = remember<@Composable (String, Modifier, (String) -> Unit) -> Unit>(session) {
        { sessionId, modifier, onTarget -> BrowserPane(session, sessionId, modifier, onTarget) }
    }
    CompositionLocalProvider(LocalGlobalBrowserEntry provides entry) {
        content(pane)
    }
}
