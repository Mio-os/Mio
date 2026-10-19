package com.mine.minechat.feature.memory.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** 记忆总览页路由（助手记忆 + 全局记忆 + 会话现场卡 + 做梦状态四分区）。 */
@Serializable
data object MemoryRoute : NavKey

/** 记忆文件编辑页路由（[path] = 虚拟路径；[scope] = "assistant" / "global"，M2-4）。 */
@Serializable
data class MemoryFileEditRoute(val path: String, val scope: String = "global") : NavKey
