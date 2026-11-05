package com.mine.minechat.feature.settings

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 通用偏好页 Compose 布局冒烟（Robolectric）：抓 SettingsPage 内再套滚动的无界高度崩溃
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PreferenceGeneralScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    // 单分区单开关，恒有内容、无空态分支
    @Test
    fun `通用偏好页能完成布局`() {
        compose.setContent {
            MineChatTheme {
                PreferenceGeneralScreen(
                    viewModel = settingsLayoutViewModel(),
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
    }
}