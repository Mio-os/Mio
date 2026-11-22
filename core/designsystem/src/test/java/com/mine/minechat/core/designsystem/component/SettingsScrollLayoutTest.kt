package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.PageLayoutMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 进阶透明顶栏公共骨架滚动回归（Robolectric / JVM）：
// 覆盖状态机边界、短单页、空态页与短页签页上滑收起大标题、下滑还原。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettingsScrollLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `大标题折叠状态机按上下限消耗位移并可完整还原`() {
        val state = CollapsibleTitleState(largeTitlePx = 100f)
        assertEquals(0f, state.collapseProgress, 0.001f)
        assertEquals(-60f, state.consumeUp(-60f), 0.001f)
        assertEquals(0.6f, state.collapseProgress, 0.001f)
        assertEquals(-40f, state.consumeUp(-90f), 0.001f)
        assertEquals(1f, state.collapseProgress, 0.001f)
        assertEquals(0f, state.consumeUp(-20f), 0.001f)
        assertEquals(100f, state.consumeDown(150f), 0.001f)
        assertEquals(0f, state.collapseProgress, 0.001f)
    }

    @Test
    fun `进阶单页短内容也可上滑收起大标题并下拉还原`() {
        setAdvancedContent {
            SettingsPage(title = "数据详情", onBack = {}) {
                Text("卡片内容", modifier = Modifier.testTag("card").height(120.dp))
            }
        }
        val initialTop = nodeTop("card")
        compose.onNodeWithTag("card").performTouchInput { swipeUp() }
        compose.waitForIdle()
        val collapsedTop = nodeTop("card")
        assertTrue("短单页上滑后内容应上移（initial=$initialTop, collapsed=$collapsedTop）", collapsedTop < initialTop - 20.dp)

        compose.onNodeWithTag("card").performTouchInput { swipeDown() }
        compose.waitForIdle()
        val restoredTop = nodeTop("card")
        assertTrue("短单页下拉后内容应回落（collapsed=$collapsedTop, restored=$restoredTop）", restoredTop > collapsedTop + 20.dp)
    }

    @Test
    fun `进阶多页短页签也可上滑推收大标题并下拉还原`() {
        setAdvancedContent {
            SettingsTabsPage(
                title = "工作环境",
                onBack = {},
                tabs = listOf("配置", "文件"),
                selectedTab = 0,
            ) { page ->
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("tab_scroll_$page")
                        .verticalScroll(rememberScrollState())
                        .padding(top = LocalSettingsTabsTopInset.current, bottom = Dimens.segmentTabClearance),
                ) {
                    Text("容器配置", modifier = Modifier.testTag("tab_card_$page").height(100.dp))
                }
            }
        }
        val initialTop = nodeTop("tab_card_0")
        compose.onNodeWithTag("tab_scroll_0").performTouchInput { swipeUp() }
        compose.waitForIdle()
        val collapsedTop = nodeTop("tab_card_0")
        assertTrue("短页签上滑后内容应上移（initial=$initialTop, collapsed=$collapsedTop）", collapsedTop < initialTop - 20.dp)

        compose.onNodeWithTag("tab_scroll_0").performTouchInput { swipeDown() }
        compose.waitForIdle()
        val restoredTop = nodeTop("tab_card_0")
        assertTrue("短页签下拉后内容应回落（collapsed=$collapsedTop, restored=$restoredTop）", restoredTop > collapsedTop + 20.dp)
    }

    @Test
    fun `进阶空态页居中且可上滑收起大标题并下拉还原`() {
        setAdvancedContent {
            SettingsPage(title = "空列表页", onBack = {}, contentScrollable = false) {
                EmptyStateHint(
                    text = "暂无",
                    modifier = Modifier.fillMaxSize().testTag("empty"),
                )
            }
        }
        val initialTitleTop = compose.onAllNodesWithText("空列表页")[0].getUnclippedBoundsInRoot().top
        compose.onNodeWithTag("empty").performTouchInput { swipeUp() }
        compose.waitForIdle()
        val collapsedTitleTop = compose.onAllNodesWithText("空列表页")[0].getUnclippedBoundsInRoot().top
        assertTrue(
            "空态页上滑后标题应切换至顶栏胶囊（initial=$initialTitleTop, collapsed=$collapsedTitleTop）",
            collapsedTitleTop < initialTitleTop - 20.dp,
        )

        compose.onNodeWithTag("empty").performTouchInput { swipeDown() }
        compose.waitForIdle()
        val restoredTitleTop = compose.onAllNodesWithText("空列表页")[0].getUnclippedBoundsInRoot().top
        assertTrue(
            "空态页下拉后大标题应恢复展开（collapsed=$collapsedTitleTop, restored=$restoredTitleTop）",
            restoredTitleTop > collapsedTitleTop + 20.dp,
        )
    }

    private fun setAdvancedContent(content: @Composable () -> Unit) {
        compose.setContent {
            MineChatTheme {
                CompositionLocalProvider(LocalPageLayoutMode provides PageLayoutMode.Advanced) {
                    content()
                }
            }
        }
        compose.waitForIdle()
    }

    private fun nodeTop(tag: String): Dp =
        compose.onNodeWithTag(tag).getUnclippedBoundsInRoot().top
}
