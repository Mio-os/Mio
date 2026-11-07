package com.mine.minechat.feature.automation.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

// 自动化任务页路由（设置域子页；从全局配置/后台中心进入）
@Serializable
data class AutomationRoute(val anchorSessionId: String? = null) : NavKey
