package com.mine.minechat.feature.settings

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 聊天偏好页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`：不点、不测外观、不判断好看——判断的是
 * 「这棵树能不能被测量」。回归目标 = 2026-10-30 真机崩溃
 * 「Vertically scrollable component was measured with an infinity maximum height constraints」
 * （自带滚动的 `SettingsPage` 里又套一层 `verticalScroll`；VM 全绿，崩在布局期）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PreferenceChatScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    /** 三分区（渲染 / 展示 / 行为）恒有内容，无空态分支：一条覆盖骨架 + 全部开关行。 */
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