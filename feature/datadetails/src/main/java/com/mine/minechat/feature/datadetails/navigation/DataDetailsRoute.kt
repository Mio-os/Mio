package com.mine.minechat.feature.datadetails.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

// 数据详情主页路由（大饼图 + 各占用气泡）
@Serializable
data object DataDetailsRoute : NavKey

// 每个助手占用子页路由（助手磁盘空间列表）
@Serializable
data object AssistantUsageRoute : NavKey

@Serializable
data object ImageGalleryRoute : NavKey

@Serializable
data class GalleryImagePreviewRoute(val reference: String) : NavKey
