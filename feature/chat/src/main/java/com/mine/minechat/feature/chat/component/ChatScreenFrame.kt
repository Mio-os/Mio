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

/**
 * [ChatScreen][com.mine.minechat.feature.chat.ChatScreen] 的抽屉宿主框（2026-09-26 ④ B批拆包自薄壳）：
 * 挤压变换宿主 [ChatDrawerHost] + 背景层 + 内容插槽 [content]。
 * 背景层 = 毛玻璃采样源：渐变/背景图/纯色兜底。模糊纯色不可见、渐变/背景图才出「毛」，故 hazeSource 标这里而非 Scaffold。
 * 背景层在挤压变换层内（2026-09-19 用户明令）：随内容整体缩放+平移——源与 hazeChild（输入条/气泡）
 * 同变换子树，平移在采样对齐差值中抵消；缩小后四边露窗口底色属预期视觉。
 */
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
