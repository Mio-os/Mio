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
 * 创建/编辑自定义主题页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`：不点、不测外观——判断的是「这棵树能不能被测量」。
 *
 * 分支维度：
 * 1. **新建 一色 / 两色 / 三色** —— 取色圈个数与顶栏动作不同（一色才有调色板按钮）；
 * 2. **编辑已存在** —— 从已存主题回显（名称 + 种子 + 规范）；
 * 3. **编辑未命中** —— `editingTheme == null` 提前返回的空骨架页（内容槽为空）。
 *
 * 取色器 / 滚轮弹窗都要点击才出现，冒烟测试不点 ⇒ 不覆盖。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettingsThemeCreateScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    private fun createScreen(mode: ThemeColorMode) {
        compose.setContent {
            MineChatTheme {
                SettingsThemeCreateScreen(
                    themeId = null,
                    colorMode = mode,
                    viewModel = settingsLayoutViewModel(),
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun `主题新建页一色能完成布局`() {
        createScreen(ThemeColorMode.One)
    }

    @Test
    fun `主题新建页两色能完成布局`() {
        createScreen(ThemeColorMode.Two)
    }

    @Test
    fun `主题新建页三色能完成布局`() {
        createScreen(ThemeColorMode.Three)
    }

    @Test
    fun `主题编辑页能完成布局`() {
        compose.setContent {
            MineChatTheme {
                SettingsThemeCreateScreen(
                    themeId = "custom-1",
                    colorMode = ThemeColorMode.One,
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

    /** 编辑态但列表里没有该 id：走空骨架页提前返回分支（空内容 + 自带滚动）。 */
    @Test
    fun `主题编辑页空态能完成布局`() {
        compose.setContent {
            MineChatTheme {
                SettingsThemeCreateScreen(
                    themeId = "missing",
                    colorMode = ThemeColorMode.One,
                    viewModel = settingsLayoutViewModel(),
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
    }
}