package com.mine.minechat.feature.settings

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 外观偏好页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`：不点、不测外观——判断的是「这棵树能不能被测量」。
 * 三个分区气泡（主题 / 字体 / 动效）恒有内容，无空态分支。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PreferenceVisualScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `外观偏好页能完成布局`() {
        compose.setContent {
            MineChatTheme {
                PreferenceVisualScreen(
                    viewModel = settingsLayoutViewModel(),
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
    }
}