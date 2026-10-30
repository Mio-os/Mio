package com.mine.minechat.feature.settings

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 偏好设置首页（五入口）**Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`：不点、不测外观——判断的是「这棵树能不能被测量」。
 * 本页是唯一不接 ViewModel 的偏好页（全默认参数），纯入口列表、无空态分支。
 */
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