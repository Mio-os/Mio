package com.mine.minechat.feature.worldbook.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

// 世界书列表页（全局共享库，设置页入口）；助手级单内置书直达详情页。
@Serializable
data object WorldBookRoute : NavKey

// 世界书详情（条目 / 设置两页签）；bookId 定位世界书
@Serializable
data class WorldBookDetailRoute(val bookId: String) : NavKey

// 世界书条目编辑器（内容 / 关键字 / 激活三页签）；entryId 定位书内条目
@Serializable
data class WorldBookEntryRoute(val bookId: String, val entryId: String) : NavKey
