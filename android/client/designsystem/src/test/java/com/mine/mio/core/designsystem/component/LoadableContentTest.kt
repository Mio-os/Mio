package com.mine.mio.core.designsystem.component

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.DesignSystemFakeBootstrapRule
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LoadableContentTest {

    private val bootstrap = DesignSystemFakeBootstrapRule()
    private val compose = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(bootstrap).around(compose)

    @Test
    fun `首包未到前渲染骨架占位绝不误显暂无，首包到达后按真假空分流`() {
        var loaded by mutableStateOf(false)
        var items by mutableStateOf<List<String>>(emptyList())

        compose.setContent {
            MioTheme {
                LoadableListContent(
                    loaded = loaded,
                    isEmpty = items.isEmpty(),
                    emptyText = "暂无",
                ) {
                    Text(items.joinToString())
                }
            }
        }
        compose.waitForIdle()

        // 1. 冷加载静默窗内：绝不闪出「暂无」也不闪骨架；超过静默窗后显骨架
        assertTrue(compose.onAllNodesWithText("暂无").fetchSemanticsNodes().isEmpty())
        compose.mainClock.advanceTimeBy(DEFAULT_LOADING_GRACE_MILLIS + 50L)
        compose.waitForIdle()
        compose.onNodeWithTag(LOADABLE_SKELETON_TAG).assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("暂无").fetchSemanticsNodes().isEmpty())

        // 2. 数据到达：切真实内容，骨架消失
        compose.runOnIdle {
            items = listOf("OpenAI", "Claude")
            loaded = true
        }
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithTag(LOADABLE_SKELETON_TAG).fetchSemanticsNodes().isEmpty())
        compose.onNodeWithText("OpenAI, Claude").assertIsDisplayed()

        // 3. 确认真为空列表：才显示「暂无」
        compose.runOnIdle {
            items = emptyList()
        }
        compose.waitForIdle()
        compose.onNodeWithText("暂无").assertIsDisplayed()
    }

    @Test
    fun `快加载在静默窗内完成时不闪骨架也不闪暂无，超时慢加载才显骨架`() {
        var loaded by mutableStateOf(false)
        var items by mutableStateOf<List<String>>(emptyList())

        compose.mainClock.autoAdvance = false
        compose.setContent {
            MioTheme {
                LoadableListContent(
                    loaded = loaded,
                    isEmpty = items.isEmpty(),
                    emptyText = "暂无",
                ) {
                    Text(items.joinToString())
                }
            }
        }
        compose.mainClock.advanceTimeByFrame()

        // 0ms 与 100ms（静默窗内）：既不闪骨架，也不闪「暂无」
        assertTrue(compose.onAllNodesWithTag(LOADABLE_SKELETON_TAG).fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText("暂无").fetchSemanticsNodes().isEmpty())
        compose.mainClock.advanceTimeBy(100L)
        assertTrue(compose.onAllNodesWithTag(LOADABLE_SKELETON_TAG).fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText("暂无").fetchSemanticsNodes().isEmpty())

        // 超过静默窗（>= 150ms）仍未回包：才亮起骨架
        compose.mainClock.advanceTimeBy(100L)
        compose.onNodeWithTag(LOADABLE_SKELETON_TAG).assertIsDisplayed()

        // 回包为空：直接切标准空态，骨架消失
        loaded = true
        compose.mainClock.advanceTimeByFrame()
        assertTrue(compose.onAllNodesWithTag(LOADABLE_SKELETON_TAG).fetchSemanticsNodes().isEmpty())
        compose.onNodeWithText("暂无").assertIsDisplayed()
    }

    @Test
    fun `LoadableContent 在静默窗内不闪加载态，超时显占位，就绪后稳态渲染`() {
        var loaded by mutableStateOf(false)

        compose.mainClock.autoAdvance = false
        compose.setContent {
            MioTheme {
                LoadableContent(loaded = loaded) {
                    Text("正文内容")
                }
            }
        }
        compose.mainClock.advanceTimeByFrame()

        // 静默窗内不闪转圈
        assertTrue(compose.onAllNodesWithTag(LOADABLE_SKELETON_TAG).fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText("正文内容").fetchSemanticsNodes().isEmpty())

        // 超时后显居中加载态
        compose.mainClock.advanceTimeBy(180L)
        compose.onNodeWithTag(LOADABLE_SKELETON_TAG).assertIsDisplayed()

        // 就绪后立即切正文
        loaded = true
        compose.mainClock.advanceTimeByFrame()
        assertTrue(compose.onAllNodesWithTag(LOADABLE_SKELETON_TAG).fetchSemanticsNodes().isEmpty())
        compose.onNodeWithText("正文内容").assertIsDisplayed()
    }

    @Test
    fun `CardGroupSkeleton 能完成布局并携带骨架定位标签`() {
        compose.setContent {
            MioTheme {
                CardGroupSkeleton(groups = 2, rowsPerGroup = 3)
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag(LOADABLE_SKELETON_TAG).assertIsDisplayed()
    }
}
