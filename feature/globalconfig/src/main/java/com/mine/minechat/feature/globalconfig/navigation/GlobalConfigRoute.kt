package com.mine.minechat.feature.globalconfig.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

// 全局配置页路由：编辑 config_snapshot 的 GLOBAL 行（新建助手的出厂种子），无参数。
@Serializable
data object GlobalConfigRoute : NavKey
