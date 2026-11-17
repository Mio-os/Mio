package com.mine.minechat.feature.chat.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

// 聊天主页（启动路由）
@Serializable
data object ChatRoute : NavKey

// 子代理会话只读页
@Serializable
data class SubagentChatRoute(val subagentId: String) : NavKey

@Serializable
data class DraftImagePreviewRoute(
    val reference: String,
    val sessionId: String,
    val attachmentIndex: Int,
) : NavKey
