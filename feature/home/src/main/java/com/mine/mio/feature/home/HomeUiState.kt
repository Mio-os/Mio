package com.mine.mio.feature.home

import com.mine.mio.core.model.AssistantUsageSummary
import com.mine.mio.core.model.ClientActivityStats
import com.mine.mio.core.model.DailyUsagePoint
import com.mine.mio.core.model.ModelUsageSummary
import com.mine.mio.core.model.UsageMetrics
import com.mine.mio.core.model.UsageStats
import java.time.LocalDate
import java.time.ZoneId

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
    val errorMessage: String? = null,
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
        get() = normalizeDailySeries(stats.dailySeries, trendWindow.days)
}

// 统一补齐连续 windowDays 自然日窗口：即使节点仅返回 1 天或稀疏日期，也向前补足完整 7/30 天并填 0。
internal fun normalizeDailySeries(
    raw: List<DailyUsagePoint>,
    windowDays: Int,
    today: LocalDate = LocalDate.now(ZoneId.systemDefault()),
): List<DailyUsagePoint> {
    if (windowDays <= 0 || raw.isEmpty()) return emptyList()
    if (raw.none { it.totalTokens > 0L || it.totalMessages > 0L }) return emptyList()

    val byDay = LinkedHashMap<String, DailyUsagePoint>(raw.size)
    var latestDate: LocalDate? = null
    for (pt in raw) {
        val parsed = runCatching { LocalDate.parse(pt.day) }.getOrNull()
        if (parsed != null && (latestDate == null || parsed.isAfter(latestDate))) {
            latestDate = parsed
        }
        val prev = byDay[pt.day]
        byDay[pt.day] = if (prev == null) pt else DailyUsagePoint(
            day = pt.day,
            promptTokens = prev.promptTokens + pt.promptTokens,
            completionTokens = prev.completionTokens + pt.completionTokens,
            cachedTokens = prev.cachedTokens + pt.cachedTokens,
            userMessages = prev.userMessages + pt.userMessages,
            assistantMessages = prev.assistantMessages + pt.assistantMessages,
            requestCount = prev.requestCount + pt.requestCount,
        )
    }

    val endDate = when {
        latestDate == null -> return raw.takeLast(windowDays)
        !latestDate.isBefore(today.minusDays((windowDays - 1).toLong())) -> maxOf(today, latestDate)
        else -> latestDate
    }

    return (windowDays - 1 downTo 0).map { offset ->
        val day = endDate.minusDays(offset.toLong()).toString()
        byDay[day] ?: DailyUsagePoint(day = day)
    }
}
