package com.mine.minechat.feature.home

// 主页状态：用量统计快照；isLoading 期间数字位显示占位而非 0
data class HomeUiState(
    val isLoading: Boolean = true,
    val todayTokens: Long = 0L,
    val totalTokens: Long = 0L,
    val todayMessages: Long = 0L,
    val totalMessages: Long = 0L,
)