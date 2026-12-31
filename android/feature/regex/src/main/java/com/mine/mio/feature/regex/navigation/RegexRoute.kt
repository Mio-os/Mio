package com.mine.mio.feature.regex.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

// 显示正则脚本列表页路由：组详情 / 助手私有 / 全局库入口共用。
@Serializable
data class RegexRoute(
    val ownerAssistantId: String? = null,
    val groupId: String? = null,
) : NavKey

// 显示正则脚本编辑器路由：scriptId 空串 = 新建草稿（未落库）；ownerAssistantId/groupId/initialName 仅新建时生效。
@Serializable
data class RegexDetailRoute(
    val scriptId: String,
    val ownerAssistantId: String? = null,
    val groupId: String? = null,
    val initialName: String = "",
) : NavKey
