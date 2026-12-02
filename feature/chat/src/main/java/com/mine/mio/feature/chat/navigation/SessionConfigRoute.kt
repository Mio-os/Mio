package com.mine.mio.feature.chat.navigation

import androidx.navigation3.runtime.NavKey
import com.mine.mio.core.domain.session.SessionConfigOwner
import kotlinx.serialization.Serializable

// 配置盒整页路由的目标域
@Serializable
enum class SessionConfigTarget { Tools, Inject, Compress }

// 会话配置整页路由（配置盒菜单「工具/绑定/压缩」入口）
@Serializable
data class SessionConfigRoute(
    val target: SessionConfigTarget,
    val owner: SessionConfigOwner = SessionConfigOwner(sessionId = null, assistantId = ""),
) : NavKey
