package com.mine.minechat.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.component.AppPopoverState
import com.mine.minechat.core.designsystem.component.rememberAppPopoverState
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.preset.ClaudePreset
import com.mine.minechat.core.designsystem.theme.preset.MacaronPreset
import com.mine.minechat.core.designsystem.theme.preset.PineInkPreset
import com.mine.minechat.core.designsystem.theme.toArgbList
import com.mine.minechat.core.designsystem.theme.withBakedSchemes
import com.mine.minechat.core.model.ThemeColorMode
import com.mine.minechat.core.model.ThemeSettings
import com.mine.minechat.core.model.newCustomThemeTemplate
import com.mine.minechat.feature.settings.component.CustomThemeList
import com.mine.minechat.feature.settings.component.CustomThemeMoreMenu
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
    fun `三点菜单展开后只有删除且尚未请求确认`() {
        lateinit var menu: AppPopoverState
        var deleteRequests = 0
        compose.setContent {
            MineChatTheme {
                menu = rememberAppPopoverState(initiallyExpanded = true)
                CustomThemeMoreMenu(onDelete = { deleteRequests++ }, menu = menu)
            }
        }

        val resources = RuntimeEnvironment.getApplication().resources
        val delete = resources.getString(DesignR.string.common_delete)
        val menuPopup = isPopup() and hasAnyDescendant(hasText(delete))
        val menuActions = compose.onAllNodes(hasAnyAncestor(menuPopup) and hasClickAction())
        menuActions.assertCountEquals(1)
        menuActions[0].assert(hasText(delete))
        compose.onNodeWithText(resources.getString(R.string.settings_theme_delete_title)).assertDoesNotExist()

        compose.runOnIdle {
            assertEquals(0, deleteRequests)
            menu.dismiss()
        }
        compose.onNodeWithText(delete).assertDoesNotExist()
    }

    @Test
    fun `主题配置页切换主题时页面配色实时跟随全局更新`() {
        val currentThemeId = mutableStateOf(ClaudePreset.id)
        var observedPrimary = Color.Unspecified
        var observedSurfaceContainer = Color.Unspecified
        compose.setContent {
            MineChatTheme(themeId = currentThemeId.value, darkTheme = false) {
                SettingsThemeConfigScreen(
                    viewModel = settingsLayoutViewModel(theme = ThemeSettings(themeId = currentThemeId.value)),
                    onBack = {},
                )
                val scheme = MaterialTheme.colorScheme
                SideEffect {
                    observedPrimary = scheme.primary
                    observedSurfaceContainer = scheme.surfaceContainer
                }
            }
        }
        compose.waitForIdle()
        assertEquals(ClaudePreset.standardLight.primary, observedPrimary)

        compose.runOnIdle { currentThemeId.value = MacaronPreset.id }
        compose.mainClock.advanceTimeBy(500L)
        compose.waitForIdle()
        assertEquals(MacaronPreset.standardLight.primary, observedPrimary)
        assertEquals(MacaronPreset.standardLight.surfaceContainer, observedSurfaceContainer)

        compose.runOnIdle { currentThemeId.value = PineInkPreset.id }
        compose.mainClock.advanceTimeBy(500L)
        compose.waitForIdle()
        assertEquals(PineInkPreset.standardLight.primary, observedPrimary)
        assertEquals(PineInkPreset.standardLight.surfaceContainer, observedSurfaceContainer)
    }

    @Test
    fun `左侧选中语义切换且色块卡片及标题尺寸稳定`() {
        val page = darkColorScheme(surfaceBright = Color(0xFF303030), primary = Color(0xFF121212))
        val edge = Color(0xFF454545)
        val swatch = darkColorScheme(
            primary = Color.White,
            primaryContainer = edge,
            secondaryContainer = edge,
            tertiaryContainer = edge,
        )
        val first = newCustomThemeTemplate(ThemeColorMode.One)
            .copy(id = "blue", name = "蓝色主题", darkSchemeArgb = swatch.toArgbList())
        val second = newCustomThemeTemplate(ThemeColorMode.One).copy(id = "legacy", name = "旧主题")
        val themes = listOf(first, second)
        val selectedId = mutableStateOf(first.id)
        compose.setContent {
            MineChatTheme(darkTheme = true) {
                MaterialTheme(colorScheme = page) {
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
