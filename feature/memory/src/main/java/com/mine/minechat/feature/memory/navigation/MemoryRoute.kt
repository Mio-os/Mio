package com.mine.minechat.feature.memory.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** 设置页全局记忆路由（M3-5 重排：两页签「用户画像 / 综合记忆」+ 沉淀状态 + 导出）。 */
@Serializable
data object MemoryRoute : NavKey

/** 助手记忆页路由（M3-4：入口 = 助手详情页·功能配置第三项；每一项都是该助手的记忆）。 */
@Serializable
data class AssistantMemoryRoute(val assistantId: String) : NavKey

/** 会话记忆页路由——**2026-10-26 退役**：入口已并入聊天配置弹窗「记忆」详情页（`SessionMemorySheetPage`，app slot 注入）。 */
@Serializable
data class MemoryFileEditRoute(
    val name: String,
    val category: String = "comprehensive",
    val scope: String = "global",
    val assistantId: String = "",
    val sessionId: String = "",
) : NavKey
