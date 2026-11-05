package com.mine.minechat.feature.worldbook

// 详情页条目行：卡片只展示摘要字段，完整字段进条目编辑页。
data class WorldBookEntryListItem(
    val entryId: String,
    val title: String,
    val keyCount: Int,
    val constant: Boolean,
    val sortOrder: Int,
    val enabled: Boolean,
)

// 世界书详情页状态：[name] 为本地草稿，离开页面前由 VM saveIfDirty() 落库。
// 书级总开关已退役，启停只剩条目级 enabled。
data class WorldBookDetailUiState(
    val bookId: String = "",
    val name: String = "",
    val entries: List<WorldBookEntryListItem> = emptyList(),
    val loaded: Boolean = false,
    val dirty: Boolean = false,
)
