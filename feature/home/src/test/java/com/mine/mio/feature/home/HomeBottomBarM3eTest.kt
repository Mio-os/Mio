package com.mine.mio.feature.home

import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioStyleKits
import com.mine.mio.core.designsystem.theme.style.rememberSurfaceEngine
import com.mine.mio.core.model.SurfacePackRecipes
import com.mine.mio.feature.home.component.HomeBottomBar
import com.mine.mio.feature.home.component.HomeTabSwitchState
import com.mine.mio.feature.home.component.rememberHomeTabSwitchState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    @Test
    fun m3eHomeBottomBarTracksNonNullPagerPositionAndOrbPressMorphsSmoothly() {
        var pagerPos by mutableFloatStateOf(0f)
        var homeClicks = 0
        var settingsClicks = 0

        compose.mainClock.autoAdvance = false
        compose.setContent {
            MioTheme(styleKit = MioStyleKits.M3e) {
                val engine = rememberSurfaceEngine(SurfacePackRecipes.Tonal, MioStyleKits.M3e)
                CompositionLocalProvider(LocalSurfaceEngine provides engine) {
                    HomeBottomBar(
                        selectedTab = HomeTab.Home,
                        onHomeClick = { homeClicks++ },
                        onPetsClick = {},
                        onPlusClick = {},
                        onCreationClick = {},
                        onSettingsClick = { settingsClicks++ },
                        pagerPosition = { pagerPos },
                    )
                }
            }
        }
        compose.mainClock.advanceTimeByFrame()

        val indicatorAtStart = compose.onNodeWithTag("mio_m3e_home_indicator").getUnclippedBoundsInRoot().left
        compose.runOnIdle { pagerPos = 3f }
        compose.mainClock.advanceTimeByFrame()
        val indicatorAtEnd = compose.onNodeWithTag("mio_m3e_home_indicator").getUnclippedBoundsInRoot().left
        assertTrue(
            "Expected indicator to move right with non-null pagerPosition (start=$indicatorAtStart, end=$indicatorAtEnd)",
            indicatorAtEnd > indicatorAtStart + 100.dp,
        )

        // Hold down the center orb mid-spring to confirm Morph renders smoothly across press frames.
        compose.onNodeWithTag("mio_home_tab_chat").performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(48)
        compose.onNodeWithTag("mio_home_tab_chat").assertIsDisplayed()
        compose.onNodeWithTag("mio_home_tab_chat").performTouchInput { up() }
        compose.mainClock.advanceTimeBy(200)

        compose.onNodeWithTag("mio_home_tab_home").performClick()
        compose.onNodeWithTag("mio_home_tab_settings").performClick()
        compose.mainClock.advanceTimeByFrame()
        assertEquals(1, homeClicks)
        assertEquals(1, settingsClicks)
    }

    @Test
    fun homeTabSwitchStateUsesExpressiveSpringUnderM3e() {
        lateinit var switchState: HomeTabSwitchState
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MioTheme(styleKit = MioStyleKits.M3e) {
                val pagerState = rememberPagerState(initialPage = 0, pageCount = { HomeTab.entries.size })
                switchState = rememberHomeTabSwitchState(pagerState)
            }
        }
        compose.mainClock.advanceTimeByFrame()

        var observedOvershootOrFastProgress = false
        compose.runOnIdle { switchState.selectTab(HomeTab.Settings) }
        repeat(40) {
            compose.mainClock.advanceTimeBy(16)
            if (switchState.barPosition() > 3.01f) observedOvershootOrFastProgress = true
        }
        assertEquals(HomeTab.Settings, switchState.selectedTab)
        assertTrue(
            "Expected M3E fastSpatialSpec spring overshoot beyond target 3.0f during tab click",
            observedOvershootOrFastProgress,
        )
    }
}
