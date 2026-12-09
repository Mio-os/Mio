package com.mine.mio.feature.memory.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

// 设置页全局记忆路由
@Serializable
data object MemoryRoute : NavKey

// 工作区记忆页路由
@Serializable
data class WorkspaceMemoryRoute(val workspaceId: String) : NavKey

// 记忆文件编辑页路由（scope = global/workspace）
@Serializable
data class MemoryFileEditRoute(
    val name: String,
    val category: String = "comprehensive",
    val scope: String = "global",
    val workspaceId: String = "",
) : NavKey
