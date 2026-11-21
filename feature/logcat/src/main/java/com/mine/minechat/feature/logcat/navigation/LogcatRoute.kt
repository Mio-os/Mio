package com.mine.minechat.feature.logcat.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

// 系统日志（LogCat）页路由：从设置「功能调试」进入
@Serializable
data object LogcatRoute : NavKey
