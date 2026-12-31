package com.mine.mio.feature.container.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

// 工作环境列表页路由。
@Serializable
data object ContainerRoute : NavKey

// 工作环境详情页路由（envId = 工作区 id）。
@Serializable
data class ContainerDetailRoute(val envId: String) : NavKey

// 工作区文件编辑路由（envId + 容器内视图相对路径）。
// 文件页点文本文件 → 进本页高级编辑器（不再走底部预览弹层）。
@Serializable
data class ContainerFileEditRoute(val envId: String, val relPath: String) : NavKey
