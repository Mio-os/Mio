package com.mine.minechat.feature.worldbook

/**
 * 详情页条目行：卡片只展示摘要（标题 / 关键字数 / 常驻 / 顺序 / 启停），完整字段进条目编辑页。
 */
data class WorldBookEntryListItem(
    val entryId: String,
    val title: String,
    val keyCount: Int,
    val constant: Boolean,
    val sortOrder: Int,
    val enabled: Boolean,
)

/**
 * 世界书详情页状态。
 * 头部字段（[name]）是本地草稿：改动置 [dirty]，任何离开路径
 * （返回 / 进条目编辑）前由 VM `saveIfDirty()` 冲刷落库，页面不设保存按钮。
 * 书级总开关已退役（休眠字段无 UI），启停只剩条目级 [WorldBookEntryListItem.enabled]。
 */
data class WorldBookDetailUiState(
    val bookId: String = "",
    val name: String = "",
    val entries: List<WorldBookEntryListItem> = emptyList(),
    val loaded: Boolean = false,
    val dirty: Boolean = false,
)
