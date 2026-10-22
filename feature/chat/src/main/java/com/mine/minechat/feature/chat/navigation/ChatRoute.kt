package com.mine.minechat.feature.chat.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** 聊天主页（启动路由） */
@Serializable
data object ChatRoute : NavKey

/** 子代理会话只读页（2026-10-22 真路由化：同主聊天 Activity 窗口，系统栏/IME 行为自动一致；参数 = 子会话 id） */
@Serializable
data class SubagentChatRoute(val subagentId: String) : NavKey