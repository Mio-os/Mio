package com.mine.mio.feature.home.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.ShimmerBox
import com.mine.mio.core.designsystem.component.TopLevelPage
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.model.AssistantUsageSummary
import com.mine.mio.core.model.ClientActivityStats
import com.mine.mio.core.model.DailyUsagePoint
import com.mine.mio.core.model.ModelUsageSummary
import com.mine.mio.core.model.UsageMetrics
import com.mine.mio.core.model.UsageNodeProfile
import com.mine.mio.core.model.UsageStats
import com.mine.mio.feature.home.HomeBreakdownTab
import com.mine.mio.feature.home.HomeRange
import com.mine.mio.feature.home.HomeTrendMetric
import com.mine.mio.feature.home.HomeTrendWindow
import com.mine.mio.feature.home.HomeUiState
import com.mine.mio.feature.home.R
import com.mine.mio.feature.home.homeBottomBarTotalInset

private val nodeBadgeDotSize = 7.dp
private val nodeBadgeGap = 6.dp
private val nodeBadgePadH = 10.dp
private val nodeBadgePadV = 5.dp
private val skeletonGap = 14.dp
private val skeletonHeroHeight = 152.dp
private val skeletonChartHeight = 196.dp
private val skeletonCardHeight = 172.dp
private val skeletonCorner = 22.dp

// 主页页签内容：接入公共 TopLevelPage 骨架；四段式看板（总览 → 每日趋势 → 分布排行 → 应用概况）
@Composable
internal fun HomeDashboard(
    state: HomeUiState,
    modifier: Modifier = Modifier,
    bottomInset: Dp = homeBottomBarTotalInset,
    onRangeSelect: (HomeRange) -> Unit = {},
    onTrendMetricSelect: (HomeTrendMetric) -> Unit = {},
    onTrendWindowSelect: (HomeTrendWindow) -> Unit = {},
    onBreakdownTabSelect: (HomeBreakdownTab) -> Unit = {},
) {
    TopLevelPage(
        title = stringResource(R.string.home_title),
        bottomOverlayInset = bottomInset,
        modifier = modifier,
        topBarActions = {
            HomeNodeBadge(
                nodeName = state.activeNodeName,
                isRemote = state.isRemoteNode,
            )
        },
    ) { _, _ ->
        com.mine.mio.core.designsystem.component.LoadableContent(
            loaded = !state.isLoading,
            placeholder = { HomeLoadingSkeleton() },
        ) {
            state.errorMessage?.let { error ->
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.textColors.danger,
                )
            }
            HomeStatsPanel(
                metrics = state.activeMetrics,
                range = state.range,
                onRangeSelect = onRangeSelect,
            )
            HomeDailyChartCard(
                points = state.visibleDailyPoints,
                metric = state.trendMetric,
                window = state.trendWindow,
                onMetricSelect = onTrendMetricSelect,
                onWindowSelect = onTrendWindowSelect,
            )
            HomeBreakdownCard(
                tab = state.breakdownTab,
                assistants = state.activeAssistants,
                models = state.activeModels,
                onTabSelect = onBreakdownTabSelect,
            )
            HomeAppInfoCard(
                nodeProfile = state.stats.nodeProfile,
                totalMetrics = state.stats.total,
                clientActivity = state.clientActivity,
                activeNodeName = state.activeNodeName,
                isRemoteNode = state.isRemoteNode,
                remoteOsName = state.remoteOsName,
            )
        }
    }
}

@Composable
private fun HomeNodeBadge(
    nodeName: String,
    isRemote: Boolean,
) {
    val engine = LocalSurfaceEngine.current
    val pillShape = MaterialTheme.mioShapes.pill
    val dotColor = if (isRemote) MaterialTheme.styleColors.colorScheme.primary else MaterialTheme.styleColors.colorScheme.tertiary
    Row(
        modifier = Modifier
            .surface(engine.surface(SurfaceSlot.Badge, null), pillShape)
            .clip(pillShape)
            .padding(horizontal = nodeBadgePadH, vertical = nodeBadgePadV),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(nodeBadgeGap),
    ) {
        Box(
            modifier = Modifier
                .size(nodeBadgeDotSize)
                .drawBehind { drawCircle(dotColor) },
        )
        Text(
            text = nodeName.ifBlank { stringResource(R.string.home_app_node_local) },
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = engine.badgeContentColor(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HomeLoadingSkeleton() {
    val shape = LocalMioStyleKit.current.shapes.shapeFor(skeletonCorner)
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(skeletonGap),
    ) {
        ShimmerBox(modifier = Modifier.fillMaxWidth().height(skeletonHeroHeight), shape = shape)
        ShimmerBox(modifier = Modifier.fillMaxWidth().height(skeletonChartHeight), shape = shape)
        ShimmerBox(modifier = Modifier.fillMaxWidth().height(skeletonCardHeight), shape = shape)
    }
}

@Preview(showBackground = true, widthDp = 400, heightDp = 900)
@Composable
private fun HomeDashboardPreview() {
    MioTheme {
        HomeDashboard(
            state = HomeUiState(
                isLoading = false,
                stats = UsageStats(
                    today = UsageMetrics(
                        promptTokens = 920_000,
                        completionTokens = 364_300,
                        cachedTokens = 410_000,
                        userMessages = 23,
                        assistantMessages = 23,
                        requestCount = 31,
                        modelTimeMs = 92_000,
                        toolTimeMs = 14_500,
                        ttftSumMs = 34_100,
                        ttftCount = 31,
                    ),
                    total = UsageMetrics(
                        promptTokens = 6_200_000,
                        completionTokens = 2_232_100,
                        cachedTokens = 2_510_000,
                        userMessages = 640,
                        assistantMessages = 644,
                        requestCount = 910,
                        modelTimeMs = 1_840_000,
                        toolTimeMs = 210_000,
                    ),
                    dailySeries = listOf(
                        DailyUsagePoint("2026-11-22", 320_000, 120_000, 80_000, 12, 12, 18),
                        DailyUsagePoint("2026-11-23", 480_000, 180_000, 150_000, 19, 19, 25),
                        DailyUsagePoint("2026-11-24", 210_000, 95_000, 40_000, 8, 8, 11),
                        DailyUsagePoint("2026-11-25", 760_000, 290_000, 310_000, 29, 30, 42),
                        DailyUsagePoint("2026-11-26", 540_000, 210_000, 200_000, 17, 17, 23),
                        DailyUsagePoint("2026-11-27", 890_000, 340_000, 380_000, 31, 32, 45),
                        DailyUsagePoint("2026-11-28", 920_000, 364_300, 410_000, 23, 23, 31),
                    ),
                    byAssistantToday = listOf(
                        AssistantUsageSummary("a1", "Mio 助手", "", 680_000, 240_000, 310_000, 15, 15, 21, 6),
                        AssistantUsageSummary("a2", "代码审查", "", 240_000, 124_300, 100_000, 8, 8, 10, 3),
                    ),
                    byModelToday = listOf(
                        ModelUsageSummary("gemini-2.5-pro", "Gemini 2.5 Pro", "Google", 640_000, 230_000, 290_000, 14, 19),
                        ModelUsageSummary("claude-sonnet-4-20250514", "Claude Sonnet 4", "Claude", 280_000, 134_300, 120_000, 9, 12),
                    ),
                    nodeProfile = UsageNodeProfile(
                        firstUsedAt = 1_760_000_000_000L,
                        activeDays = 26,
                        totalSessionsCreated = 84,
                        currentMainSessions = 18,
                        currentSubagentSessions = 7,
                        assistantCount = 4,
                        modelCount = 9,
                        providerCount = 3,
                    ),
                ),
                clientActivity = ClientActivityStats(
                    firstLaunchAt = 1_760_000_000_000L,
                    launchCount = 142,
                    activeDays = 28,
                ),
                activeNodeName = "Linux 云端",
                isRemoteNode = true,
                remoteOsName = "Linux",
            ),
        )
    }
}
