package com.mine.mio.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.browser.BrowserSession
import com.mine.mio.core.browser.BrowserStatus
import com.mine.mio.feature.browser.BrowserPane
import com.mine.mio.feature.chat.background.GlobalBrowserEntry
import com.mine.mio.feature.chat.background.LocalGlobalBrowserEntry
import org.koin.compose.koinInject

// 全局共享浏览器壳桥接：向聊天页提供浏览器浮窗槽与右上角后台中心「浏览器 · N 页」入口。
@Composable
internal fun ProvideGlobalBrowser(
    content: @Composable (browserPane: @Composable (String, Modifier, (String) -> Unit) -> Unit) -> Unit,
) {
    val session: BrowserSession = koinInject()
    val state by session.state.collectAsStateWithLifecycle()
    val entry = GlobalBrowserEntry(
        pageCount = state?.tabs?.size ?: 0,
        working = state?.status == BrowserStatus.Working,
        onOpen = { session.openManual() },
    )
    val pane: @Composable (String, Modifier, (String) -> Unit) -> Unit = { sessionId, modifier, onTarget ->
        BrowserPane(session, sessionId, modifier, onTarget)
    }
    CompositionLocalProvider(LocalGlobalBrowserEntry provides entry) {
        content(pane)
    }
}
