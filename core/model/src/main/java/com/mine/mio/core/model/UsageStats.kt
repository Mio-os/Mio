package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 区间聚合指标：token（prompt/completion/cached）+ 消息数 + 请求数 + 耗时/首字延迟
@Serializable
data class UsageMetrics(
    val promptTokens: Long = 0L,
    val completionTokens: Long = 0L,
    val cachedTokens: Long = 0L,
    val userMessages: Long = 0L,
    val assistantMessages: Long = 0L,
    val requestCount: Long = 0L,
    val modelTimeMs: Long = 0L,
    val toolTimeMs: Long = 0L,
    val ttftSumMs: Long = 0L,
    val ttftCount: Long = 0L,
) {
    val totalTokens: Long get() = promptTokens + completionTokens
    val totalMessages: Long get() = userMessages + assistantMessages
    val cacheHitRate: Float
        get() = if (promptTokens > 0L) (cachedTokens.toFloat() / promptTokens).coerceIn(0f, 1f) else 0f
    val avgTtftMs: Long get() = if (ttftCount > 0L) ttftSumMs / ttftCount else 0L
    val tokensPerSec: Double
        get() = if (modelTimeMs > 0L && completionTokens > 0L) completionTokens * 1000.0 / modelTimeMs else 0.0
}

// 按自然日聚合点（day 格式 YYYY-MM-DD）
@Serializable
data class DailyUsagePoint(
    val day: String,
    val promptTokens: Long = 0L,
    val completionTokens: Long = 0L,
    val cachedTokens: Long = 0L,
    val userMessages: Long = 0L,
    val assistantMessages: Long = 0L,
    val requestCount: Long = 0L,
) {
    val totalTokens: Long get() = promptTokens + completionTokens
    val totalMessages: Long get() = userMessages + assistantMessages
}

// 按助手维度用量摘要
@Serializable
data class AssistantUsageSummary(
    val assistantId: String,
    val name: String,
    val avatar: String = "",
    val promptTokens: Long = 0L,
    val completionTokens: Long = 0L,
    val cachedTokens: Long = 0L,
    val userMessages: Long = 0L,
    val assistantMessages: Long = 0L,
    val requestCount: Long = 0L,
    val sessionCount: Long = 0L,
) {
    val totalTokens: Long get() = promptTokens + completionTokens
    val totalMessages: Long get() = userMessages + assistantMessages
}

// 按模型维度用量摘要：主键恒为请求用模型 ID（wireId），非显示名称、非随机主键 UUID
@Serializable
data class ModelUsageSummary(
    val modelWireId: String,
    val displayName: String = "",
    val providerType: String = "",
    val promptTokens: Long = 0L,
    val completionTokens: Long = 0L,
    val cachedTokens: Long = 0L,
    val assistantMessages: Long = 0L,
    val requestCount: Long = 0L,
    val modelTimeMs: Long = 0L,
) {
    val totalTokens: Long get() = promptTokens + completionTokens
}

// 节点级持久化档案（随本机/云端节点各自独立存储）
@Serializable
data class UsageNodeProfile(
    val firstUsedAt: Long = 0L,
    val activeDays: Int = 0,
    val totalSessionsCreated: Long = 0L,
    val currentMainSessions: Int = 0,
    val currentSubagentSessions: Int = 0,
    val assistantCount: Int = 0,
    val modelCount: Int = 0,
    val providerCount: Int = 0,
)

// 客户端本机启动与打开活跃统计（仅记录设备侧 App 自身行为，不随切换远端节点清零）
@Serializable
data class ClientActivityStats(
    val firstLaunchAt: Long = 0L,
    val launchCount: Long = 0L,
    val activeDays: Int = 0,
    val lastActiveDay: String = "",
)

// 主页统计快照（由持久账本 usage.db 聚合生成，删会话/删模型不丢账）
@Serializable
data class UsageStats(
    val today: UsageMetrics = UsageMetrics(),
    val last7Days: UsageMetrics = UsageMetrics(),
    val last30Days: UsageMetrics = UsageMetrics(),
    val total: UsageMetrics = UsageMetrics(),
    val dailySeries: List<DailyUsagePoint> = emptyList(),
    val byAssistant: List<AssistantUsageSummary> = emptyList(),
    val byModel: List<ModelUsageSummary> = emptyList(),
    val byAssistantToday: List<AssistantUsageSummary> = emptyList(),
    val byModelToday: List<ModelUsageSummary> = emptyList(),
    val byAssistant7d: List<AssistantUsageSummary> = emptyList(),
    val byModel7d: List<ModelUsageSummary> = emptyList(),
    val byAssistant30d: List<AssistantUsageSummary> = emptyList(),
    val byModel30d: List<ModelUsageSummary> = emptyList(),
    val nodeProfile: UsageNodeProfile = UsageNodeProfile(),
) {
    val todayTokens: Long get() = today.totalTokens
    val totalTokens: Long get() = total.totalTokens
    val todayMessages: Long get() = today.userMessages
    val totalMessages: Long get() = total.userMessages
}
