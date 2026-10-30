package com.mine.minechat.feature.workenv.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** 工作环境列表页路由。 */
@Serializable
data object WorkEnvRoute : NavKey

/** 工作环境详情页路由（[envId] = 工作区 id）。 */
@Serializable
data class WorkEnvDetailRoute(val envId: String) : NavKey
