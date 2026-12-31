package com.mine.mio.feature.settings

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.mine.mio.core.designsystem.theme.MioTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 聊天偏好页 Compose 布局冒烟（Robolectric）：验证三分区可测量且全局「消息气泡」已物理退役
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PreferenceChatScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    // 三分区恒有内容，无空态分支：一条覆盖骨架 + 全部开关行，且不再渲染旧全局消息气泡开关
    @Test
    fun `聊天偏好页能完成布局且不含旧全局消息气泡开关`() {
        compose.setContent {
            MioTheme {
                PreferenceChatScreen(
                    viewModel = settingsLayoutViewModel(),
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("消息气泡").assertDoesNotExist()
    }
}