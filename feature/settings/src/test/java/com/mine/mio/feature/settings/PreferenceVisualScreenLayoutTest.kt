package com.mine.mio.feature.settings

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.mine.mio.core.designsystem.theme.MioTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 外观偏好页 Compose 布局与结构守门（Robolectric）：
// 1. 保留 UI 风格（经典简洁/沉浸悬浮）、主题配色、背景与字体、动效；
// 2. 反例守门：严禁回流与通用设置重复的「颜色模式」以及已移除的「表面材质 / 材质微调 / 玻璃」。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PreferenceVisualScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `外观偏好页展示风格配色背景动效且不含重复颜色模式与表面材质`() {
        compose.setContent {
            MioTheme {
                PreferenceVisualScreen(
                    viewModel = settingsLayoutViewModel(),
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("UI 风格").assertExists()
        compose.onNodeWithText("经典简洁").assertExists()
        compose.onNodeWithText("沉浸悬浮").assertExists()
        compose.onNodeWithText("主题配色").assertExists()
        compose.onNodeWithText("背景与字体").assertExists()

        compose.onNodeWithText("颜色模式").assertDoesNotExist()
        compose.onNodeWithText("表面材质").assertDoesNotExist()
        compose.onNodeWithText("材质微调").assertDoesNotExist()
        compose.onNodeWithText("玻璃").assertDoesNotExist()
    }
}
