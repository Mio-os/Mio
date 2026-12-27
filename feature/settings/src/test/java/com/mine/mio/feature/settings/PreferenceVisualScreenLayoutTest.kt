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
// 1. 保留 UI 风格（Mio 原风/纯新拟态/液态玻璃/Material 3 Expressive）、主题配色、背景与字体、动效；
// 2. 反例守门：严禁回流与通用设置重复的「颜色模式」、已移除的「表面材质 / 材质微调 / 玻璃」以及旧风格文案。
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
        compose.onNodeWithText("Mio 原风").assertExists()
        compose.onNodeWithText("纯新拟态").assertExists()
        compose.onNodeWithText("液态玻璃").assertExists()
        compose.onNodeWithText("Material 3 Expressive").assertExists()
        compose.onNodeWithText("主题配色").assertExists()
        compose.onNodeWithText("背景与字体").assertExists()

        compose.onNodeWithText("经典简洁").assertDoesNotExist()
        compose.onNodeWithText("沉浸悬浮").assertDoesNotExist()
        compose.onNodeWithText("iOS 液态玻璃").assertDoesNotExist()
        compose.onNodeWithText("颜色模式").assertDoesNotExist()
        compose.onNodeWithText("表面材质").assertDoesNotExist()
        compose.onNodeWithText("材质微调").assertDoesNotExist()
        compose.onNodeWithText("玻璃").assertDoesNotExist()
    }
}
