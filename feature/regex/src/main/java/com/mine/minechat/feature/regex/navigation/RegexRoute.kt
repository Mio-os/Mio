package com.mine.minechat.feature.regex.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

// 全局正则组列表页路由
@Serializable
data object RegexGroupRoute : NavKey

// 正则脚本列表页路由：组详情 / 助手级 / 预设级三入口共用，互斥传参 presetId > groupId > ownerAssistantId
@Serializable
data class RegexRoute(
    val ownerAssistantId: String? = null,
    val presetId: String? = null,
    val groupId: String? = null,
) : NavKey

// 正则脚本编辑器路由：scriptId 空串 = 新建；ownerAssistantId 仅新建时生效
@Serializable
data class RegexDetailRoute(val scriptId: String, val ownerAssistantId: String? = null) : NavKey
