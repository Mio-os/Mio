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
import com.mine.mio.core.model.Assistant
import com.mine.mio.feature.chat.background.AssistantBackground
import dev.chrisbanes.haze.HazeState

// ChatScreen 的抽屉宿主框：挤压变换宿主 ChatDrawerHost + 背景层 + 内容插槽；
// 背景层同步生产静态预模糊纹理（LocalStaticBlurredBackdrop）供同级聊天列表气泡零每帧模糊消费。
@Composable
internal fun ChatScreenFrame(
    currentAssistant: Assistant?,
    hazeState: HazeState,
    drawerState: DrawerState,
    browserActive: State<Boolean>,
    pushSidebar: Boolean,
    onSessionClick: (String) -> Unit,
    content: @Composable () -> Unit,
) {
    val staticBackdrop = rememberStaticBlurredBackdropState()
    Box(Modifier.fillMaxSize()) {
        ChatDrawerHost(
            drawerState = drawerState,
            pushSidebar = pushSidebar,
            browserActive = browserActive,
            onSessionClick = onSessionClick,
        ) {
            CompositionLocalProvider(LocalStaticBlurredBackdrop provides staticBackdrop) {
                Box(Modifier.fillMaxSize()) {
                    AssistantBackground(
                        assistant = currentAssistant,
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
