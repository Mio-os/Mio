package com.mine.mio.feature.regex

import com.mine.mio.core.model.RegexGroup

// 全局正则组列表页状态；groups 带脚本数，增删改自动回流
data class RegexGroupUiState(
    val groups: List<RegexGroup> = emptyList(),
    val loaded: Boolean = true,
)
