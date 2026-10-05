package com.mine.minechat.feature.regex.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/**
 * 全局正则组列表页（设置页「正则表达式」入口）：组概念仅全局级成立——
 * 全局脚本是「外挂」，按组（= 一套脚本包）组织；助手级 / 预设级正则跟宿主走，
 * 宿主即归属，保持扁平脚本列表（[RegexRoute]）。
 */
@Serializable
data object RegexGroupRoute : NavKey

/**
 * 正则脚本列表页（组详情 / 助手级 / 预设级三入口共用一套页面）：
 * [groupId] 非 null → 某全局正则组内的脚本（组列表页点入，标题 = 组名）；
 * [ownerAssistantId] 非 null → 该助手私有脚本（助手详情入口）；
 * [presetId] 非 null → 该预设内置脚本（预设详情「配置」页签入口）。
 * 互斥传参，同时非 null 时优先级 presetId > groupId > ownerAssistantId。
 */
@Serializable
data class RegexRoute(
    val ownerAssistantId: String? = null,
    val presetId: String? = null,
    val groupId: String? = null,
) : NavKey

/**
 * 正则脚本编辑器（新建时 scriptId 传空串）；scriptId 定位脚本。
 * [ownerAssistantId] 仅新建时生效：非 null = 建该助手私有脚本（scope=SCOPED）。
 */
@Serializable
data class RegexDetailRoute(val scriptId: String, val ownerAssistantId: String? = null) : NavKey
