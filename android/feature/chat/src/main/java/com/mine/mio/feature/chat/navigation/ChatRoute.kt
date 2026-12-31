package com.mine.mio.feature.chat.navigation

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

// 轨迹步骤详情子页（一等路由）
@Serializable
data class TraceDetailRoute(
    val sessionId: String,
    val recordKey: String,
) : NavKey

// 聊天交付物/文档内置只读源码查看页（经 NodeFileRepository 兼容本机与云端节点）
@Serializable
data class ChatFileViewerRoute(
    val path: String,
    val displayName: String = "",
) : NavKey
