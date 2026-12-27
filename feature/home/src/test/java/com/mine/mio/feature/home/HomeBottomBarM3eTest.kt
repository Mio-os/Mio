package com.mine.mio.feature.home

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioStyleKits
import com.mine.mio.core.designsystem.theme.style.rememberSurfaceEngine
import com.mine.mio.core.model.SurfacePackRecipes
import com.mine.mio.feature.home.component.HomeBottomBar
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HomeBottomBarM3eTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun m3eHomeBottomBarDisplaysAllFiveTagsAndInvokesCallbacksWithAccessibleTargets() {
        var selectedTab by mutableStateOf(HomeTab.Home)
        var homeClicks = 0
        var petsClicks = 0
        var chatClicks = 0
        var creationClicks = 0
        var settingsClicks = 0

        compose.setContent {
            MioTheme(styleKit = MioStyleKits.M3e) {
                val engine = rememberSurfaceEngine(SurfacePackRecipes.Tonal, MioStyleKits.M3e)
                CompositionLocalProvider(LocalSurfaceEngine provides engine) {
                    HomeBottomBar(
                        selectedTab = selectedTab,
                        onHomeClick = {
                            selectedTab = HomeTab.Home
                            homeClicks++
                        },
                        onPetsClick = {
                            selectedTab = HomeTab.Pets
                            petsClicks++
                        },
                        onPlusClick = { chatClicks++ },
                        onCreationClick = {
                            selectedTab = HomeTab.Creation
                            creationClicks++
                        },
                        onSettingsClick = {
                            selectedTab = HomeTab.Settings
                            settingsClicks++
                        },
                    )
                }
            }
        }
        compose.waitForIdle()

        val tags = listOf(
            "mio_home_tab_home",
            "mio_home_tab_pets",
            "mio_home_tab_chat",
            "mio_home_tab_creation",
            "mio_home_tab_settings",
        )
        for (tag in tags) {
            compose.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertHeightIsAtLeast(44.dp)
        }
        compose.onNodeWithTag("mio_home_tab_chat")
            .assertWidthIsAtLeast(46.dp)
            .assertHeightIsAtLeast(46.dp)

        compose.onNodeWithTag("mio_home_tab_home").performClick()
        compose.onNodeWithTag("mio_home_tab_pets").performClick()
        compose.onNodeWithTag("mio_home_tab_chat").performClick()
        compose.onNodeWithTag("mio_home_tab_creation").performClick()
        compose.onNodeWithTag("mio_home_tab_settings").performClick()
        compose.waitForIdle()

        assertEquals(1, homeClicks)
        assertEquals(1, petsClicks)
        assertEquals(1, chatClicks)
        assertEquals(1, creationClicks)
        assertEquals(1, settingsClicks)
        assertEquals(HomeTab.Settings, selectedTab)
    }
}
