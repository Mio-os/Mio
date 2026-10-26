package com.mine.minechat.feature.globalconfig.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/**
 * 全局配置页路由（入口：设置主页「通用设置」气泡内、偏好设置下方）。
 * 编辑对象 = `config_snapshot` 表 `scope = GLOBAL` 的那一行（新建助手的出厂种子），**无参数**。
 */
@Serializable
data object GlobalConfigRoute : NavKey
