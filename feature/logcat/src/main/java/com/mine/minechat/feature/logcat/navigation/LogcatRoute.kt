package com.mine.minechat.feature.logcat.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** 系统日志（LogCat）页：从设置「功能调试 → LogCat」进入，手动录制本进程日志并可导出。 */
@Serializable
data object LogcatRoute : NavKey
