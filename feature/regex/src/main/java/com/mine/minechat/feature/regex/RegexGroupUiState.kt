package com.mine.minechat.feature.regex

import com.mine.minechat.core.model.RegexGroup

/**
 * 全局正则组列表页状态。组卡片 = 首字符头像 + 组名 + 「N 个条目」副标题 + 三点菜单；
 * [groups] 带脚本数（仓库 JOIN 聚合流），增删改自动回流。
 */
data class RegexGroupUiState(
    val groups: List<RegexGroup> = emptyList(),
)
