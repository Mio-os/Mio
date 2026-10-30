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

/**
 * 新建/编辑自定义字体组页 **Compose 布局冒烟**（Robolectric / JVM）。
 *
 * 只 `setContent` + `waitForIdle`：不点、不测外观——判断的是「这棵树能不能被测量」。
 *
 * 三条分支各钉一条：
 * 1. **新建**（`fontGroupId = null`）→ 表单（名称 + 字体预览 + 两个字体槽 + 保存）；
 * 2. **编辑已存在**（列表里查得到）→ 同一表单回显已有名称 / 槽位；
 * 3. **编辑未命中**（`editingGroup == null`）→ 先行返回的空骨架页
 *    （`SettingsPage {}`，**内容槽为空**，是「空内容 + 自带滚动」这个组合的独立回归点）。
 */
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

    /** 编辑态但列表里没有该 id（数据尚未加载 / 已被删）：走空骨架页提前返回分支。 */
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