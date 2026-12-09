package com.mine.mio.feature.chat.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.DrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import com.mine.mio.core.designsystem.theme.style.LocalStaticBlurredBackdrop
import com.mine.mio.core.designsystem.theme.style.rememberStaticBlurredBackdropState
import com.mine.mio.core.model.ChatBackgroundSettings
import com.mine.mio.feature.chat.background.ChatBackground
import dev.chrisbanes.haze.HazeState

// ChatScreen 的抽屉宿主框：挤压变换宿主 ChatDrawerHost + 背景层 + 内容插槽；
// 背景层同步生产静态预模糊纹理（LocalStaticBlurredBackdrop）供同级聊天列表气泡零每帧模糊消费。
@Composable
internal fun ChatScreenFrame(
    chatBackground: ChatBackgroundSettings,
    hazeState: HazeState,
    drawerState: DrawerState,
    browserActive: State<Boolean>,
    pushSidebar: Boolean,
    onSessionClick: (String) -> Unit,
    onNewChatInWorkspace: (String) -> Unit = {},
    onOpenWorkspaceMemory: (String) -> Unit = {},
    content: @Composable () -> Unit,
) {
    val staticBackdrop = rememberStaticBlurredBackdropState()
    Box(Modifier.fillMaxSize()) {
        ChatDrawerHost(
            drawerState = drawerState,
            pushSidebar = pushSidebar,
            browserActive = browserActive,
            onSessionClick = onSessionClick,
            onNewChatInWorkspace = onNewChatInWorkspace,
            onOpenWorkspaceMemory = onOpenWorkspaceMemory,
        ) {
            CompositionLocalProvider(LocalStaticBlurredBackdrop provides staticBackdrop) {
                Box(Modifier.fillMaxSize()) {
                    ChatBackground(
                        settings = chatBackground,
                        hazeState = hazeState,
                        staticBackdrop = staticBackdrop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    content()
                }
            }
        }
    }
}
