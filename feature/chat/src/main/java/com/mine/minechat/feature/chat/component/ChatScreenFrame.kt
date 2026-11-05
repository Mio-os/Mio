package com.mine.minechat.feature.chat.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.DrawerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.feature.chat.background.AssistantBackground
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource

// ChatScreen 的抽屉宿主框：挤压变换宿主 ChatDrawerHost + 背景层 + 内容插槽；背景层即毛玻璃 hazeSource，随挤压变换整体缩放平移
@Composable
internal fun ChatScreenFrame(
    currentAssistant: Assistant?,
    hazeState: HazeState,
    drawerState: DrawerState,
    pushSidebar: Boolean,
    onSessionClick: (String) -> Unit,
    content: @Composable () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        ChatDrawerHost(
            drawerState = drawerState,
            pushSidebar = pushSidebar,
            onSessionClick = onSessionClick,
        ) {
            Box(Modifier.fillMaxSize()) {
                AssistantBackground(
                    assistant = currentAssistant,
                    modifier = Modifier.fillMaxSize().hazeSource(hazeState),
                )
                content()
            }
        }
    }
}
