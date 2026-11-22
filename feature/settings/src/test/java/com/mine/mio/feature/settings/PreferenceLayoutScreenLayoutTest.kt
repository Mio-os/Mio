package com.mine.mio.feature.settings

import androidx.compose.ui.test.junit4.createComposeRule
import com.mine.mio.core.designsystem.theme.MioTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PreferenceLayoutScreenLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `布局偏好页能完成布局`() {
        compose.setContent {
            MioTheme {
                PreferenceLayoutScreen(
                    viewModel = settingsLayoutViewModel(),
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
    }
}