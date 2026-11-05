package com.mine.minechat.feature.netcapture.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

// 网络请求抓包页路由：从设置「功能调试 → 网络请求」进入
@Serializable
data object NetworkCaptureRoute : NavKey

// 单条请求的详情子页路由：按 entryId 定位缓冲里的那一条，可能被挤掉/清空（详情页给空态）
@Serializable
data class NetworkLogDetailRoute(val entryId: String) : NavKey
