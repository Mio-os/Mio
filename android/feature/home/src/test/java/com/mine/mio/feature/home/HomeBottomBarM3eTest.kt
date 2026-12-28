package com.mine.mio.feature.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.DelegatingPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.FloatingPageChromeRenderer
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioHomeNavCenterAction
import com.mine.mio.core.designsystem.theme.style.MioHomeNavTabItem
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.PressFeedback
import com.mine.mio.core.designsystem.theme.style.StyleMotionTokens
import com.mine.mio.core.designsystem.theme.style.StylePackRegistry
import com.mine.mio.core.designsystem.theme.style.rememberSurfaceEngine
import com.mine.mio.feature.home.component.DEFAULT_HOME_INDICATOR_TAG
import com.mine.mio.feature.home.component.HomeBottomBar
import com.mine.mio.feature.home.component.HomeTabSwitchState
import com.mine.mio.feature.home.component.rememberHomeTabSwitchState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
            MioTheme(styleKit = StylePackRegistry.M3e) {
                val engine = rememberSurfaceEngine(StylePackRegistry.M3e)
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
            MioTheme(styleKit = StylePackRegistry.M3e) {
                val engine = rememberSurfaceEngine(StylePackRegistry.M3e)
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
            MioTheme(styleKit = StylePackRegistry.M3e) {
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

    @Test
    fun homeBottomBarDelegatesToChromeRendererWithoutChromaticLensBypass() {
        var scenario by mutableIntStateOf(0)
        var homeClicks = 0
        var settingsClicks = 0
        var chatClicks = 0

        val noBypassPack = StylePackRegistry.LiquidGlass.copy(
            id = "test_home_bar_no_chromatic_bypass",
            chromeRenderer = FloatingPageChromeRenderer,
        )
        val customChrome = object : DelegatingPageChromeRenderer(FloatingPageChromeRenderer) {
            @Composable
            override fun HomeBottomBar(
                tabs: List<MioHomeNavTabItem>,
                selectedTabIndex: Int,
                centerAction: MioHomeNavCenterAction,
                pagerPosition: (() -> Float)?,
                glassBackdrop: Backdrop?,
                modifier: Modifier,
                defaultContent: @Composable () -> Unit,
            ) {
                Text("自定义主页底栏", modifier = Modifier.testTag("custom_home_bottom_bar"))
            }
        }
        val customPack = StylePackRegistry.Original.copy(
            id = "test_home_bar_custom_chrome",
            chromeRenderer = customChrome,
        )

        compose.setContent {
            val pack = when (scenario) {
                0 -> noBypassPack
                1 -> StylePackRegistry.LiquidGlass
                else -> customPack
            }
            MioTheme(styleKit = pack, allowGlass = true) {
                val backdrop = rememberCanvasBackdrop { drawRect(Color.White) }
                Box(modifier = Modifier.size(360.dp, 400.dp)) {
                    HomeBottomBar(
                        selectedTab = HomeTab.Home,
                        onHomeClick = { homeClicks++ },
                        onPetsClick = {},
                        onPlusClick = { chatClicks++ },
                        onCreationClick = {},
                        onSettingsClick = { settingsClicks++ },
                        glassBackdrop = backdrop,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }
        }
        compose.waitForIdle()

        // 场景 0：即使 pack 声明了 navUsesChromaticLens，只要 chromeRenderer 未接管，
        // HomeBottomBar 默认路径绝不得含 navUsesChromaticLens / liquidGlass 旁路，且外部 Alignment.BottomCenter 单次生效。
        assertFalse(
            "HomeBottomBar 默认路径严禁包含 navUsesChromaticLens/liquidGlass 旁路",
            hasBackdropModifier(compose.onNodeWithTag("mio_home_tab_home").fetchSemanticsNode()),
        )
        val defaultBarBottom = compose.onNodeWithTag(DEFAULT_HOME_INDICATOR_TAG).getUnclippedBoundsInRoot().bottom
        assertTrue(
            "HomeBottomBar 默认路径应由 chromeRenderer 单次承接 Alignment.BottomCenter 贴底 (bottom=$defaultBarBottom)",
            defaultBarBottom > 300.dp,
        )

        // 场景 1：LiquidGlassPack 通过自身 LiquidGlassPageChromeRenderer 接管液态玻璃透镜底栏
        compose.runOnIdle { scenario = 1 }
        compose.waitForIdle()
        compose.onNodeWithTag("mio_liquid_glass_home_lens").assertIsDisplayed()
        assertTrue(
            "LiquidGlassPack 底栏必须经 LiquidGlassPageChromeRenderer 挂载液态玻璃 backdrop",
            hasBackdropModifier(compose.onNodeWithTag("mio_home_tab_home").fetchSemanticsNode()),
        )
        compose.onNodeWithTag("mio_home_tab_home").performClick()
        compose.onNodeWithTag("mio_home_tab_settings").performClick()
        compose.onNodeWithTag("mio_home_tab_chat").performClick()
        compose.waitForIdle()
        assertEquals(1, homeClicks)
        assertEquals(1, settingsClicks)
        assertEquals(1, chatClicks)

        // 场景 2：自定义 StylePack.chromeRenderer 完整替换底栏壳体
        compose.runOnIdle { scenario = 2 }
        compose.waitForIdle()
        compose.onNodeWithTag("custom_home_bottom_bar").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithTag("mio_home_tab_home").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun instantParadigmSnapsHomeBottomBarIndicatorAndTabSwitchWithZeroSpring() {
        val instantPack = StylePackRegistry.Original.copy(
            id = "test_home_bar_instant_pack",
            tokens = StylePackRegistry.Original.tokens.copy(
                motion = StyleMotionTokens(
                    paradigm = MotionParadigm.Instant,
                    pressFeedback = PressFeedback.None,
                    colorTransitionMs = 0,
                ),
            ),
        )
        var selectedTab by mutableStateOf(HomeTab.Home)
        var orbClicks = 0
        var settingsClicks = 0
        lateinit var switchState: HomeTabSwitchState
        lateinit var capturedPagerState: androidx.compose.foundation.pager.PagerState

        compose.mainClock.autoAdvance = false
        try {
            compose.setContent {
                MioTheme(styleKit = instantPack, allowGlass = false) {
                    val pagerState = rememberPagerState(initialPage = 0, pageCount = { HomeTab.entries.size })
                    capturedPagerState = pagerState
                    switchState = rememberHomeTabSwitchState(pagerState)
                    Column {
                        HorizontalPager(
                            state = pagerState,
                            modifier = Modifier.size(360.dp, 120.dp),
                        ) { page ->
                            Text("instant_page_$page")
                        }
                        HomeBottomBar(
                            selectedTab = selectedTab,
                            onHomeClick = { selectedTab = HomeTab.Home },
                            onPetsClick = { selectedTab = HomeTab.Pets },
                            onPlusClick = { orbClicks++ },
                            onCreationClick = { selectedTab = HomeTab.Creation },
                            onSettingsClick = {
                                selectedTab = HomeTab.Settings
                                settingsClicks++
                            },
                            pagerPosition = null,
                        )
                    }
                }
            }
            compose.mainClock.advanceTimeByFrame()

            val startLeft = compose.onNodeWithTag(DEFAULT_HOME_INDICATOR_TAG).getUnclippedBoundsInRoot().left

            // 1) 无外部 pagerPosition 时切换 selectedTab，Instant 范式必须首帧直落终点，零 tween/spring 拖尾
            compose.runOnIdle {
                selectedTab = HomeTab.Settings
                Snapshot.sendApplyNotifications()
            }
            compose.waitForIdle()
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            val afterOneFrameLeft = compose.onNodeWithTag(DEFAULT_HOME_INDICATOR_TAG).getUnclippedBoundsInRoot().left
            compose.mainClock.advanceTimeBy(400)
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            val settledLeft = compose.onNodeWithTag(DEFAULT_HOME_INDICATOR_TAG).getUnclippedBoundsInRoot().left
            assertTrue(
                "Instant 切换至 Settings 后指示器应右移至末槽 (start=$startLeft, oneFrame=$afterOneFrameLeft)",
                afterOneFrameLeft > startLeft + 100.dp,
            )
            assertEquals(
                "Instant 范式下首帧即应完全到位，后续 400ms 不得再移动",
                settledLeft.value,
                afterOneFrameLeft.value,
                0.5f,
            )

            // 2) rememberHomeTabSwitchState 在 Instant 范式下切页零淡出、零超调、无 3f->0f->3f 回跳且真实翻页
            compose.runOnIdle {
                switchState.selectTab(HomeTab.Settings)
                Snapshot.sendApplyNotifications()
            }
            compose.waitForIdle()
            assertEquals(3f, switchState.barPosition(), 0.001f)
            assertEquals(1f, switchState.contentAlpha(), 0.001f)
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            assertEquals(HomeTab.Settings.ordinal, capturedPagerState.currentPage)
            assertEquals(HomeTab.Settings, switchState.selectedTab)
            assertEquals(3f, switchState.barPosition(), 0.001f)
            assertEquals(1f, switchState.contentAlpha(), 0.001f)

            // 3) 统一走 mioPressFeedback 的槽位与中央球交互保持完整可用
            compose.onNodeWithTag("mio_home_tab_chat").performClick()
            compose.onNodeWithTag("mio_home_tab_settings").performClick()
            compose.mainClock.advanceTimeByFrame()
            assertEquals(1, orbClicks)
            assertEquals(1, settingsClicks)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    private fun hasBackdropModifier(node: SemanticsNode): Boolean =
        generateSequence(node.layoutInfo) { it.parentInfo }.any { info ->
            info.getModifierInfo().any { modInfo ->
                modInfo.modifier::class.java.name.startsWith("com.kyant.backdrop.")
            }
        }
}
