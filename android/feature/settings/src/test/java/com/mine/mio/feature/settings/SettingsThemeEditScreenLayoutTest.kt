package com.mine.mio.feature.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.mine.mio.core.designsystem.theme.ColorSchemeArgbSize
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.ThemeColorSlot
import com.mine.mio.core.model.CustomTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w420dp-h900dp")
class SettingsThemeEditScreenLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun `全局暗色可显示明色草稿`() =
        composePage(globalDark = true, page = ThemePalettePage.Light, expectedPrimary = "#E7E8F0")

    @Test fun `全局浅色可显示暗色草稿`() =
        composePage(globalDark = false, page = ThemePalettePage.Dark, expectedPrimary = "#222636")

    @Test
    fun missing() {
        compose.setContent {
            MioTheme { SettingsThemeEditScreenContent(SettingsThemeEditUiState(error = ThemeEditError.Missing)) }
        }
        compose.waitForIdle()
    }

    private fun composePage(globalDark: Boolean, page: ThemePalettePage, expectedPrimary: String) {
        val theme = CustomTheme(
            name = "Saved",
            lightSchemeArgb = palette(0xFFE7E8F0L),
            darkSchemeArgb = palette(0xFF222636L),
        )
        compose.setContent {
            MioTheme(darkTheme = globalDark) {
                SettingsThemeEditScreenContent(SettingsThemeEditUiState(draft = theme, page = page))
            }
        }
        compose.onNodeWithText(expectedPrimary, useUnmergedTree = true).assertIsDisplayed()
    }

    private fun palette(primary: Long): List<Long> = List(ColorSchemeArgbSize) { index ->
        if (index == ThemeColorSlot.Primary.argbIndex) primary else 0xFF808080L
    }
}
