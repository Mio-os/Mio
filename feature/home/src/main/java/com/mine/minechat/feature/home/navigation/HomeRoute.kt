package com.mine.minechat.feature.home.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

// 主页路由（nav3 一等路由页）；缩放/淡入转场由 app 壳 HomeZoomPane 编排
@Serializable
data object HomeRoute : NavKey
