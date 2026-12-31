package com.mine.mio.feature.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.CornerCurve
import com.mine.mio.core.designsystem.theme.style.MioControlRenderer
import com.mine.mio.core.designsystem.theme.style.StyleShapeTokens
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.packs.m3e.M3ePack
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack
import com.mine.mio.core.designsystem.theme.style.packs.original.OriginalControlRenderer
import com.mine.mio.core.model.DailyUsagePoint
import com.mine.mio.core.model.ModelUsageSummary
import com.mine.mio.core.model.UsageMetrics
import com.mine.mio.feature.home.component.HomeBreakdownCard
import com.mine.mio.feature.home.component.HomeDailyChartCard
import com.mine.mio.feature.home.component.HomeStatsPanel
import com.mine.mio.feature.home.component.MiniSwitchPill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Track 6C 回归测试：验证首页仪表盘全部 4 处分段切换器统一接入 `SegmentedChoiceRow` -> `SingleChoiceSegmented` 插槽，
 * 遵守 `fullWidth` 契约，且在 `M3ePack + claude` 与 `0.dp` 锐角几何风格包下均可真实挂载并切换。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class HomeSegmentedOrthogonalityTest {

    @get:Rule
    val compose = createComposeRule()

    private val sampleMetrics = UsageMetrics(
        promptTokens = 920_000,
        completionTokens = 364_300,
        cachedTokens = 410_000,
        userMessages = 23,
        assistantMessages = 23,
        requestCount = 31,
        modelTimeMs = 8_200,
    )

    private val sampleDailyPoints = listOf(
        DailyUsagePoint("2026-11-22", 210_000, 80_000, 0, 10, 10, 12),
        DailyUsagePoint("2026-11-23", 450_000, 170_000, 0, 18, 18, 24),
        DailyUsagePoint("2026-11-24", 720_000, 260_000, 0, 26, 27, 36),
    )

    private val sampleModels = listOf(
        ModelUsageSummary("gemini-2.5-pro", "Gemini 2.5 Pro", "Google", 640_000, 230_000, 290_000, 14, 19),
    )

    @Test
    fun homeRangeSelectorAndMiniSwitchPillsDelegateToSingleChoiceSegmentedWithFullWidthContract() {
        val segmentedCalls = mutableListOf<Pair<Boolean, Int>>()
        val spyRenderer = object : MioControlRenderer by OriginalControlRenderer {
            @Composable
            override fun <T> SingleChoiceSegmented(
                options: List<T>,
                selected: T?,
                onSelect: (T) -> Unit,
                modifier: Modifier,
                fullWidth: Boolean,
                selectable: (T) -> Boolean,
                label: @Composable (T) -> String,
            ) {
                segmentedCalls += (fullWidth to options.size)
                OriginalControlRenderer.SingleChoiceSegmented(options, selected, onSelect, modifier, fullWidth, selectable, label)
            }
        }
        val spyPack = MioOriginalPack.copy(
            id = "test_home_segmented_spy",
            controlRenderer = spyRenderer,
        )

        var range by mutableStateOf(HomeRange.Today)
        var metric by mutableStateOf(HomeTrendMetric.Tokens)
        var window by mutableStateOf(HomeTrendWindow.Days7)
        var breakdownTab by mutableStateOf(HomeBreakdownTab.Assistant)

        compose.setContent {
            MioTheme(themeId = "claude", styleKit = spyPack, darkTheme = false) {
                Column(modifier = Modifier.width(380.dp)) {
                    HomeStatsPanel(
                        metrics = sampleMetrics,
                        range = range,
                        onRangeSelect = { range = it },
                        modifier = Modifier.testTag("home_stats_panel"),
                    )
                    HomeDailyChartCard(
                        points = sampleDailyPoints,
                        metric = metric,
                        window = window,
                        onMetricSelect = { metric = it },
                        onWindowSelect = { window = it },
                        modifier = Modifier.testTag("home_daily_chart"),
                    )
                    HomeBreakdownCard(
                        tab = breakdownTab,
                        assistants = emptyList(),
                        models = sampleModels,
                        onTabSelect = { breakdownTab = it },
                        modifier = Modifier.testTag("home_breakdown_card"),
                    )
                }
            }
        }
        compose.waitForIdle()

        assertTrue(
            "HomeRangeSelector 必须经 SingleChoiceSegmented(fullWidth = true, count = 4) 渲染 (calls=$segmentedCalls)",
            (true to 4) in segmentedCalls,
        )
        assertEquals(
            "HomeDailyChartCard × 2 与 HomeBreakdownCard × 1 共 3 处 MiniSwitchPill 必须传入 fullWidth = false (calls=$segmentedCalls)",
            3,
            segmentedCalls.count { it == (false to 2) },
        )

        compose.onNode(hasText("30天") and hasAnyAncestor(hasTestTag("home_stats_panel"))).performClick()
        compose.onNode(hasText("消息") and hasAnyAncestor(hasTestTag("home_daily_chart"))).performClick()
        compose.onNode(hasText("按模型") and hasAnyAncestor(hasTestTag("home_breakdown_card"))).performClick()
        compose.waitForIdle()

        assertEquals(HomeRange.Days30, range)
        assertEquals(HomeTrendMetric.Messages, metric)
        assertEquals(HomeBreakdownTab.Model, breakdownTab)
    }

    @Test
    fun homeSegmentedControlsMountAndSwitchUnderM3eClaudeAndSharpZeroCornerPack() {
        val sharpZeroPack = MioOriginalPack.copy(
            id = "test_home_sharp_zero_pack",
            tokens = MioOriginalPack.tokens.copy(
                shapes = StyleShapeTokens.fromGeometry(
                    xsCorner = 0.dp,
                    smallCorner = 0.dp,
                    mediumCorner = 0.dp,
                    largeCorner = 0.dp,
                    groupOuterCorner = 0.dp,
                    groupInnerCorner = 0.dp,
                    groupItemSpacing = MioOriginalPack.tokens.shapes.groupItemSpacing,
                    bubbleTailCorner = 0.dp,
                    cornerCurve = CornerCurve.Cut,
                ),
            ),
        )

        var useSharp by mutableStateOf(false)
        var observedSharp = true
        var range by mutableStateOf(HomeRange.Today)
        var metric by mutableStateOf(HomeTrendMetric.Tokens)

        compose.setContent {
            val activePack = if (useSharp) sharpZeroPack else M3ePack
            MioTheme(themeId = "claude", styleKit = activePack, darkTheme = false) {
                observedSharp = MaterialTheme.mioShapes.isSharpGeometry
                Column(modifier = Modifier.width(380.dp)) {
                    HomeStatsPanel(
                        metrics = sampleMetrics,
                        range = range,
                        onRangeSelect = { range = it },
                        modifier = Modifier.testTag("home_stats_panel"),
                    )
                    MiniSwitchPill(
                        firstLabel = "Token",
                        secondLabel = "消息",
                        secondSelected = metric == HomeTrendMetric.Messages,
                        onFirstClick = { metric = HomeTrendMetric.Tokens },
                        onSecondClick = { metric = HomeTrendMetric.Messages },
                        modifier = Modifier.testTag("home_mini_switch"),
                    )
                }
            }
        }
        compose.waitForIdle()

        // 1. M3ePack + claude：fullWidth=false 保持紧凑（小于 fullWidth 容器），切换状态实时生效
        assertFalse(observedSharp)
        val panelWidth = compose.onNodeWithTag("home_stats_panel").getUnclippedBoundsInRoot().width
        val miniWidth = compose.onNodeWithTag("home_mini_switch").getUnclippedBoundsInRoot().width
        assertTrue(
            "MiniSwitchPill (fullWidth=false) 不得撑满整行 ($miniWidth vs $panelWidth)",
            miniWidth < panelWidth - 40.dp,
        )
        compose.onNode(hasText("7天") and hasAnyAncestor(hasTestTag("home_stats_panel"))).assertIsDisplayed().performClick()
        compose.onNode(hasText("消息") and hasAnyAncestor(hasTestTag("home_mini_switch"))).assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(HomeRange.Days7, range)
        assertEquals(HomeTrendMetric.Messages, metric)

        // 2. 切换至 0dp 锐角几何风格包：isSharpGeometry=true 正常挂载并交互切换
        compose.runOnIdle { useSharp = true }
        compose.waitForIdle()
        assertTrue(observedSharp)
        compose.onNode(hasText("累计") and hasAnyAncestor(hasTestTag("home_stats_panel"))).assertIsDisplayed().performClick()
        compose.onNode(hasText("Token") and hasAnyAncestor(hasTestTag("home_mini_switch"))).assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(HomeRange.All, range)
        assertEquals(HomeTrendMetric.Tokens, metric)
    }
}
