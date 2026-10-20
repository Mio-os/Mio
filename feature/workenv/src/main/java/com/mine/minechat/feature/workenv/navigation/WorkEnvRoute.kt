package com.mine.minechat.feature.workenv.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** 工作环境列表页路由。 */
@Serializable
data object WorkEnvRoute : NavKey

/** 工作环境详情页路由（[envId] = 工作区 id）。 */
@Serializable
data class WorkEnvDetailRoute(val envId: String) : NavKey

/** Linux 环境管理页路由（M2 · rootfs 镜像安装/重装/卸载；入口 = 列表页顶栏第二图标）。 */
@Serializable
data object WorkEnvLinuxRoute : NavKey

/** 容器信息页路由（M3 · [imageId] = 容器登记条目 id；入口 = 容器列表行点击）。 */
@Serializable
data class WorkEnvContainerRoute(val imageId: String) : NavKey
