package com.mine.minechat.feature.settings

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 通用偏好页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`：不点、不测外观——判断的是「这棵树能不能被测量」，
 * 抓 `SettingsPage`（自带滚动）里再套滚动导致的无界高度崩溃。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PreferenceGeneralScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    /** 单分区单开关，恒有内容、无空态分支。 */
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