package com.mine.mio.feature.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.SidebarMode
import com.mine.mio.feature.settings.component.SidebarModeChip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    @Test
    fun `SlideSelectChip 支持轻点循环切换且触控高度不小于44dp`() {
        var mode by mutableStateOf(SidebarMode.Overlay)
        compose.setContent {
            MioTheme {
                SidebarModeChip(current = mode, onSelect = { mode = it })
            }
        }
        compose.waitForIdle()
        val chip = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription))
        val bounds = chip.getUnclippedBoundsInRoot()
        assertTrue(
            "SlideSelectChip 高度须 >= 44dp (实测 ${bounds.bottom - bounds.top})",
            (bounds.bottom - bounds.top) >= 44.dp,
        )
        chip.performClick()
        compose.waitForIdle()
        assertEquals(SidebarMode.Push, mode)
    }
}