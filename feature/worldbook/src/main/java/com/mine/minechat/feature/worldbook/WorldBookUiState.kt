package com.mine.minechat.feature.worldbook

// 世界书列表项：列表只含头部字段（id/name），完整聚合进详情页。
data class WorldBookListItem(
    val id: String,
    val name: String,
)

// 世界书列表页状态（全局共享库；助手级单内置书直达详情页）。
data class WorldBookUiState(
    val books: List<WorldBookListItem> = emptyList(),
)
