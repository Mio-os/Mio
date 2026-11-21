package com.mine.minechat.feature.settings

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 偏好设置首页（五入口）Compose 布局冒烟（Robolectric）：不接 ViewModel 的纯入口列表
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettingsPreferencesScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `偏好首页能完成布局`() {
        compose.setContent {
            MineChatTheme {
                SettingsPreferencesScreen(
                    onBack = {},
                    onVisualClick = {},
                    onChatClick = {},
                    onLayoutClick = {},
                    onGeneralClick = {},
                    onDebugClick = {},
                )
            }
        }
        compose.waitForIdle()
    }
}