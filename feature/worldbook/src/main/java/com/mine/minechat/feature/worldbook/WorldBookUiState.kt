package com.mine.minechat.feature.worldbook

/**
 * 世界书列表项：列表 Flow 只含头部字段（id/name），条目数等进详情页才有完整聚合。
 * 书级 enabled 已退役（休眠字段，无 UI 不消费），列表项不再携带。
 */
data class WorldBookListItem(
    val id: String,
    val name: String,
)

/**
 * 世界书列表页状态（纯全局共享库；助手级为单内置书，直达详情页不经列表）。
 */
data class WorldBookUiState(
    val books: List<WorldBookListItem> = emptyList(),
)
