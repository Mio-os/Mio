package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 主页统计快照（一次性聚合结果）：token = prompt+completion 求和（cached 不并入、不过滤 is_selected）；
// 消息 = 只算当前分支的用户消息；「今日」= 本地时区当日零点起
@Serializable
data class UsageStats(
    val todayTokens: Long = 0L,
    val totalTokens: Long = 0L,
    val todayMessages: Long = 0L,
    val totalMessages: Long = 0L,
)
