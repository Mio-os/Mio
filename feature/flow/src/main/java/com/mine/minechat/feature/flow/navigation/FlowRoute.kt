package com.mine.minechat.feature.flow.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

// 流程图列表页路由（设置›功能配置›流程图）。
@Serializable
data object FlowRoute : NavKey

// 流程图编辑页路由，携带流程图 id。
@Serializable
data class FlowDetailRoute(val flowId: String) : NavKey
