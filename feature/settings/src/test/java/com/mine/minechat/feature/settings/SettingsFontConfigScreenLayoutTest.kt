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

// 字体配置页 Compose 布局冒烟（Robolectric）：空列表 / 有数据两条分支各钉一条
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettingsFontConfigScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    // 空态：无自定义字体组（默认值即空）
    @Test
    fun `字体配置页空态能完成布局`() {
        compose.setContent {
            MineChatTheme {
                SettingsFontConfigScreen(
                    viewModel = settingsLayoutViewModel(),
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
    }

    // 有数据：一组自定义字体（选中态 = 与 fontGroupId 相同）
    @Test
    fun `字体配置页有数据能完成布局`() {
        compose.setContent {
            MineChatTheme {
                SettingsFontConfigScreen(
                    viewModel = settingsLayoutViewModel(
                        font = FontSettings(
                            fontGroupId = "custom-1",
                            customFontGroups = listOf(
                                CustomFontGroup(
                                    id = "custom-1",
                                    name = "我的字体",
                                    latinPath = "latin.ttf",
                                    cjkPath = "cjk.ttf",
                                ),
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