package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.StylePacksTestBootstrapRule
import com.mine.mio.core.designsystem.theme.style.packs.m3e.M3ePack
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// SettingsTabsPage 切页清焦点回归（跑在真实 MioOriginalPack + M3ePack 上）。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsTabsFocusClearLayoutTest {
    private val bootstrap = StylePacksTestBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

    @Test fun switchingTabByPillClickClearsOffscreenInputFocus() {
        var focused = false
        var selectedTab by mutableIntStateOf(1)
        compose.setContent {
            MioTheme(styleKit = MioOriginalPack) {
                SettingsTabsPage(
                    title = "ComfyUI",
                    onBack = {},
                    tabs = listOf("画布", "设置"),
                    selectedTab = selectedTab,
                    onTabSelect = { selectedTab = it },
                    contentSwipeEnabled = false,
                ) { page ->
                    if (page == 0) {
                        Box(Modifier.fillMaxSize().testTag("canvas")) { Text("画布区域") }
                    } else {
                        var text by remember { mutableStateOf("http://127.0.0.1:8188") }
                        BasicTextField(
                            value = text,
                            onValueChange = { text = it },
                            modifier = Modifier
                                .testTag("settings_input")
                                .onFocusChanged { focused = it.isFocused },
                        )
                    }
                }
            }
        }
        compose.onNodeWithTag("settings_input").performClick()
        compose.runOnIdle { assertTrue("input should be focused before switching tab", focused) }

        compose.onNodeWithText("画布").performClick()
        compose.waitForIdle()
        assertFalse("switching tab must clear off-screen input focus", focused)
    }

    @Test fun swipingToAdjacentTabInM3ePackClearsOffscreenInputFocus() {
        var focused = false
        var selectedTab by mutableIntStateOf(1)
        compose.setContent {
            MioTheme(styleKit = M3ePack) {
                SettingsTabsPage(
                    title = "设置页",
                    onBack = {},
                    tabs = listOf("第一页", "第二页"),
                    selectedTab = selectedTab,
                    onTabSelect = { selectedTab = it },
                ) { page ->
                    if (page == 0) {
                        Box(Modifier.fillMaxSize()) { Text("页零") }
                    } else {
                        var text by remember { mutableStateOf("hello") }
                        Box(Modifier.fillMaxSize().testTag("page_one")) {
                            BasicTextField(
                                value = text,
                                onValueChange = { text = it },
                                modifier = Modifier
                                    .testTag("page_one_input")
                                    .onFocusChanged { focused = it.isFocused },
                            )
                        }
                    }
                }
            }
        }
        compose.onNodeWithTag("page_one_input").performClick()
        compose.runOnIdle { assertTrue(focused) }

        compose.onNodeWithTag("page_one").performTouchInput { swipeRight() }
        compose.waitForIdle()
        assertFalse("swiping to another tab must clear off-screen input focus", focused)
    }
}
