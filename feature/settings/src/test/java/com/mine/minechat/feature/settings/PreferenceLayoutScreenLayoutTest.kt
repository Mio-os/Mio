package com.mine.minechat.feature.settings

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 布局偏好页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`：不点、不测外观——判断的是「这棵树能不能被测量」。
 * 本页含两档滑动胶囊（`SlideSelectChip`，自带手势与等分测量），值得单钉一条防回归。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PreferenceLayoutScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    /** 单个「主页面」分区、两档胶囊，无空态分支。 */
    @Test
    fun `布局偏好页能完成布局`() {
        compose.setContent {
            MineChatTheme {
                PreferenceLayoutScreen(
                    viewModel = settingsLayoutViewModel(),
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
    }
}