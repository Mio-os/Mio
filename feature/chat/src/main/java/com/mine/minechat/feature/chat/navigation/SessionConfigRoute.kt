package com.mine.minechat.feature.chat.navigation

import androidx.navigation3.runtime.NavKey
import com.mine.minechat.core.domain.session.SessionConfigOwner
import com.mine.minechat.core.model.RunPhase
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

@Serializable
data class InterventionStepRoute(
    val owner: SessionConfigOwner,
    val phase: RunPhase,
    val stepId: String,
    val tools: Boolean = false,
) : NavKey
