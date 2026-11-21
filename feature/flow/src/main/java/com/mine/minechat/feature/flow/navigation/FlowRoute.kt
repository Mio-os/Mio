package com.mine.minechat.feature.flow.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

// 旧流程图列表路由恢复时直接打开聚合页的「流程图」页签。
@Serializable
data object FlowRoute : NavKey

// 流程图编辑页路由，携带流程图 id。
@Serializable
data class FlowDetailRoute(val flowId: String) : NavKey
