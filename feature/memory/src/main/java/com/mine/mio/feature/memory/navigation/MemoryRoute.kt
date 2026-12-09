package com.mine.mio.feature.memory.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

// 设置页全局记忆路由
@Serializable
data object MemoryRoute : NavKey

// 工作区记忆页路由
@Serializable
data class WorkspaceMemoryRoute(val workspaceId: String) : NavKey

// 会话记忆页路由（入口 = 聊天配置盒「记忆」）
@Serializable
data class SessionMemoryRoute(val sessionId: String) : NavKey

// 记忆文件编辑页路由（scope = global/workspace/session）
@Serializable
data class MemoryFileEditRoute(
    val name: String,
    val category: String = "comprehensive",
    val scope: String = "global",
    val workspaceId: String = "",
    val sessionId: String = "",
) : NavKey
