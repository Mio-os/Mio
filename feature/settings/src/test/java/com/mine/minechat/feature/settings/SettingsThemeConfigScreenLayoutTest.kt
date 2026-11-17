package com.mine.minechat.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.withBakedSchemes
import com.mine.minechat.core.model.ThemeColorMode
import com.mine.minechat.core.model.ThemeSettings
import com.mine.minechat.core.model.newCustomThemeTemplate
import com.mine.minechat.feature.settings.component.CustomThemeList
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import com.mine.minechat.core.designsystem.R as DesignR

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

    // 动态颜色开启：预设网格与自定义列表都不渲染，只留 EmptyStateHint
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

    @Test
    fun `左侧选中语义切换且色块卡片及标题尺寸稳定`() {
        val first = newCustomThemeTemplate(ThemeColorMode.One)
            .copy(id = "blue", name = "蓝色主题")
            .withBakedSchemes()
        val second = newCustomThemeTemplate(ThemeColorMode.One).copy(id = "legacy", name = "旧主题")
        val themes = listOf(first, second)
        val selectedId = mutableStateOf(first.id)
        compose.setContent {
            MineChatTheme {
                Column {
                    CustomThemeList(
                        customThemes = themes,
                        selectedThemeId = selectedId.value,
                        onThemeSelect = {},
                        onEditClick = {},
                        onDeleteRequest = {},
                    )
                }
            }
        }

        val resources = RuntimeEnvironment.getApplication().resources
        val more = resources.getString(DesignR.string.common_more)
        val moreButton = hasClickAction() and hasAnyDescendant(hasContentDescription(more))
        val cards = themes.map { theme ->
            compose.onNode(hasClickAction() and hasAnyDescendant(hasText(theme.name)), useUnmergedTree = true)
        }
        val swatches = themes.zip(cards).map { (theme, card) ->
            val apply = resources.getString(R.string.settings_apply_custom_theme, theme.name)
            card.assert(hasAnyDescendant(moreButton))
            card.assert(hasAnyDescendant(hasContentDescription(apply) and hasClickAction()))
            compose.onNodeWithContentDescription(apply, useUnmergedTree = true)
        }
        val measured = cards + themes.map { compose.onNodeWithText(it.name, useUnmergedTree = true) }
        val before = measured.map { it.fetchSemanticsNode().boundsInRoot }
        swatches[0].assertIsSelected()
        swatches[1].assertIsNotSelected()
        swatches.forEach { it.assertWidthIsEqualTo(40.dp).assertHeightIsEqualTo(40.dp) }

        compose.runOnIdle { selectedId.value = second.id }

        swatches[0].assertIsNotSelected()
        swatches[1].assertIsSelected()
        swatches.forEach { it.assertWidthIsEqualTo(40.dp).assertHeightIsEqualTo(40.dp) }
        assertEquals(before, measured.map { it.fetchSemanticsNode().boundsInRoot })
    }
}
