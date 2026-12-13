package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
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
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.MioStyleKits
import com.mine.mio.core.model.PageLayoutMode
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

    @Test
    fun `进阶页签页滑到底部进子页再返回保持折叠态且列表不下移`() {
        var route by mutableStateOf("detail")
        val rows = (0 until 30).toList()
        setAdvancedContent {
            val holder = rememberSaveableStateHolder()
            holder.SaveableStateProvider(route) {
                if (route == "detail") {
                    val listState = rememberLazyListState()
                    SettingsTabsPage(
                        title = "预设详情",
                        onBack = {},
                        tabs = listOf("条目", "配置"),
                        selectedTab = 0,
                    ) { page ->
                        if (page == 0) {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.weight(1f).fillMaxSize().testTag("preset_list"),
                                contentPadding = PaddingValues(
                                    top = LocalSettingsTabsTopInset.current,
                                    bottom = Dimens.segmentTabClearance,
                                ),
                            ) {
                                items(rows, key = { it }) { i ->
                                    Text("条目 $i", modifier = Modifier.fillMaxWidth().height(72.dp).testTag("row_$i"))
                                }
                            }
                        } else {
                            Text("配置页", modifier = Modifier.weight(1f).fillMaxSize())
                        }
                    }
                } else {
                    Text("子页", modifier = Modifier.fillMaxSize().testTag("subpage"))
                }
            }
        }
        repeat(4) {
            compose.onNodeWithTag("preset_list").performTouchInput { swipeUp() }
            compose.waitForIdle()
        }
        val anchorRow = (29 downTo 0).first { i ->
            runCatching { compose.onNodeWithTag("row_$i").getUnclippedBoundsInRoot() }.isSuccess
        }
        val beforeReturnTop = nodeTop("row_$anchorRow")

        // 模拟 Nav3 push 子页再 pop 返回（SaveableStateHolder 保留 rememberSaveable）
        route = "subpage"
        compose.waitForIdle()
        route = "detail"
        compose.waitForIdle()

        val afterReturnTop = nodeTop("row_$anchorRow")
        assertEquals(
            "返回详情页后大标题应维持折叠态，列表不可向下位移（before=$beforeReturnTop, after=$afterReturnTop）",
            beforeReturnTop.value,
            afterReturnTop.value,
            1.5f,
        )
    }

    @Test
    fun `CenteredScrollableBox 居中态支持上滑推收大标题并下拉还原`() {
        setAdvancedContent {
            SettingsPage(title = "加载态页", onBack = {}, contentScrollable = false) {
                CenteredScrollableBox(modifier = Modifier.fillMaxSize().testTag("centered_box")) {
                    Text("加载中")
                }
            }
        }
        val initialTitleTop = compose.onAllNodesWithText("加载态页")[0].getUnclippedBoundsInRoot().top
        compose.onNodeWithTag("centered_box").performTouchInput { swipeUp() }
        compose.waitForIdle()
        val collapsedTitleTop = compose.onAllNodesWithText("加载态页")[0].getUnclippedBoundsInRoot().top
        assertTrue(
            "居中容器上滑后标题应切换至顶栏胶囊（initial=$initialTitleTop, collapsed=$collapsedTitleTop）",
            collapsedTitleTop < initialTitleTop - 20.dp,
        )

        compose.onNodeWithTag("centered_box").performTouchInput { swipeDown() }
        compose.waitForIdle()
        val restoredTitleTop = compose.onAllNodesWithText("加载态页")[0].getUnclippedBoundsInRoot().top
        assertTrue(
            "居中容器下拉后大标题应恢复展开（collapsed=$collapsedTitleTop, restored=$restoredTitleTop）",
            restoredTitleTop > collapsedTitleTop + 20.dp,
        )
    }

    @Test
    fun `进阶非折叠有界页下发顶栏让位且滚动内容可全出血穿行顶栏下方`() {
        val rows = (0 until 30).toList()
        setAdvancedContent {
            SettingsPage(
                title = "文本编辑",
                onBack = {},
                contentScrollable = false,
                collapsible = false,
            ) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().testTag("editor_list"),
                    contentPadding = PaddingValues(top = LocalSettingsTabsTopInset.current),
                ) {
                    items(rows, key = { it }) { i ->
                        Text("第 $i 行", modifier = Modifier.fillMaxWidth().height(56.dp).testTag("line_$i"))
                    }
                }
            }
        }
        // 容器本身顶边贴齐视口顶（0dp），不被外层 padding 硬裁切
        assertEquals(0f, nodeTop("editor_list").value, 1f)
        // 首行在初始态处于悬浮顶栏下方，不被胶囊遮挡
        val line0Top = nodeTop("line_0")
        assertTrue(
            "首行应避让悬浮顶栏（line0Top=$line0Top, topBar=$SettingsFloatingTopBarHeight）",
            line0Top >= SettingsFloatingTopBarHeight - 1.dp,
        )
        // 上滑后内容可进入悬浮顶栏背后区域展示
        compose.onNodeWithTag("editor_list").performTouchInput { swipeUp() }
        compose.waitForIdle()
        val anyBehindTopBar = rows.any { i ->
            runCatching {
                val bounds = compose.onNodeWithTag("line_$i").getUnclippedBoundsInRoot()
                bounds.bottom > 0.dp && bounds.top < SettingsFloatingTopBarHeight
            }.getOrDefault(false)
        }
        assertTrue("上滑后应有行进入悬浮顶栏下方区域全出血展示", anyBehindTopBar)
    }

    private fun setAdvancedContent(content: @Composable () -> Unit) {
        compose.setContent {
            MioTheme(styleKit = MioStyleKits.resolve(pageLayout = PageLayoutMode.Advanced)) {
                content()
            }
        }
        compose.waitForIdle()
    }

    private fun nodeTop(tag: String): Dp =
        compose.onNodeWithTag(tag).getUnclippedBoundsInRoot().top
}
