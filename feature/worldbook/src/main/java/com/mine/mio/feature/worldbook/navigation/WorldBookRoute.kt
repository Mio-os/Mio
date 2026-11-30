package com.mine.mio.feature.worldbook.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

// 世界书详情（条目 / 设置两页签）；bookId 定位世界书
@Serializable
data class WorldBookDetailRoute(val bookId: String) : NavKey

// 世界书条目编辑器（内容 / 关键字 / 激活三页签）；entryId 定位书内条目
@Serializable
data class WorldBookEntryRoute(val bookId: String, val entryId: String) : NavKey
