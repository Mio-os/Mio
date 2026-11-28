package com.mine.mio.feature.regex

import com.mine.mio.core.model.RegexScript

// 列表页入口层级：全局组详情 / 助手私有 / 预设内置 / 无组全局
enum class RegexLevel { GLOBAL, GROUP, ASSISTANT, PRESET }

// 正则脚本列表页状态；卡片摘要由 UI 从 scripts 派生，level 决定标题与空态文案
data class RegexUiState(
    val scripts: List<RegexScript> = emptyList(),
    val level: RegexLevel = RegexLevel.GLOBAL,
    val groupName: String = "",
    val loaded: Boolean = true,
)
