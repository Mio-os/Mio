package com.mine.minechat.feature.netcapture.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** 网络请求抓包页：从设置「功能调试 → 网络请求」进入，实时展示 OkHttp 采集的请求记录。 */
@Serializable
data object NetworkCaptureRoute : NavKey

/**
 * 单条请求的详情子页：entryId 定位内存环形缓冲里的那一条。
 *
 * ⚠ 缓冲只有 50 条 + 800 万字符预算，页面存活期间该条**可能被新请求挤掉或被清空**
 * （详情页因此按 id 订阅列表，而不是拿一份快照；拿不到时给空态，见 NetworkLogDetailUiState）。
 */
@Serializable
data class NetworkLogDetailRoute(val entryId: String) : NavKey
