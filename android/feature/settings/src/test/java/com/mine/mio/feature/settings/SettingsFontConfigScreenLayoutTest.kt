package com.mine.mio.feature.settings

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.FontSettings
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 阅读排版页 Compose 布局与 1 包 1 字体收口守门（Robolectric）：
// 仅展示风格随包字体说明、字号与字重，严禁回流预设字体家族选择与外部自定义字体导入入口。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettingsFontConfigScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `阅读排版页仅保留字号字重与随包字体说明不含字体家族与导入入口`() {
        compose.setContent {
            MioTheme {
                SettingsFontConfigScreen(
                    viewModel = settingsLayoutViewModel(
                        font = FontSettings(fontSize = 18, fontWeight = 500),
                    ),
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("风格随包字体").assertExists()
        compose.onNodeWithText("字体大小").assertExists()
        compose.onNodeWithText("字体粗细").assertExists()
        compose.onNodeWithText("18").assertExists()
        compose.onNodeWithText("预设字体").assertDoesNotExist()
        compose.onNodeWithText("自定义字体").assertDoesNotExist()
        compose.onNodeWithText("新建").assertDoesNotExist()
    }
}
