package com.mine.minechat.feature.settings

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.ColorSchemeArgbSize
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.CustomTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettingsThemeEditScreenLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun light() = composePage(ThemePalettePage.Light)

    @Test fun dark() = composePage(ThemePalettePage.Dark)

    @Test
    fun missing() {
        compose.setContent {
            MineChatTheme { SettingsThemeEditScreenContent(SettingsThemeEditUiState(error = ThemeEditError.Missing)) }
        }
        compose.waitForIdle()
    }

    private fun composePage(page: ThemePalettePage) {
        val theme = CustomTheme(
            name = "Saved",
            lightSchemeArgb = List(ColorSchemeArgbSize) { 0xFFE7E8F0L },
            darkSchemeArgb = List(ColorSchemeArgbSize) { 0xFF222636L },
        )
        compose.setContent { SettingsThemeEditScreenContent(SettingsThemeEditUiState(draft = theme, page = page)) }
        compose.waitForIdle()
    }
}
