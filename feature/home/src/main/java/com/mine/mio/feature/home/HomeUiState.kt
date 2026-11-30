package com.mine.mio.feature.home

import com.mine.mio.core.model.AssistantUsageSummary
import com.mine.mio.core.model.ClientActivityStats
import com.mine.mio.core.model.DailyUsagePoint
import com.mine.mio.core.model.ModelUsageSummary
import com.mine.mio.core.model.UsageMetrics
import com.mine.mio.core.model.UsageStats

enum class HomeRange { Today, Days7, Days30, All }

enum class HomeTrendMetric { Tokens, Messages }

enum class HomeTrendWindow(val days: Int) { Days7(7), Days30(30) }

enum class HomeBreakdownTab { Assistant, Model }

// 主页状态：聚合持久账本统计快照 + 本机启动活跃档案 + 当前节点身份。
data class HomeUiState(
    val isLoading: Boolean = true,
    val range: HomeRange = HomeRange.Today,
    val trendMetric: HomeTrendMetric = HomeTrendMetric.Tokens,
    val trendWindow: HomeTrendWindow = HomeTrendWindow.Days7,
    val breakdownTab: HomeBreakdownTab = HomeBreakdownTab.Assistant,
    val stats: UsageStats = UsageStats(),
    val clientActivity: ClientActivityStats = ClientActivityStats(),
    val activeNodeName: String = "本机",
    val isRemoteNode: Boolean = false,
    val remoteOsName: String = "",
) {
    val activeMetrics: UsageMetrics
        get() = when (range) {
            HomeRange.Today -> stats.today
            HomeRange.Days7 -> stats.last7Days
            HomeRange.Days30 -> stats.last30Days
            HomeRange.All -> stats.total
        }

    val activeAssistants: List<AssistantUsageSummary>
        get() = when (range) {
            HomeRange.Today -> stats.byAssistantToday
            HomeRange.Days7 -> stats.byAssistant7d
            HomeRange.Days30 -> stats.byAssistant30d
            HomeRange.All -> stats.byAssistant
        }

    val activeModels: List<ModelUsageSummary>
        get() = when (range) {
            HomeRange.Today -> stats.byModelToday
            HomeRange.Days7 -> stats.byModel7d
            HomeRange.Days30 -> stats.byModel30d
            HomeRange.All -> stats.byModel
        }

    val visibleDailyPoints: List<DailyUsagePoint>
        get() = stats.dailySeries.takeLast(trendWindow.days)
}
