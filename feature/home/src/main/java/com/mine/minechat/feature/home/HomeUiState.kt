package com.mine.minechat.feature.home

/**
 * 主页状态。统计口径权威定义见 `design/功能/主页统计/方案.md` §4：
 * token 不过滤分支（放弃分支是真实消耗）、消息数只算当前分支的用户消息。
 *
 * [isLoading] 期间数字位显示占位（`--`）而非 `0`，避免进入瞬间闪一个假 0。
 */
data class HomeUiState(
    val isLoading: Boolean = true,
    val todayTokens: Long = 0L,
    val totalTokens: Long = 0L,
    val todayMessages: Long = 0L,
    val totalMessages: Long = 0L,
)