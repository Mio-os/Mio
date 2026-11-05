package com.mine.minechat.feature.settings

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.CustomFontGroup
import com.mine.minechat.core.model.FontSettings
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 新建/编辑自定义字体组页 Compose 布局冒烟（Robolectric）：新建 / 编辑已存在 / 编辑未命中三条分支
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettingsFontCreateScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `字体新建页能完成布局`() {
        compose.setContent {
            MineChatTheme {
                SettingsFontCreateScreen(
                    fontGroupId = null,
                    viewModel = settingsLayoutViewModel(),
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun `字体编辑页能完成布局`() {
        compose.setContent {
            MineChatTheme {
                SettingsFontCreateScreen(
                    fontGroupId = "custom-1",
                    viewModel = settingsLayoutViewModel(
                        font = FontSettings(
                            fontGroupId = "custom-1",
                            customFontGroups = listOf(
                                CustomFontGroup(id = "custom-1", name = "我的字体", latinPath = "latin.ttf"),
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
    fun `字体编辑页空态能完成布局`() {
        compose.setContent {
            MineChatTheme {
                SettingsFontCreateScreen(
                    fontGroupId = "missing",
                    viewModel = settingsLayoutViewModel(),
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
    }
}