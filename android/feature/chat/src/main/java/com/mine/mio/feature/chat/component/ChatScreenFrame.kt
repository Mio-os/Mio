package com.mine.mio.feature.chat.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.DrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.mine.mio.core.designsystem.theme.style.Backdrop
import com.mine.mio.core.designsystem.theme.style.LocalBackdrop
import com.mine.mio.core.designsystem.theme.style.LocalStaticBlurredBackdrop
import com.mine.mio.core.designsystem.theme.style.rememberStaticBlurredBackdropState
import com.mine.mio.core.model.ChatBackgroundSettings
import com.mine.mio.core.model.NodeBackground
import com.mine.mio.feature.chat.background.ChatBackground
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource

// ChatScreen 的抽屉宿主框：挤压变换宿主 ChatDrawerHost + 背景层 + 内容插槽；
// 背景层同步生产静态预模糊纹理（LocalStaticBlurredBackdrop）供同级聊天列表气泡零每帧模糊消费；
// Route A（LiveContent）下额外在背景层挂 chromeHazeState（zIndex = 0f），与消息列表（zIndex = 1f）分层合流。
@Composable
internal fun ChatScreenFrame(
    chatBackground: ChatBackgroundSettings,
    nodeBackground: NodeBackground = NodeBackground(),
    hazeState: HazeState,
    backdropHazeState: HazeState? = hazeState,
    chromeHazeState: HazeState? = null,
    drawerState: DrawerState,
    browserActive: State<Boolean>,
    pushSidebar: Boolean,
    onSessionClick: (String) -> Unit,
    content: @Composable () -> Unit,
) {
    val backdrop = remember(backdropHazeState) { backdropHazeState?.let { Backdrop(it) } }
    val staticBackdrop = rememberStaticBlurredBackdropState()
    Box(Modifier.fillMaxSize()) {
        ChatDrawerHost(
            drawerState = drawerState,
            pushSidebar = pushSidebar,
            browserActive = browserActive,
            onSessionClick = onSessionClick,
        ) {
            CompositionLocalProvider(
                LocalBackdrop provides backdrop,
                LocalStaticBlurredBackdrop provides staticBackdrop,
            ) {
                Box(Modifier.fillMaxSize()) {
                    ChatBackground(
                        settings = chatBackground,
                        nodeBackground = nodeBackground,
                        hazeState = hazeState,
                        staticBackdrop = staticBackdrop,
                        modifier = Modifier
                            .fillMaxSize()
                            .then(
                                if (chromeHazeState != null) {
                                    Modifier.hazeSource(chromeHazeState, zIndex = 0f)
                                } else {
                                    Modifier
                                },
                            ),
                    )
                    content()
                }
            }
        }
    }
}
