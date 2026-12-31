package com.mine.mio.feature.settings

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ThemeColorMode
import com.mine.mio.core.model.newCustomThemeTemplate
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
            MioTheme {
                SettingsThemeCreateScreenContent(SettingsThemeCreateUiState(newCustomThemeTemplate(mode)))
            }
        }
        compose.waitForIdle()
    }
}
