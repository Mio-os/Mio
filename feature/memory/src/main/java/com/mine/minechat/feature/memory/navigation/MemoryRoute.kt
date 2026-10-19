package com.mine.minechat.feature.memory.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** 记忆总览页路由（全局记忆文件 + 当前会话现场卡 + 做梦状态三分区）。 */
@Serializable
data object MemoryRoute : NavKey

/** 记忆文件编辑页路由（[path] = 虚拟路径，如 /profile.md）。 */
@Serializable
data class MemoryFileEditRoute(val path: String) : NavKey
