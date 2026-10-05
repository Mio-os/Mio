package com.mine.minechat.feature.netcapture.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** 网络请求抓包页：从设置「功能调试 → 网络请求」进入，实时展示 OkHttp 采集的请求记录。 */
@Serializable
data object NetworkCaptureRoute : NavKey
