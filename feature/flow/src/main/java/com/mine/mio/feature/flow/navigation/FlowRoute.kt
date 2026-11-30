package com.mine.mio.feature.flow.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

// 流程图编辑页路由，携带流程图 id。
@Serializable
data class FlowDetailRoute(val flowId: String) : NavKey
