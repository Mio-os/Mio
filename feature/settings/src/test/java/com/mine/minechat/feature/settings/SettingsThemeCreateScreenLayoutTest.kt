package com.mine.minechat.feature.settings

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.ThemeColorMode
import com.mine.minechat.core.model.newCustomThemeTemplate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettingsThemeCreateScreenLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun oneSeed() = createScreen(ThemeColorMode.One)

    @Test fun twoSeeds() = createScreen(ThemeColorMode.Two)

    @Test fun threeSeeds() = createScreen(ThemeColorMode.Three)

    private fun createScreen(mode: ThemeColorMode) {
        compose.setContent {
            MineChatTheme {
                SettingsThemeCreateScreenContent(SettingsThemeCreateUiState(newCustomThemeTemplate(mode)))
            }
        }
        compose.waitForIdle()
    }
}
