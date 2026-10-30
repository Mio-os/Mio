package com.mine.minechat.feature.settings

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.withBakedSchemes
import com.mine.minechat.core.model.ThemeColorMode
import com.mine.minechat.core.model.ThemeSettings
import com.mine.minechat.core.model.newCustomThemeTemplate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 主题配置页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`：不点、不测外观——判断的是「这棵树能不能被测量」。
 *
 * 三条分支各钉一条：
 * 1. **常态 + 自定义列表为空** → 预设主题网格 + 区块头 + `EmptyStateHint`；
 * 2. **动态颜色开启** → 两区块整段隐藏，只留一条 in-flow 提示（不同的树形）；
 * 3. **有自定义主题** → 逐条 `CardGroup` 行（四象限色块 + 编辑/删除）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettingsThemeConfigScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `主题配置页空态能完成布局`() {
        compose.setContent {
            MineChatTheme {
                SettingsThemeConfigScreen(
                    viewModel = settingsLayoutViewModel(),
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
    }

    /** 动态颜色开启：预设网格与自定义列表都不渲染，只留 `EmptyStateHint`。 */
    @Test
    fun `主题配置页动态颜色开启能完成布局`() {
        compose.setContent {
            MineChatTheme {
                SettingsThemeConfigScreen(
                    viewModel = settingsLayoutViewModel(
                        theme = ThemeSettings(dynamicColor = true),
                    ),
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun `主题配置页有自定义主题能完成布局`() {
        compose.setContent {
            MineChatTheme {
                SettingsThemeConfigScreen(
                    viewModel = settingsLayoutViewModel(
                        theme = ThemeSettings(
                            themeId = "custom-1",
                            customThemes = listOf(
                                newCustomThemeTemplate(ThemeColorMode.One)
                                    .copy(id = "custom-1", name = "我的主题")
                                    .withBakedSchemes(),
                            ),
                        ),
                    ),
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
    }
}