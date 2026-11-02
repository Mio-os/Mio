package com.mine.minechat.feature.flow.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** 流程图列表页路由（设置›功能配置›流程图）。 */
@Serializable
data object FlowRoute : NavKey

/** 流程图编辑页路由（[flowId] = 流程图 id；表单编辑器，画布 = M4 可选）。 */
@Serializable
data class FlowDetailRoute(val flowId: String) : NavKey
