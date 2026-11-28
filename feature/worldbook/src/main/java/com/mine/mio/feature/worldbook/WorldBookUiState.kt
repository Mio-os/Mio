package com.mine.mio.feature.worldbook

import com.mine.mio.core.model.WorldBook

// 世界书列表项：列表只含头部字段（id/name），完整聚合进详情页。
data class WorldBookListItem(
    val id: String,
    val name: String,
)

// 世界书列表页状态（全局共享库；助手级单内置书直达详情页）。
// fullBooks = 全量对象（2026-11-10）：行点击携整书送详情页做首帧兜底快照。
data class WorldBookUiState(
    val books: List<WorldBookListItem> = emptyList(),
    val fullBooks: List<WorldBook> = emptyList(),
    val loaded: Boolean = true,
)
