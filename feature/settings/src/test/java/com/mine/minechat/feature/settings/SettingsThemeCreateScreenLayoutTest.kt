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

// 创建/编辑自定义主题页 Compose 布局冒烟（Robolectric）：新建一/两/三色、编辑已存在、编辑未命中五分支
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

    // 编辑态但列表里没有该 id：走空骨架页提前返回分支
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