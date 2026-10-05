package com.mine.minechat.feature.regex

import com.mine.minechat.core.model.RegexScript

/**
 * 列表页入口层级（由路由参数推导）：全局组详情 / 助手私有 / 预设内置 / 无组全局（遗留）。
 * 标题与空态文案按层级切换；新建 / 导入的归属作用域随之（见 RegexViewModel.ownerScope）。
 */
enum class RegexLevel { GLOBAL, GROUP, ASSISTANT, PRESET }

/**
 * 正则脚本列表页状态。正则无明细子表，列表 Flow 即完整对象（对齐 provider 直接持 Provider 的先例），
 * 卡片摘要（启停 / 生效位置 / 宏替换）由 UI 从 [scripts] 派生。
 * [level] 标记当前入口层级（标题 / 空态文案切换）；[groupName] 仅 GROUP 层级非空（标题用）。
 */
data class RegexUiState(
    val scripts: List<RegexScript> = emptyList(),
    val level: RegexLevel = RegexLevel.GLOBAL,
    val groupName: String = "",
)
