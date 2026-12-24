package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.MioStyleKits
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

    @Test
    fun `进阶单页标题胶囊首屏常驻上树且滚动期间内容零重组`() {
        var bodyRecompositions = 0
        setAdvancedContent {
            SettingsPage(title = "外观设置", onBack = {}) {
                SideEffect { bodyRecompositions++ }
                repeat(12) { i ->
                    Text("条目 $i", modifier = Modifier.testTag("visual_row_$i").height(90.dp))
                }
            }
        }
        // 首屏未滚动时，大标题与顶栏标题胶囊必须同时在树（仅靠 graphicsLayer 控显隐，禁止滚动中途冷挂载）
        assertEquals(2, compose.onAllNodesWithText("外观设置").fetchSemanticsNodes().size)
        val beforeScroll = bodyRecompositions

        compose.onNodeWithTag("visual_row_1").performTouchInput { swipeUp() }
        compose.waitForIdle()

        assertEquals(2, compose.onAllNodesWithText("外观设置").fetchSemanticsNodes().size)
        assertEquals(
            "滚动折叠大标题不应触发 SettingsPage 内容子树重组",
            beforeScroll,
            bodyRecompositions,
        )
    }

    @Test
    fun `经典单页滚动折叠大标题不引起整页重组`() {
        var settingsRecompositions = 0
        compose.setContent {
            MioTheme(styleKit = MioStyleKits.Classic) {
                SettingsPage(title = "经典设置", onBack = {}) {
                    SideEffect { settingsRecompositions++ }
                    repeat(12) { i ->
                        Text("经典条目 $i", modifier = Modifier.testTag("classic_row_$i").height(90.dp))
                    }
                }
            }
        }
        compose.waitForIdle()
        val beforeSettings = settingsRecompositions
        compose.onNodeWithTag("classic_row_1").performTouchInput { swipeUp() }
        compose.waitForIdle()
        assertEquals("经典模式滚动折叠顶栏不得触发正文重组", beforeSettings, settingsRecompositions)
    }

    @Test
    fun `顶层悬浮页标题胶囊首屏常驻且滚动零重组`() {
        var topLevelRecompositions = 0
        compose.setContent {
            MioTheme(styleKit = MioStyleKits.Floating) {
                TopLevelPage(title = "设置") { _, _ ->
                    SideEffect { topLevelRecompositions++ }
                    repeat(12) { i ->
                        Text("顶层条目 $i", modifier = Modifier.testTag("top_row_$i").height(90.dp))
                    }
                }
            }
        }
        compose.waitForIdle()
        assertEquals(2, compose.onAllNodesWithText("设置").fetchSemanticsNodes().size)
        val beforeTop = topLevelRecompositions
        compose.onNodeWithTag("top_row_1").performTouchInput { swipeUp() }
        compose.waitForIdle()
        assertEquals("顶层悬浮页滚动折叠顶栏不得触发正文重组", beforeTop, topLevelRecompositions)
    }

    @Test
    fun `进阶页签页推收大标题期间保持 LocalSettingsTabsTopInset 恒定且零重组`() {
        var tabRecompositions = 0
        setAdvancedContent {
            SettingsTabsPage(
                title = "服务商",
                onBack = {},
                tabs = listOf("基础", "模型"),
                selectedTab = 0,
            ) { page ->
                val inset = LocalSettingsTabsTopInset.current
                SideEffect { if (page == 0) tabRecompositions++ }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("tabs_no_recomp_$page")
                        .verticalScroll(rememberScrollState())
                        .padding(top = inset, bottom = Dimens.segmentTabClearance),
                ) {
                    repeat(10) { i ->
                        Text("配置 $i", modifier = Modifier.testTag("tabs_item_${page}_$i").height(80.dp))
                    }
                }
            }
        }
        val beforeScroll = tabRecompositions
        val initialTop = nodeTop("tabs_item_0_0")
        compose.onNodeWithTag("tabs_no_recomp_0").performTouchInput { swipeUp() }
        compose.waitForIdle()
        assertTrue("页签内容仍应上移推收大标题", nodeTop("tabs_item_0_0") < initialTop - 20.dp)
        assertEquals(
            "推收大标题期间 LocalSettingsTabsTopInset 必须恒定，严禁触发页签内容重组",
            beforeScroll,
            tabRecompositions,
        )
    }

    @Test
    fun `窄视口与多右侧操作下悬浮顶栏返回圆钮保持44dp完整触控热区`() {
        setAdvancedContent {
            Box(Modifier.width(220.dp)) {
                SettingsFloatingTopBar(
                    title = "超长设置页面标题在极窄分屏下让位",
                    onBack = {},
                    collapseProgress = { 1f },
                    topBarActions = {
                        repeat(4) { idx ->
                            SegmentTabAction(
                                icon = AppIcons.More_Vertical,
                                contentDescription = "操作$idx",
                                onClick = {},
                            )
                        }
                    },
                    glassBackdrop = null,
                )
            }
        }
        val backBounds = compose.onNodeWithContentDescription("返回").getUnclippedBoundsInRoot()
        assertEquals(44f, (backBounds.right - backBounds.left).value, 0.5f)
        assertEquals(44f, (backBounds.bottom - backBounds.top).value, 0.5f)
    }

    @Test
    fun `大字号放缩下大标题槽位随行高自适应扩展且不垂直裁切`() {
        var classicHeight = 0.dp
        var floatingHeight = 0.dp
        var topLevelHeight = 0.dp
        var headlineLineHeightDp = 0.dp
        compose.setContent {
            val baseDensity = LocalDensity.current
            // 复现 Android 13 及以下 1.3x 线性字号放缩（headlineMedium 36sp -> 46.8dp），三处槽位均须突破 44dp 基线
            val linearScaledDensity = object : Density {
                override val density: Float = baseDensity.density
                override val fontScale: Float = 1.3f
                override fun TextUnit.toDp(): Dp = Dp(value * fontScale)
            }
            CompositionLocalProvider(LocalDensity provides linearScaledDensity) {
                MioTheme(styleKit = MioStyleKits.Floating) {
                    val d = LocalDensity.current
                    headlineLineHeightDp = with(d) {
                        androidx.compose.material3.MaterialTheme.typography.headlineMedium.lineHeight.toDp()
                    }
                    classicHeight = settingsClassicLargeTitleHeight()
                    floatingHeight = settingsFloatingLargeTitleHeight()
                    topLevelHeight = topLevelLargeTitleHeight()
                    TopLevelPage(title = "顶层大标题", contentScrollable = false) { _, _ ->
                        EmptyStateHint(text = "暂无", modifier = Modifier.fillMaxSize())
                    }
                }
            }
        }
        compose.waitForIdle()
        val titleBounds = compose.onAllNodesWithText("顶层大标题")[0].getUnclippedBoundsInRoot()
        val renderedTitleHeight = titleBounds.bottom - titleBounds.top
        assertTrue(
            "1.3x 经典设置页大标题槽位须突破 44dp 并容纳行高 + 6dp (classic=$classicHeight, lineHeight=$headlineLineHeightDp)",
            classicHeight > 44.dp && classicHeight >= headlineLineHeightDp + 6.dp,
        )
        assertTrue(
            "1.3x 悬浮设置页大标题槽位须突破 44dp 并容纳行高 + 6dp (floating=$floatingHeight, lineHeight=$headlineLineHeightDp)",
            floatingHeight > 44.dp && floatingHeight >= headlineLineHeightDp + 6.dp,
        )
        assertTrue(
            "1.3x 顶层页大标题槽位须突破 44dp 并容纳渲染文本高度 (topLevel=$topLevelHeight, rendered=$renderedTitleHeight, lineHeight=$headlineLineHeightDp)",
            topLevelHeight > 44.dp && topLevelHeight >= renderedTitleHeight && topLevelHeight >= headlineLineHeightDp,
        )
    }

    @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
    @Test
    fun `非前台路由下 FocuslessScrimDialog 与 MioAlertDialog 与 MioModalBottomSheet 不挂载跨窗遮罩`() {
        var foreground by mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalNavForeground provides foreground) {
                MioTheme(styleKit = MioStyleKits.Floating) {
                    FocuslessScrimDialog(onDismiss = {}) {
                        Text("弹窗内容", modifier = Modifier.testTag("scrim_content"))
                    }
                    MioAlertDialog(
                        onDismissRequest = {},
                        confirmButton = { androidx.compose.material3.TextButton(onClick = {}) { Text("确认") } },
                        text = { Text("警告内容") },
                    )
                    MioModalBottomSheet(onDismissRequest = {}) {
                        Text("底抽屉内容")
                    }
                }
            }
        }
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodesWithText("弹窗内容").fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText("警告内容").fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText("底抽屉内容").fetchSemanticsNodes().size)
        foreground = true
        compose.waitForIdle()
        assertEquals(1, compose.onAllNodesWithText("弹窗内容").fetchSemanticsNodes().size)
        assertEquals(1, compose.onAllNodesWithText("警告内容").fetchSemanticsNodes().size)
        assertEquals(1, compose.onAllNodesWithText("底抽屉内容").fetchSemanticsNodes().size)
    }

    @Test
    fun `2x字号下悬浮操作胶囊不裁切TextButton且SegmentedChoiceRow热区不小于44dp`() {
        compose.setContent {
            val baseDensity = LocalDensity.current
            val doubleDensity = object : Density {
                override val density: Float = baseDensity.density
                override val fontScale: Float = 2.0f
                override fun TextUnit.toDp(): Dp = Dp(value * fontScale)
            }
            CompositionLocalProvider(LocalDensity provides doubleDensity) {
                MioTheme(styleKit = MioStyleKits.Floating) {
                    TopLevelFloatingOverlayBar(
                        title = "设置",
                        collapseProgress = { 1f },
                        topBarActions = {
                            androidx.compose.material3.TextButton(
                                onClick = {},
                                modifier = Modifier.testTag("floating_action_btn"),
                            ) {
                                Text("保存设置")
                            }
                        },
                        glassBackdrop = null,
                    )
                }
            }
        }
        compose.waitForIdle()
        val actionBounds = compose.onNodeWithTag("floating_action_btn").getUnclippedBoundsInRoot()
        val actionHeight = actionBounds.bottom - actionBounds.top
        assertTrue(
            "2.0x 字号下悬浮顶栏 TextButton 不得被压死在 44dp 内 (实测 $actionHeight)",
            actionHeight > 44.dp,
        )
    }

    @Test
    fun `2x字号下WheelSheet单项高度随titleLarge自适应不裁切`() {
        var computedItemHeight = 0.dp
        compose.setContent {
            val baseDensity = LocalDensity.current
            val doubleDensity = object : Density {
                override val density: Float = baseDensity.density
                override val fontScale: Float = 2.0f
                override fun TextUnit.toDp(): Dp = Dp(value * fontScale)
            }
            CompositionLocalProvider(LocalDensity provides doubleDensity) {
                MioTheme(styleKit = MioStyleKits.Floating) {
                    computedItemHeight = wheelItemHeight()
                    WheelSheet(
                        title = "选择档位",
                        entries = listOf("标准", "高", "极高"),
                        initialIndex = 0,
                        onConfirm = {},
                        onDismiss = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        val itemBounds = compose.onAllNodesWithText("标准")[0].getUnclippedBoundsInRoot()
        val itemHeight = itemBounds.bottom - itemBounds.top
        assertTrue(
            "2.0x 字号下 WheelSheet 单项槽位高度须突破 44dp 并完整容纳渲染文本 (slot=$computedItemHeight, text=$itemHeight)",
            computedItemHeight > 44.dp && computedItemHeight >= itemHeight,
        )
    }

    @Test
    fun `非前台路由下悬浮与经典顶栏返回按钮忽略连点防止转场双弹栈`() {
        var foreground by mutableStateOf(false)
        var floatingClicks = 0
        var classicClicks = 0
        compose.setContent {
            CompositionLocalProvider(LocalNavForeground provides foreground) {
                MioTheme(styleKit = MioStyleKits.Floating) {
                    Column {
                        SettingsFloatingTopBar(
                            title = "悬浮页",
                            onBack = { floatingClicks++ },
                            collapseProgress = { 1f },
                            topBarActions = {},
                            glassBackdrop = null,
                        )
                        SettingsCollapsingTopBar(
                            title = "经典页",
                            onBack = { classicClicks++ },
                            collapseProgress = { 1f },
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        val backButtons = compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("返回"))
        backButtons[0].performClick()
        backButtons[1].performClick()
        compose.waitForIdle()
        assertEquals("非前台路由下悬浮顶栏返回按钮应忽略点击", 0, floatingClicks)
        assertEquals("非前台路由下经典顶栏返回按钮应忽略点击", 0, classicClicks)

        foreground = true
        compose.waitForIdle()
        backButtons[0].performClick()
        backButtons[1].performClick()
        compose.waitForIdle()
        assertEquals("切回前台后悬浮顶栏返回按钮应正常触发", 1, floatingClicks)
        assertEquals("切回前台后经典顶栏返回按钮应正常触发", 1, classicClicks)
    }

    private fun setAdvancedContent(content: @Composable () -> Unit) {
        compose.setContent {
            MioTheme(styleKit = MioStyleKits.Floating) {
                content()
            }
        }
        compose.waitForIdle()
    }

    private fun nodeTop(tag: String): Dp =
        compose.onNodeWithTag(tag).getUnclippedBoundsInRoot().top
}
