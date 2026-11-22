package com.mine.minechat.feature.chat.navigation

import androidx.navigation3.runtime.NavKey
import com.mine.minechat.core.domain.session.SessionConfigOwner
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.JsonIgnoreUnknownKeys
import kotlinx.serialization.Serializable

// 配置盒整页路由的目标域
@Serializable
enum class SessionConfigTarget { Tools, Inject, RunMode, Compress, Intervention }

// 会话配置整页路由（配置盒菜单「工具/绑定/执行模式/压缩」四路入口）
@Serializable
data class SessionConfigRoute(
    val target: SessionConfigTarget,
    val owner: SessionConfigOwner = SessionConfigOwner(sessionId = null, assistantId = ""),
) : NavKey

@OptIn(ExperimentalSerializationApi::class)
@JsonIgnoreUnknownKeys
@Serializable
data class InterventionStepRoute(
    val owner: SessionConfigOwner,
    val stepId: String,
    val tools: Boolean = false,
) : NavKey
