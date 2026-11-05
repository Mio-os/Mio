package com.mine.minechat.feature.settings

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 聊天偏好页 Compose 布局冒烟（Robolectric）：只 setContent + waitForIdle，验证树可测量
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PreferenceChatScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    // 三分区恒有内容，无空态分支：一条覆盖骨架 + 全部开关行
    @Test
    fun `聊天偏好页能完成布局`() {
        compose.setContent {
            MineChatTheme {
                PreferenceChatScreen(
                    viewModel = settingsLayoutViewModel(),
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
    }
}